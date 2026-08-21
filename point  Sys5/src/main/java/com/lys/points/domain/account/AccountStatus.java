package com.lys.points.domain.account;

public enum AccountStatus {

    /** 正常 */
    NORMAL,

    /**
     * 风控封禁：拒绝扣减与冻结，但仍允许发放。
     * 封禁的目的是阻止用户使用积分，而不是阻止系统给他记账——
     * 封禁期间产生的返利仍应正常入账，解封后可用。
     */
    FROZEN,

    /** 已注销：除了处理封禁前遗留的冻结单，一律拒绝 */
    CLOSED;

    public boolean allowsCredit() {
        return this != CLOSED;
    }

    public boolean allowsDebit() {
        return this == NORMAL;
    }
}
