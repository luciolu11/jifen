package com.lys.points.domain.bucket;

import com.lys.points.common.LedgerAssertionException;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;

/**
 * 积分桶：按 {@code (账户, 自然日, 到期时刻)} 聚合的批次，是有效期与消费顺序的最小单位。
 * <p>
 * 五个金额字段互斥地描述了「入桶的积分去了哪里」，恒满足 L3 不变式：
 * {@code earned = available + frozen + consumed + expired}。
 * <p>
 * v1 的桶只有 earned/remaining/expired(布尔) 三个字段，remaining 混合了「可用」与「被冻结占用」
 * 两种语义，且布尔标记无法表达「已到期但仍有冻结额悬挂」的中间态。这里把去向拆开，
 * 桶的状态就完全由金额决定，不必靠标记推断。
 */
@Getter
@Setter
public class PointBucket {

    /** FEFO：最早过期先出。到期时刻相同则按创建时间，再相同则按 ID，保证顺序完全确定。 */
    public static final Comparator<PointBucket> FEFO = Comparator
            .comparing(PointBucket::getExpireAt)
            .thenComparing(b -> b.getCreatedAt() == null ? Instant.EPOCH : b.getCreatedAt())
            .thenComparing(b -> b.getId() == null ? Long.MAX_VALUE : b.getId());

    private Long id;
    private Long accountId;
    private LocalDate bucketDate;
    private Instant expireAt;

    private long earnedAmount;
    private long availableAmount;
    private long frozenAmount;
    private long consumedAmount;
    private long expiredAmount;

    private BucketStatus status = BucketStatus.ACTIVE;
    private long version;
    private Instant createdAt;
    private Instant updatedAt;

    public PointBucket() {
    }

    public static PointBucket newBucket(Long accountId, LocalDate bucketDate, Instant expireAt, Instant now) {
        PointBucket bucket = new PointBucket();
        bucket.accountId = accountId;
        bucket.bucketDate = bucketDate;
        bucket.expireAt = expireAt;
        bucket.status = BucketStatus.ACTIVE;
        bucket.createdAt = now;
        bucket.updatedAt = now;
        return bucket;
    }

    // ---------------------------------------------------------------- 金额搬运

    /** 发放入桶。 */
    public void credit(long amount) {
        requirePositive(amount);
        earnedAmount += amount;
        availableAmount += amount;
        assertInvariant();
    }

    /** 直接扣减：可用 → 已消耗。 */
    public void debit(long amount) {
        requirePositive(amount);
        requireEnough(availableAmount, amount, "可用");
        availableAmount -= amount;
        consumedAmount += amount;
        assertInvariant();
    }

    /** 冻结占用：可用 → 冻结。 */
    public void hold(long amount) {
        requirePositive(amount);
        requireEnough(availableAmount, amount, "可用");
        availableAmount -= amount;
        frozenAmount += amount;
        assertInvariant();
    }

    /** 释放冻结：冻结 → 可用。 */
    public void release(long amount) {
        requirePositive(amount);
        requireEnough(frozenAmount, amount, "冻结");
        frozenAmount -= amount;
        availableAmount += amount;
        assertInvariant();
    }

    /** 确认扣减：冻结 → 已消耗。 */
    public void settle(long amount) {
        requirePositive(amount);
        requireEnough(frozenAmount, amount, "冻结");
        frozenAmount -= amount;
        consumedAmount += amount;
        assertInvariant();
    }

    /**
     * 到期结算：把可用额度作废。
     * <p>
     * 刻意不动 {@code frozenAmount}——被冻结单占用的额度到期时不立即作废，
     * 否则冻结单会指向一笔已经消失的额度，确认扣减时无从下手。
     *
     * @return 本次作废的金额，0 表示无可作废额度
     */
    public long expireAvailable() {
        long amount = availableAmount;
        if (amount > 0) {
            availableAmount = 0;
            expiredAmount += amount;
        }
        this.status = frozenAmount == 0 ? BucketStatus.CLOSED : BucketStatus.EXPIRED;
        assertInvariant();
        return amount;
    }

    /** 冻结额度到期作废（释放时发现原桶已过期）：冻结 → 已过期。 */
    public void expireFrozen(long amount) {
        requirePositive(amount);
        requireEnough(frozenAmount, amount, "冻结");
        frozenAmount -= amount;
        expiredAmount += amount;
        if (status != BucketStatus.ACTIVE && frozenAmount == 0 && availableAmount == 0) {
            status = BucketStatus.CLOSED;
        }
        assertInvariant();
    }

    /** 冲正扣减：把消耗退回可用（已消耗 → 可用）。 */
    public void revertCredit(long amount) {
        requirePositive(amount);
        requireEnough(consumedAmount, amount, "已消耗");
        consumedAmount -= amount;
        availableAmount += amount;
        assertInvariant();
    }

    /**
     * 冲正发放：从原桶扣回（可用 → 抹掉 earned）。
     * <p>
     * 减 earned 而不是加 consumed：撤销发放意味着「这笔积分本来就不该存在」，
     * 记成消费会让累计消费统计虚高，语义也不对。
     */
    public void revertDebit(long amount) {
        requirePositive(amount);
        requireEnough(availableAmount, amount, "可用");
        availableAmount -= amount;
        earnedAmount -= amount;
        assertInvariant();
    }

    // ---------------------------------------------------------------- 判定

    public boolean isExpiredAt(Instant now) {
        return !expireAt.isAfter(now);
    }

    public boolean isUsableAt(Instant now) {
        return status == BucketStatus.ACTIVE && availableAmount > 0 && !isExpiredAt(now);
    }

    private static void requirePositive(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("金额必须为正数：" + amount);
        }
    }

    private void requireEnough(long actual, long required, String field) {
        if (actual < required) {
            throw new LedgerAssertionException(
                    "桶%s额度不足：bucketId=%s, actual=%d, required=%d".formatted(field, id, actual, required));
        }
    }

    /** L3 不变式。每次金额变更后都会调用，是发现分摊算法缺陷最快的方式。 */
    public void assertInvariant() {
        long sum = availableAmount + frozenAmount + consumedAmount + expiredAmount;
        LedgerAssertionException.check(earnedAmount == sum,
                "桶不配平：bucketId=%s, earned=%d, available=%d, frozen=%d, consumed=%d, expired=%d",
                id, earnedAmount, availableAmount, frozenAmount, consumedAmount, expiredAmount);
        LedgerAssertionException.check(
                availableAmount >= 0 && frozenAmount >= 0 && consumedAmount >= 0
                        && expiredAmount >= 0 && earnedAmount >= 0,
                "桶金额出现负值：bucketId=%s, earned=%d, available=%d, frozen=%d, consumed=%d, expired=%d",
                id, earnedAmount, availableAmount, frozenAmount, consumedAmount, expiredAmount);
    }
}
