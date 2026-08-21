package com.lys.points.domain.transaction;

public enum OperatorType {
    /** 系统行为，如过期结算、超时释放 */
    SYSTEM,
    /** 接入方通过 OpenAPI 发起 */
    APP,
    /** 运营通过管理后台发起 */
    ADMIN
}
