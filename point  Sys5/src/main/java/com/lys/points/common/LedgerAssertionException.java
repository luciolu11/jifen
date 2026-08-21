package com.lys.points.common;

/**
 * 记账不变式被破坏。正常情况下永远不会抛出，一旦抛出说明存在代码缺陷，
 * 此时立即回滚事务并告警，好过让错误数据落库后静默扩散。
 * <p>
 * 刻意不继承 {@link BizException}：它不是业务失败，不应被幂等切面固化为 FAILED。
 */
public class LedgerAssertionException extends RuntimeException {

    public LedgerAssertionException(String message) {
        super(message);
    }

    public static void check(boolean condition, String messageTemplate, Object... args) {
        if (!condition) {
            throw new LedgerAssertionException(String.format(messageTemplate, args));
        }
    }
}
