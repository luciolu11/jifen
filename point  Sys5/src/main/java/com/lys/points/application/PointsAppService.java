package com.lys.points.application;

import com.lys.points.application.dto.Requests;
import com.lys.points.application.dto.Responses;
import com.lys.points.application.idempotent.IdempotentExecutor;
import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.config.PointsProperties;
import com.lys.points.domain.PointsConstants;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.bucket.ExpirePolicy;
import com.lys.points.domain.bucket.ExpireStrategy;
import com.lys.points.domain.ledger.LedgerContext;
import com.lys.points.domain.ledger.LedgerEngine;
import com.lys.points.domain.ledger.LedgerResult;
import com.lys.points.domain.transaction.TransactionType;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 发放与扣减的应用服务。
 * <p>
 * 事务边界用 {@link TransactionTemplate} 显式声明而不是 {@code @Transactional}：
 * 这里的调用链是「幂等抢占（独立事务）→ 业务记账（本事务）→ 幂等落结果（独立事务）」，
 * 注解方式既表达不了这个嵌套关系，也容易因为同类内调用而静默失效。
 * <p>
 * 事务内只做数据库操作，不发 MQ、不写 Redis、不调外部接口——这些操作无法随事务回滚，
 * 一旦事务失败就会留下「消息发了但账没记」的不一致。
 */
@Service
public class PointsAppService {

    private final LedgerEngine ledgerEngine;
    private final IdempotentExecutor idempotent;
    private final AppRegistry appRegistry;
    private final PointsProperties properties;
    private final LedgerMetrics metrics;
    private final TransactionTemplate tx;

    public PointsAppService(LedgerEngine ledgerEngine, IdempotentExecutor idempotent,
                            AppRegistry appRegistry, PointsProperties properties,
                            LedgerMetrics metrics, PlatformTransactionManager transactionManager) {
        this.ledgerEngine = ledgerEngine;
        this.idempotent = idempotent;
        this.appRegistry = appRegistry;
        this.properties = properties;
        this.metrics = metrics;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public Responses.Txn earn(String appId, Requests.Earn request, String idempotencyKey) {
        validateAmount(request.amount());
        return idempotent.execute(appId, "EARN", idempotencyKey, fingerprint(
                        "userId", request.userId(),
                        "pointType", pointType(request.pointType()),
                        "amount", request.amount(),
                        "bizType", request.bizType(),
                        "bizNo", request.bizNo()),
                Responses.Txn.class,
                () -> tx.execute(status -> {
                    PointAccount account = ledgerEngine.lockAccount(
                            appId, request.userId(), pointType(request.pointType()), true);
                    ExpirePolicy policy = resolveExpirePolicy(appId, request.expireStrategy(),
                            request.expireDays(), request.expireAt());
                    LedgerResult result = ledgerEngine.credit(account, request.amount(), policy,
                            TransactionType.EARN,
                            LedgerContext.ofApp(request.bizType(), request.bizNo(),
                                    idempotencyKey, request.remark()));
                    metrics.txn("EARN", "success");
                    metrics.amount("EARN", request.amount());
                    return Responses.Txn.from(result);
                }));
    }

    public Responses.Txn consume(String appId, Requests.Consume request, String idempotencyKey) {
        validateAmount(request.amount());
        return idempotent.execute(appId, "CONSUME", idempotencyKey, fingerprint(
                        "userId", request.userId(),
                        "pointType", pointType(request.pointType()),
                        "amount", request.amount(),
                        "bizType", request.bizType(),
                        "bizNo", request.bizNo()),
                Responses.Txn.class,
                () -> tx.execute(status -> {
                    PointAccount account = ledgerEngine.lockAccount(
                            appId, request.userId(), pointType(request.pointType()), false);
                    LedgerResult result = ledgerEngine.debit(account, request.amount(),
                            TransactionType.CONSUME,
                            LedgerContext.ofApp(request.bizType(), request.bizNo(),
                                    idempotencyKey, request.remark()));
                    metrics.txn("CONSUME", "success");
                    metrics.amount("CONSUME", request.amount());
                    return Responses.Txn.from(result);
                }));
    }

    private void validateAmount(Long amount) {
        if (amount == null || amount <= 0) {
            throw new BizException(ErrorCode.AMOUNT_INVALID);
        }
        if (amount > properties.getEarn().getMaxAmountPerRequest()) {
            throw new BizException(ErrorCode.AMOUNT_EXCEED_LIMIT, Map.of(
                    "amount", amount,
                    "limit", properties.getEarn().getMaxAmountPerRequest()));
        }
    }

    ExpirePolicy resolveExpirePolicy(String appId, ExpireStrategy strategy,
                                     Integer days, Instant expireAt) {
        if (strategy == null) {
            return ExpirePolicy.ofDays(appRegistry.defaultExpireDays(appId));
        }
        return switch (strategy) {
            case DAYS -> ExpirePolicy.ofDays(days == null ? appRegistry.defaultExpireDays(appId) : days);
            case FIXED -> ExpirePolicy.ofFixed(expireAt);
            case NEVER -> ExpirePolicy.never();
        };
    }

    static String pointType(String pointType) {
        return pointType == null || pointType.isBlank() ? PointsConstants.DEFAULT_POINT_TYPE : pointType;
    }

    /**
     * 幂等指纹只覆盖影响记账结果的字段，刻意排除 remark 之类的描述性字段——
     * 调用方重试时改备注是常见操作，不应被判定为「同键不同参」。
     */
    static Map<String, Object> fingerprint(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }
}
