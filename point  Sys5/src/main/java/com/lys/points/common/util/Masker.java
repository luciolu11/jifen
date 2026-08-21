package com.lys.points.common.util;

/** 日志脱敏：保留首尾各 2 位，中间以 * 替换。 */
public final class Masker {

    private Masker() {
    }

    public static String mask(String value) {
        if (value == null || value.length() <= 4) {
            return value == null ? null : "****";
        }
        return value.substring(0, 2) + "*".repeat(Math.min(value.length() - 4, 6)) + value.substring(value.length() - 2);
    }
}
