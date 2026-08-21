package com.lys.points.domain.ledger;

import com.lys.points.domain.transaction.OperatorType;

/** 记账的业务上下文，只影响流水上的追溯字段，不参与金额计算。 */
public record LedgerContext(
        String bizType,
        String bizNo,
        String idempotencyKey,
        OperatorType operatorType,
        String operatorId,
        String remark,
        Long refTxnId,
        Long freezeOrderId
) {

    public static LedgerContext ofApp(String bizType, String bizNo, String idempotencyKey, String remark) {
        return new LedgerContext(bizType, bizNo, idempotencyKey, OperatorType.APP, null, remark, null, null);
    }

    public static LedgerContext ofSystem(String bizType, String remark) {
        return new LedgerContext(bizType, null, null, OperatorType.SYSTEM, null, remark, null, null);
    }

    public static LedgerContext ofAdmin(String bizType, String operatorId, String remark) {
        return new LedgerContext(bizType, null, null, OperatorType.ADMIN, operatorId, remark, null, null);
    }

    public LedgerContext withRefTxn(Long refTxnId) {
        return new LedgerContext(bizType, bizNo, idempotencyKey, operatorType, operatorId,
                remark, refTxnId, freezeOrderId);
    }

    public LedgerContext withFreezeOrder(Long freezeOrderId) {
        return new LedgerContext(bizType, bizNo, idempotencyKey, operatorType, operatorId,
                remark, refTxnId, freezeOrderId);
    }
}
