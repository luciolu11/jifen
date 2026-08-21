package com.lys.points.domain.bucket;

/** 一次记账在单个桶上的分摊结果。金额恒为正数，方向由调用方的记账类型决定。 */
public record Allocation(long bucketId, long amount) {

    public Allocation {
        if (amount <= 0) {
            throw new IllegalArgumentException("分摊金额必须为正数：" + amount);
        }
    }

    public Allocation plus(long delta) {
        return new Allocation(bucketId, amount + delta);
    }
}
