package com.lys.points.common;

import org.slf4j.MDC;

import java.util.UUID;

public final class TraceContext {

    public static final String TRACE_ID = "traceId";
    public static final String APP_ID = "appId";

    private TraceContext() {
    }

    public static String currentTraceId() {
        String traceId = MDC.get(TRACE_ID);
        return traceId == null ? "-" : traceId;
    }

    public static void setTraceId(String traceId) {
        MDC.put(TRACE_ID, traceId == null || traceId.isBlank() ? newTraceId() : traceId);
    }

    public static void setAppId(String appId) {
        if (appId != null) {
            MDC.put(APP_ID, appId);
        }
    }

    public static String currentAppId() {
        return MDC.get(APP_ID);
    }

    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    public static void clear() {
        MDC.remove(TRACE_ID);
        MDC.remove(APP_ID);
    }
}
