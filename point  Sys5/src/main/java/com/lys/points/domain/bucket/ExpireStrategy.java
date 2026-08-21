package com.lys.points.domain.bucket;

public enum ExpireStrategy {
    /** 按天数：业务时区当日 23:59:59 起算 N 天 */
    DAYS,
    /** 指定到期时刻 */
    FIXED,
    /** 永不过期 */
    NEVER
}
