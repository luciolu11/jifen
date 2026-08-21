package com.lys.points.interfaces.support;

import com.lys.points.common.ApiResponse;
import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;
import com.lys.points.common.TraceContext;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

/**
 * 全局异常处理。
 * <p>
 * 对外<b>只返回错误码与 traceId</b>，绝不透出原始异常信息：堆栈与 SQL 片段会暴露表结构、
 * 字段名甚至数据分布，而对调用方的排障毫无帮助——他们真正需要的是能拿去提工单的 traceId。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final LedgerMetrics metrics;

    public GlobalExceptionHandler(LedgerMetrics metrics) {
        this.metrics = metrics;
    }

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBiz(BizException e) {
        log.info("业务异常：code={}, message={}", e.getErrorCode(), e.getMessage());
        return build(e.getErrorCode(), e.getMessage(), e.getDetails());
    }

    /**
     * 不变式被破坏说明存在代码缺陷。事务已回滚，数据是安全的，
     * 但必须以 ERROR 级别打出来并触发告警——静默吞掉会让缺陷一直潜伏到对账时才暴露。
     */
    @ExceptionHandler(LedgerAssertionException.class)
    public ResponseEntity<ApiResponse<Void>> handleAssertion(LedgerAssertionException e) {
        metrics.invariantViolation("api");
        log.error("记账不变式断言失败，事务已回滚：{}", e.getMessage(), e);
        return build(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.defaultMessage(), null);
    }

    /** 锁等待超时是可重试的系统性失败，必须与业务失败区分开，否则调用方会误以为不该重试。 */
    @ExceptionHandler({CannotAcquireLockException.class, PessimisticLockingFailureException.class,
            QueryTimeoutException.class})
    public ResponseEntity<ApiResponse<Void>> handleLockTimeout(Exception e) {
        metrics.accountLockTimeout();
        log.warn("账户锁等待超时：{}", e.toString());
        return build(ErrorCode.ACCOUNT_LOCK_TIMEOUT, ErrorCode.ACCOUNT_LOCK_TIMEOUT.defaultMessage(), null);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiResponse<Void>> handleDuplicate(DuplicateKeyException e) {
        log.warn("唯一约束冲突：{}", e.getMostSpecificCause().getMessage());
        return build(ErrorCode.IDEMPOTENCY_KEY_CONFLICT,
                ErrorCode.IDEMPOTENCY_KEY_CONFLICT.defaultMessage(), null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + " " + f.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return build(ErrorCode.INVALID_PARAMETER, message, null);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingRequestHeaderException.class,
            IllegalArgumentException.class})
    public ResponseEntity<ApiResponse<Void>> handleBadRequest(Exception e) {
        log.info("请求格式错误：{}", e.toString());
        return build(ErrorCode.INVALID_PARAMETER, ErrorCode.INVALID_PARAMETER.defaultMessage(), null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception e) {
        log.error("未预期异常，traceId={}", TraceContext.currentTraceId(), e);
        return build(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.defaultMessage(), null);
    }

    private ResponseEntity<ApiResponse<Void>> build(ErrorCode code, String message,
                                                    java.util.Map<String, Object> details) {
        return ResponseEntity.status(code.httpStatus())
                .body(ApiResponse.fail(code, message, details));
    }
}
