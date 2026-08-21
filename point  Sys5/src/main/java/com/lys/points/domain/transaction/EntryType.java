package com.lys.points.domain.transaction;

/** 流水在单个桶上的分摊类型，决定该桶哪两个金额字段发生搬运。 */
public enum EntryType {
    /** available +, earned + */
    CREDIT,
    /** available -, consumed + */
    DEBIT,
    /** available -, frozen + */
    HOLD,
    /** frozen -, available + */
    RELEASE,
    /** frozen -, consumed + */
    SETTLE,
    /** available -, expired +（或 frozen -, expired +） */
    EXPIRE,
    /** available +, consumed -（撤销扣减，退回原桶） */
    REVERT_CREDIT,
    /** available -, earned -（撤销发放，从原桶扣回） */
    REVERT_DEBIT
}
