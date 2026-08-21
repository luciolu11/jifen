package com.lys.points.infrastructure.persistence.po;

/** 按桶汇总的金额，用于冲正时计算各桶的可退上限。 */
public class BucketAmount {

    private Long bucketId;
    private Long amount;

    public Long getBucketId() {
        return bucketId;
    }

    public void setBucketId(Long bucketId) {
        this.bucketId = bucketId;
    }

    public Long getAmount() {
        return amount;
    }

    public void setAmount(Long amount) {
        this.amount = amount;
    }
}
