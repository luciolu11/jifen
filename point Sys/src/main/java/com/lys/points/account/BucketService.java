package com.lys.points.account;

import com.lys.points.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 每日余额桶服务：负责按自然日归集入桶、FIFO 扣桶、以及到期处理。
 * 所有方法都设计为在 AccountService 的事务内被调用（传播 REQUIRED），共用同一把账户悲观锁保证一致性。
 */
@Service
@RequiredArgsConstructor
public class BucketService {

    private final PointBucketRepository bucketRepository;

    @Value("${app.points.bucket-expiry-days:90}")
    private int bucketExpiryDays;

    /**
     * 将获取的积分归集到「今天」的桶（不存在则创建），有效期为今天起 bucketExpiryDays 天。
     */
    @Transactional
    public void creditToDailyBucket(Long userId, long amount) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        PointBucket bucket = bucketRepository.findByUserIdAndBucketDate(userId, today).orElse(null);
        if (bucket == null) {
            bucket = PointBucket.builder()
                    .userId(userId)
                    .bucketDate(today)
                    .earnedAmount(0)
                    .remainingAmount(0)
                    .expireAt(computeExpireAt(today))
                    .expired(false)
                    .build();
        }
        bucket.setEarnedAmount(bucket.getEarnedAmount() + amount);
        bucket.setRemainingAmount(bucket.getRemainingAmount() + amount);
        bucketRepository.save(bucket);
    }

    /**
     * 按「最早过期优先（FIFO）」扣减指定积分。要求可用桶剩余总额 >= amount，否则抛异常。
     */
    @Transactional
    public void consumeFifo(Long userId, long amount) {
        if (amount <= 0) {
            return;
        }
        long remainingToConsume = amount;
        List<PointBucket> buckets = bucketRepository.findActiveForUpdate(userId);
        for (PointBucket bucket : buckets) {
            if (remainingToConsume <= 0) {
                break;
            }
            long take = Math.min(bucket.getRemainingAmount(), remainingToConsume);
            bucket.setRemainingAmount(bucket.getRemainingAmount() - take);
            remainingToConsume -= take;
            bucketRepository.save(bucket);
        }
        if (remainingToConsume > 0) {
            // 理论上不会发生（余额与桶保持一致），作为一致性兜底
            throw new BusinessException("可用积分桶不足，无法完成扣减");
        }
    }

    /**
     * 结算某用户所有已到期的桶，返回本次过期释放（作废）的积分总额。
     * 调用方负责据此扣减账户余额并写入 EXPIRE 流水。
     */
    @Transactional
    public long expireDueBuckets(Long userId, Instant now) {
        List<PointBucket> due = bucketRepository.findDueForUpdate(userId, now);
        long expiredTotal = 0;
        for (PointBucket bucket : due) {
            expiredTotal += bucket.getRemainingAmount();
            bucket.setRemainingAmount(0);
            bucket.setExpired(true);
            bucketRepository.save(bucket);
        }
        return expiredTotal;
    }

    @Transactional(readOnly = true)
    public List<PointBucket> getActiveBuckets(Long userId) {
        return bucketRepository.findActive(userId);
    }

    @Transactional(readOnly = true)
    public List<Long> findUsersWithDueBuckets(Instant now) {
        return bucketRepository.findUserIdsWithDueBuckets(now);
    }

    public int getBucketExpiryDays() {
        return bucketExpiryDays;
    }

    private Instant computeExpireAt(LocalDate bucketDate) {
        return bucketDate.plusDays(bucketExpiryDays).atStartOfDay(ZoneOffset.UTC).toInstant();
    }
}
