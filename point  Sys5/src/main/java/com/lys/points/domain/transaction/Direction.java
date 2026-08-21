package com.lys.points.domain.transaction;

public enum Direction {
    /** 增加总额与可用额 */
    IN,
    /** 减少总额 */
    OUT,
    /** 可用转冻结，总额不变 */
    HOLD,
    /** 冻结转可用，总额不变 */
    RELEASE;

    /** HOLD 与 RELEASE 不改变总额，L2 对账求和时不计入。 */
    public boolean affectsTotal() {
        return this == IN || this == OUT;
    }
}
