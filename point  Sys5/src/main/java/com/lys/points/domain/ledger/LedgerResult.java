package com.lys.points.domain.ledger;

import com.lys.points.domain.bucket.Allocation;
import com.lys.points.domain.transaction.PointTransaction;

import java.time.Instant;
import java.util.List;

/** 一次记账的结果快照，供上层组装响应，避免应用层再回查数据库。 */
public record LedgerResult(
        Long txnId,
        String txnNo,
        long amount,
        long totalBalance,
        long availableBalance,
        long frozenBalance,
        List<Allocation> allocations,
        Instant occurredAt
) {

    public static LedgerResult from(PointTransaction txn, List<Allocation> allocations) {
        return new LedgerResult(txn.getId(), txn.getTxnNo(), txn.getAmount(),
                txn.getBalanceAfter(), txn.getAvailableAfter(), txn.getFrozenAfter(),
                allocations, txn.getCreatedAt());
    }
}
