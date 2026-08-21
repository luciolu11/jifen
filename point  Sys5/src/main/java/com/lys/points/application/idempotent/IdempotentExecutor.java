package com.lys.points.application.idempotent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.util.HashUtil;
import com.lys.points.config.PointsProperties;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import com.lys.points.infrastructure.persistence.mapper.IdempotentMapper;
import com.lys.points.infrastructure.persistence.po.IdempotentRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 幂等执行器。
 * <p>
 * 幂等记录的读写全部走独立事务（REQUIRES_NEW），与业务事务分离。这是必须的：
 * 业务失败会回滚业务事务，如果幂等记录同在一个事务里，它会一并回滚，
 * 结果就是「失败被遗忘」——同一个幂等键重试时会重新执行，两次请求之间余额一旦变够，
 * 同一个键就会先失败后成功，调用方无从判断到底记没记账。
 * <p>
 * 区分两类失败是本类的关键设计：
 * <ul>
 *   <li><b>业务失败</b>（{@link BizException}，如余额不足）：确定性的，重试也是同样结果，
 *       固化为 FAILED，后续重试直接返回首次的错误码</li>
 *   <li><b>系统失败</b>（锁超时、连接中断等）：非确定性的，删除幂等记录让重试能真正重新执行。
 *       若也固化为 FAILED，一次网络抖动就会让这笔业务永久无法完成</li>
 * </ul>
 */
@Component
public class IdempotentExecutor {

    private static final Logger log = LoggerFactory.getLogger(IdempotentExecutor.class);

    private final IdempotentMapper idempotentMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final PointsProperties properties;
    private final LedgerMetrics metrics;
    private final TransactionTemplate bookkeepingTx;

    public IdempotentExecutor(IdempotentMapper idempotentMapper, ObjectMapper objectMapper,
                              Clock clock, PointsProperties properties, LedgerMetrics metrics,
                              PlatformTransactionManager transactionManager) {
        this.idempotentMapper = idempotentMapper;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.properties = properties;
        this.metrics = metrics;
        this.bookkeepingTx = new TransactionTemplate(transactionManager);
        this.bookkeepingTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public <T> T execute(String appId, String scene, String key, Object requestPayload,
                         Class<T> resultType, Supplier<T> action) {
        if (key == null || key.isBlank()) {
            throw new BizException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED);
        }
        String hash = hashOf(requestPayload);
        Instant now = clock.instant();

        boolean acquired = Boolean.TRUE.equals(bookkeepingTx.execute(status ->
                idempotentMapper.tryAcquire(appId, scene, key, hash, now,
                        now.plus(Duration.ofDays(properties.getIdempotent().getRetentionDays())),
                        now.minusSeconds(properties.getIdempotent().getProcessingTimeoutSeconds())) == 1));

        if (!acquired) {
            metrics.idempotentHit(scene, "replay");
            return replay(appId, scene, key, hash, resultType);
        }

        try {
            T result = action.get();
            bookkeepingTx.executeWithoutResult(status ->
                    idempotentMapper.markSuccess(appId, scene, key, txnNoOf(result),
                            toJson(result), clock.instant()));
            metrics.idempotentHit(scene, "executed");
            return result;
        } catch (BizException e) {
            // 确定性失败：固化下来，重试直接返回同样的错误
            bookkeepingTx.executeWithoutResult(status ->
                    idempotentMapper.markFailed(appId, scene, key, e.getErrorCode().name(),
                            truncate(e.getMessage()), clock.instant()));
            metrics.idempotentHit(scene, "biz-failed");
            throw e;
        } catch (RuntimeException e) {
            // 非确定性失败：清掉记录，让调用方的重试能真正重新执行
            bookkeepingTx.executeWithoutResult(status -> idempotentMapper.delete(appId, scene, key));
            metrics.idempotentHit(scene, "system-failed");
            log.warn("幂等键 {}/{} 因系统性失败被释放，允许重试：{}", scene, key, e.toString());
            throw e;
        }
    }

    private <T> T replay(String appId, String scene, String key, String hash, Class<T> resultType) {
        IdempotentRecord record = idempotentMapper.select(appId, scene, key);
        if (record == null) {
            // 抢占失败但记录已消失：说明另一个请求正好因系统性失败释放了它，让调用方重试
            throw new BizException(ErrorCode.IDEMPOTENCY_PROCESSING);
        }
        if (!HashUtil.constantTimeEquals(record.getRequestHash(), hash)) {
            throw new BizException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT, Map.of(
                    "bizScene", scene,
                    "idempotencyKey", key));
        }
        return switch (record.getStatus()) {
            case SUCCESS -> fromJson(record.getResponseBody(), resultType);
            case FAILED -> throw new BizException(resolve(record.getErrorCode()),
                    record.getErrorMessage());
            case PROCESSING -> throw new BizException(ErrorCode.IDEMPOTENCY_PROCESSING);
        };
    }

    /**
     * 请求指纹只覆盖会影响记账结果的字段。
     * 把整个请求体纳入计算会让 remark 这类无关字段的差异被误判为「同键不同参」，
     * 而调用方重试时改动备注是很常见的。
     */
    private String hashOf(Object payload) {
        return HashUtil.sha256Hex(toJson(payload));
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("幂等载荷序列化失败", e);
        }
    }

    private <T> T fromJson(String json, Class<T> type) {
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("幂等结果反序列化失败", e);
        }
    }

    private static ErrorCode resolve(String code) {
        try {
            return ErrorCode.valueOf(code);
        } catch (IllegalArgumentException | NullPointerException e) {
            return ErrorCode.INTERNAL_ERROR;
        }
    }

    /** 结果里若含 txnNo 则冗余存一份，便于运营按流水号反查是哪个幂等键产生的。 */
    private String txnNoOf(Object result) {
        if (result == null) {
            return null;
        }
        try {
            var method = result.getClass().getMethod("txnNo");
            Object value = method.invoke(result);
            return value == null ? null : value.toString();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static String truncate(String message) {
        if (message == null) {
            return null;
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }
}
