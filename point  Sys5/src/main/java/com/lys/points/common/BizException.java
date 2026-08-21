package com.lys.points.common;

import java.util.Map;

/**
 * 业务异常。幂等切面据此判定为「确定性失败」，会把幂等记录置为 FAILED，
 * 使得后续相同幂等键的重试直接返回首次结果而不重新执行。
 * <p>
 * 系统性失败（锁超时、连接失败等）不要用本异常，否则会导致本可重试的请求被永久固化为失败。
 */
public class BizException extends RuntimeException {

    private final ErrorCode errorCode;
    private final transient Map<String, Object> details;

    public BizException(ErrorCode errorCode) {
        this(errorCode, errorCode.defaultMessage(), null);
    }

    public BizException(ErrorCode errorCode, String message) {
        this(errorCode, message, null);
    }

    public BizException(ErrorCode errorCode, Map<String, Object> details) {
        this(errorCode, errorCode.defaultMessage(), details);
    }

    public BizException(ErrorCode errorCode, String message, Map<String, Object> details) {
        super(message);
        this.errorCode = errorCode;
        this.details = details;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public Map<String, Object> getDetails() {
        return details;
    }

    public static BizException of(ErrorCode code) {
        return new BizException(code);
    }

    public static BizException of(ErrorCode code, String message) {
        return new BizException(code, message);
    }
}
