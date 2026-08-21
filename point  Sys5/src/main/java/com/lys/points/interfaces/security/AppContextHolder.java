package com.lys.points.interfaces.security;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;

/**
 * 当前请求的接入方身份，由验签过滤器写入。
 * <p>
 * 业务代码一律从这里取 appId，绝不从请求参数取：否则持有 A 的密钥就能通过改参数操作 B 的账户。
 */
public final class AppContextHolder {

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private AppContextHolder() {
    }

    public static void set(String appId) {
        CURRENT.set(appId);
    }

    public static String require() {
        String appId = CURRENT.get();
        if (appId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return appId;
    }

    public static String peek() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }
}
