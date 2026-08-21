package com.lys.points.domain.transaction;

import com.lys.points.domain.bucket.Allocation;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 流水在单个桶上的分摊记录。
 * <p>
 * 这张表是 v2 新增的关键结构：按日桶做了聚合，桶本身不知道自己的额度由哪几笔发放构成，
 * 所以 v1 无法回答「撤销 TX1001 这笔发放该从哪个桶扣」。解法不是在桶上记来源，
 * 而是在流水上记去向——冲正时把明细取出来反着做一遍即可。
 * <p>
 * 冗余存 txnNo 与 bucketExpireAt，是为了让冲正只查这一张表就能完成分摊计算。
 */
@Getter
@Setter
public class TransactionEntry {

    private Long id;
    private Long txnId;
    private String txnNo;
    private Long accountId;
    private Long bucketId;
    private EntryType entryType;
    private long amount;
    private Instant bucketExpireAt;
    private Instant createdAt;

    public TransactionEntry() {
    }

    public static TransactionEntry of(Long accountId, Long bucketId, EntryType entryType,
                                      long amount, Instant bucketExpireAt, Instant now) {
        TransactionEntry entry = new TransactionEntry();
        entry.accountId = accountId;
        entry.bucketId = bucketId;
        entry.entryType = entryType;
        entry.amount = amount;
        entry.bucketExpireAt = bucketExpireAt;
        entry.createdAt = now;
        return entry;
    }

    public Allocation toAllocation() {
        return new Allocation(bucketId, amount);
    }
}
