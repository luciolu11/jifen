package com.lys.points.domain;

import java.time.Instant;

public final class PointsConstants {

    /**
     * 永不过期的哨兵时间。
     * <p>
     * 用哨兵而不是 NULL：NULL 参与排序时行为依赖数据库配置，加 DESC 或换库就会变，
     * 且每处比较都要额外处理空值，容易漏。哨兵值让 FEFO 排序与过期判断保持统一。
     */
    public static final Instant NEVER_EXPIRE = Instant.parse("9999-12-31T23:59:59Z");

    public static final String DEFAULT_POINT_TYPE = "GENERAL";

    private PointsConstants() {
    }

    public static boolean isNeverExpire(Instant expireAt) {
        return expireAt != null && !expireAt.isBefore(NEVER_EXPIRE);
    }
}
