package com.lys.points.domain.transaction;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.Map;

/**
 * 流水：一次余额变更的不可变记录。
 * <p>
 * 只追加、永不修改，唯一例外是 {@code reversedAmount}——它不改变原流水描述的事实，
 * 只记录该事实被反向了多少。流水刻意没有状态机：给它加状态会让它从「事实记录」退化成
 * 「业务单据」，而事实不应该有状态。
 */
@Getter
@Setter
public class PointTransaction {

    private Long id;
    private String txnNo;
    private Long accountId;
    private String appId;
    private String userId;
    private String pointType;

    private TransactionType txnType;
    private Direction direction;
    /** 恒为正数，方向由 direction 表达 */
    private long amount;
    private long reversedAmount;

    private long balanceAfter;
    private long availableAfter;
    private long frozenAfter;

    private Long refTxnId;
    private Long freezeOrderId;
    private String bizType;
    private String bizNo;
    private String idempotencyKey;
    private OperatorType operatorType = OperatorType.SYSTEM;
    private String operatorId;
    private String remark;
    private Instant createdAt;

    public PointTransaction() {
    }

    /** 还能再冲正多少。 */
    public long reversibleAmount() {
        return amount - reversedAmount;
    }

    /** 累计冲正额不得超过原流水金额，否则会凭空产生积分。 */
    public void reverse(long delta) {
        if (delta <= 0) {
            throw new BizException(ErrorCode.AMOUNT_INVALID);
        }
        if (delta > reversibleAmount()) {
            throw new BizException(ErrorCode.REVERSAL_AMOUNT_EXCEED, Map.of(
                    "requestedAmount", delta,
                    "originalAmount", amount,
                    "totalReversedAmount", reversedAmount,
                    "reversibleAmount", reversibleAmount()));
        }
        reversedAmount += delta;
    }

    public void requireReversible() {
        if (!txnType.isReversible()) {
            throw new BizException(ErrorCode.TXN_TYPE_NOT_REVERSIBLE,
                    "该类型流水不支持冲正：" + txnType.name());
        }
        if (reversibleAmount() <= 0) {
            throw new BizException(ErrorCode.REVERSAL_AMOUNT_EXCEED, Map.of(
                    "originalAmount", amount,
                    "totalReversedAmount", reversedAmount,
                    "reversibleAmount", 0L));
        }
    }
}
