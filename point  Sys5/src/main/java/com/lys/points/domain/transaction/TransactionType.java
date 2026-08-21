package com.lys.points.domain.transaction;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;

public enum TransactionType {

    EARN(Direction.IN, true),
    CONSUME(Direction.OUT, true),
    /** 冻结与释放不改变总额，但仍要记流水：否则用户会看到可用余额变化却没有任何记录 */
    FREEZE(Direction.HOLD, false),
    UNFREEZE(Direction.RELEASE, false),
    /** 确认扣减：从冻结额中结算 */
    SETTLE(Direction.OUT, true),
    EXPIRE(Direction.OUT, false),
    ADJUST_IN(Direction.IN, true),
    ADJUST_OUT(Direction.OUT, true),
    REVERSAL_IN(Direction.IN, false),
    REVERSAL_OUT(Direction.OUT, false);

    private final Direction direction;
    private final boolean reversible;

    TransactionType(Direction direction, boolean reversible) {
        this.direction = direction;
        this.reversible = reversible;
    }

    public Direction direction() {
        return direction;
    }

    /**
     * 是否允许被冲正。
     * <ul>
     *   <li>冻结/释放不可冲正：应该用释放接口，冻结有自己的状态机</li>
     *   <li>过期不可冲正：过期是系统行为而非业务操作，需要补偿时走人工调整并写明原因</li>
     *   <li>冲正流水不可再冲正：冲正的冲正等于重做原操作，语义绕且容易形成引用环</li>
     * </ul>
     */
    public boolean isReversible() {
        return reversible;
    }

    /** 冲正流水的类型：原流水减少总额则冲正为增加，反之亦然。 */
    public TransactionType reversalType() {
        if (!reversible) {
            throw new BizException(ErrorCode.TXN_TYPE_NOT_REVERSIBLE,
                    "该类型流水不支持冲正：" + name());
        }
        return direction == Direction.OUT ? REVERSAL_IN : REVERSAL_OUT;
    }
}
