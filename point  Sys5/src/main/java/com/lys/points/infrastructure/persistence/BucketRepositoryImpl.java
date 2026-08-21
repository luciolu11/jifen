package com.lys.points.infrastructure.persistence;

import com.lys.points.common.LedgerAssertionException;
import com.lys.points.domain.bucket.PointBucket;
import com.lys.points.domain.repository.BucketRepository;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import com.lys.points.infrastructure.persistence.mapper.BucketMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Repository
public class BucketRepositoryImpl implements BucketRepository {

    private final BucketMapper bucketMapper;
    private final LedgerMetrics metrics;

    public BucketRepositoryImpl(BucketMapper bucketMapper, LedgerMetrics metrics) {
        this.bucketMapper = bucketMapper;
        this.metrics = metrics;
    }

    @Override
    public PointBucket credit(Long accountId, LocalDate bucketDate, Instant expireAt,
                              long amount, Instant now) {
        return bucketMapper.upsertCredit(accountId, bucketDate, expireAt, amount, now);
    }

    @Override
    public List<PointBucket> lockUsable(Long accountId, Instant now) {
        return bucketMapper.lockUsableBuckets(accountId, now);
    }

    @Override
    public List<PointBucket> lockDue(Long accountId, Instant now) {
        return bucketMapper.lockDueBuckets(accountId, now);
    }

    @Override
    public List<PointBucket> lockByIds(List<Long> bucketIds) {
        if (bucketIds.isEmpty()) {
            return List.of();
        }
        return bucketMapper.lockByIds(bucketIds);
    }

    @Override
    public List<PointBucket> listByAccount(Long accountId, boolean includeExpired) {
        return bucketMapper.selectByAccount(accountId, includeExpired);
    }

    @Override
    public List<PointBucket> listExpiringSoon(Long accountId, Instant now, Instant until) {
        return bucketMapper.selectExpiringSoon(accountId, now, until);
    }

    @Override
    public void saveAll(List<PointBucket> buckets, Instant now) {
        if (buckets.isEmpty()) {
            return;
        }
        for (PointBucket bucket : buckets) {
            bucket.assertInvariant();
        }
        int rows = bucketMapper.batchUpdate(buckets, now);
        if (rows != buckets.size()) {
            metrics.optimisticLockFailure("bucket");
            throw new LedgerAssertionException(
                    "积分桶批量更新行数不符，说明有写路径未持有账户锁：expected=%d, actual=%d"
                            .formatted(buckets.size(), rows));
        }
        for (PointBucket bucket : buckets) {
            bucket.setVersion(bucket.getVersion() + 1);
            bucket.setUpdatedAt(now);
        }
    }

    @Override
    public long countActive(Long accountId) {
        return bucketMapper.countActiveByAccount(accountId);
    }
}
