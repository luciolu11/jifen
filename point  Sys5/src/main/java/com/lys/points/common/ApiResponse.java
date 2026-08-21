package com.lys.points.common;

import java.util.Map;

public record ApiResponse<T>(
        String code,
        String message,
        T data,
        Map<String, Object> details,
        String traceId,
        long timestamp
) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(ErrorCode.SUCCESS.name(), ErrorCode.SUCCESS.defaultMessage(),
                data, null, TraceContext.currentTraceId(), System.currentTimeMillis());
    }

    public static <T> ApiResponse<T> fail(ErrorCode code, String message, Map<String, Object> details) {
        return new ApiResponse<>(code.name(), message, null, details,
                TraceContext.currentTraceId(), System.currentTimeMillis());
    }
}
