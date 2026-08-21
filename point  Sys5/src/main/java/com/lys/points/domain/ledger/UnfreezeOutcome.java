package com.lys.points.domain.ledger;

import java.util.List;

/**
 * 冻结单结束时的结算结果。冻结额必然被完全分配到这三个去向，
 * {@code settled + released + expired} 恒等于原冻结额。
 *
 * @param settled  确认扣减的金额
 * @param released 退回可用余额的金额
 * @param expired  原桶已过期、无法退回而作废的金额
 */
public record UnfreezeOutcome(long settled, long released, long expired, List<LedgerResult> results) {

    public LedgerResult primary() {
        return results.isEmpty() ? null : results.get(0);
    }
}
