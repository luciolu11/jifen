package com.lys.points.common;

import org.springframework.http.HttpStatus;

/**
 * 全量错误码。对外暴露的 message 不得包含堆栈、SQL 或内部类名。
 */
public enum ErrorCode {

    SUCCESS(HttpStatus.OK, "成功"),

    // 通用
    INVALID_PARAMETER(HttpStatus.BAD_REQUEST, "参数校验失败"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "签名或令牌无效"),
    SIGNATURE_EXPIRED(HttpStatus.UNAUTHORIZED, "请求时间戳超出允许偏差"),
    NONCE_REUSED(HttpStatus.UNAUTHORIZED, "Nonce 重复使用"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "无权限"),
    APP_DISABLED(HttpStatus.FORBIDDEN, "接入方已禁用"),
    IP_NOT_ALLOWED(HttpStatus.FORBIDDEN, "IP 不在白名单"),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "资源不存在"),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "服务内部错误"),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "服务暂时不可用"),

    // 幂等
    IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST, "缺少幂等键"),
    IDEMPOTENCY_KEY_CONFLICT(HttpStatus.CONFLICT, "幂等键已被相同场景的不同请求使用"),
    IDEMPOTENCY_PROCESSING(HttpStatus.CONFLICT, "首次请求处理中，请稍后重试"),

    // 账户与余额
    ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "账户不存在"),
    ACCOUNT_FROZEN(HttpStatus.FORBIDDEN, "账户已被冻结"),
    ACCOUNT_CLOSED(HttpStatus.FORBIDDEN, "账户已注销"),
    INSUFFICIENT_BALANCE(HttpStatus.BAD_REQUEST, "可用余额不足"),
    AMOUNT_EXCEED_LIMIT(HttpStatus.BAD_REQUEST, "金额超过单笔上限"),
    AMOUNT_INVALID(HttpStatus.BAD_REQUEST, "金额必须为正整数"),
    ACCOUNT_LOCK_TIMEOUT(HttpStatus.SERVICE_UNAVAILABLE, "账户繁忙，请稍后重试"),

    // 冻结
    FREEZE_ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "冻结单不存在"),
    FREEZE_ORDER_FINISHED(HttpStatus.BAD_REQUEST, "冻结单已是终态，不可再操作"),
    CONFIRM_AMOUNT_EXCEED(HttpStatus.BAD_REQUEST, "确认金额超过冻结金额"),
    FREEZE_BIZ_NO_DUPLICATED(HttpStatus.CONFLICT, "该业务单号已存在冻结单且参数不同"),

    // 冲正
    ORIGINAL_TXN_NOT_FOUND(HttpStatus.NOT_FOUND, "原流水不存在"),
    TXN_TYPE_NOT_REVERSIBLE(HttpStatus.BAD_REQUEST, "该类型流水不支持冲正"),
    REVERSAL_AMOUNT_EXCEED(HttpStatus.BAD_REQUEST, "冲正金额超过可冲正余额"),
    REVERSAL_BUCKET_EXPIRED(HttpStatus.BAD_REQUEST, "原积分桶已过期，无法退回"),
    REVERSAL_INSUFFICIENT(HttpStatus.BAD_REQUEST, "原积分桶可用不足，无法扣回"),
    TXN_ARCHIVED(HttpStatus.BAD_REQUEST, "原流水已归档，无法冲正"),

    // 管理端
    CONFIRM_TOKEN_INVALID(HttpStatus.BAD_REQUEST, "二次确认令牌无效或已过期"),
    ADJUST_PENDING_APPROVAL(HttpStatus.OK, "调整已提交，等待审批"),
    ADJUST_NOT_FOUND(HttpStatus.NOT_FOUND, "调整单不存在"),
    ADJUST_STATUS_INVALID(HttpStatus.BAD_REQUEST, "调整单状态不允许该操作"),
    APPROVAL_NOT_ALLOWED(HttpStatus.FORBIDDEN, "不能审批自己提交的调整"),
    REPAIR_REQUIRES_DRYRUN(HttpStatus.BAD_REQUEST, "修复前必须先执行 dryRun"),
    LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "用户名或密码错误"),
    LOGIN_LOCKED(HttpStatus.FORBIDDEN, "登录失败次数过多，账号已临时锁定");

    private final HttpStatus httpStatus;
    private final String defaultMessage;

    ErrorCode(HttpStatus httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus httpStatus() {
        return httpStatus;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
