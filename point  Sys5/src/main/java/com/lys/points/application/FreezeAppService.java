package com.lys.points.application;

import com.lys.points.application.dto.Requests;
import com.lys.points.application.dto.Responses;
import com.lys.points.application.idempotent.IdempotentExecutor;
import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;
import com.lys.points.common.util.NoGenerator;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.freeze.FreezeOrder;
import com.lys.points.domain.freeze.FreezeStatus;
import com.lys.points.domain.ledger.LedgerContext;
import com.lys.points.domain.ledger.LedgerEngine;
import com.lys.points.domain.ledger.LedgerResult;
import com.lys.points.domain.ledger.UnfreezeOutcome;
import com.lys.points.domain.repository.AccountRepository;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import com.lys.points.infrastructure.persistence.mapper.FreezeOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 冻结、确认扣减与释放。
 * <p>
 * 加锁顺序固定为「账户 → 冻结单」。顺序不统一是死锁的经典成因，而这两张表的操作
 * 在确认与超时释放两条路径上都会同时出现，一旦一条路径反着来就会互相等待。
 */
@Service
public class FreezeAppService {

    private final LedgerEngine ledgerEngine;
    private final AccountRepository accountRepository;
    private final FreezeOrderMapper freezeOrderMapper;
    private final IdempotentExecutor idempotent;
    private final AppRegistry appRegistry;
    private final NoGenerator noGenerator;
    private final Clock clock;
    private final LedgerMetrics metrics;
    private final TransactionTemplate tx;

    public FreezeAppService(LedgerEngine ledgerEngine, AccountRepository accountRepository,
                            FreezeOrderMapper freezeOrderMapper, IdempotentExecutor idempotent,
                            AppRegistry appRegistry, NoGenerator noGenerator, Clock clock,
                            LedgerMetrics metrics, PlatformTransactionManager transactionManager) {
        this.ledgerEngine = ledgerEngine;
        this.accountRepository = accountRepository;
        this.freezeOrderMapper = freezeOrderMapper;
        this.idempotent = idempotent;
        this.appRegistry = appRegistry;
        this.noGenerator = noGenerator;
        this.clock = clock;
        this.metrics = metrics;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public Responses.Freeze freeze(String appId, Requests.Freeze request, String idempotencyKey) {
        return idempotent.execute(appId, "FREEZE", idempotencyKey, PointsAppService.fingerprint(
                        "userId", request.userId(),
                        "pointType", PointsAppService.pointType(request.pointType()),
                        "amount", request.amount(),
                        "bizType", request.bizType(),
                        "bizNo", request.bizNo()),
                Responses.Freeze.class,
                () -> tx.execute(status -> doFreeze(appId, request, idempotencyKey)));
    }

    private Responses.Freeze doFreeze(String appId, Requests.Freeze request, String idempotencyKey) {
        // 业务单号唯一约束是冻结的天然幂等键，即使调用方漏传幂等键也不会重复冻结
        FreezeOrder existing = freezeOrderMapper.selectByBizNo(appId, request.bizType(), request.bizNo());
        if (existing != null) {
            if (existing.getAmount() != request.amount()) {
                throw new BizException(ErrorCode.FREEZE_BIZ_NO_DUPLICATED, Map.of(
                        "freezeNo", existing.getFreezeNo(),
                        "existingAmount", existing.getAmount(),
                        "requestAmount", request.amount()));
            }
            PointAccount account = accountRepository.findById(existing.getAccountId()).orElseThrow();
            return new Responses.Freeze(existing.getFreezeNo(), existing.getAmount(),
                    existing.getStatus().name(), existing.getTimeoutAt(),
                    account.getAvailableBalance(), account.getFrozenBalance());
        }

        Instant now = clock.instant();
        PointAccount account = ledgerEngine.lockAccount(
                appId, request.userId(), PointsAppService.pointType(request.pointType()), false);

        long freezeOrderId = freezeOrderMapper.nextId();
        LedgerResult result = ledgerEngine.hold(account, request.amount(),
                LedgerContext.ofApp(request.bizType(), request.bizNo(), idempotencyKey, request.remark())
                        .withFreezeOrder(freezeOrderId));

        int timeoutMinutes = request.timeoutMinutes() == null
                ? appRegistry.defaultFreezeTimeoutMinutes(appId)
                : request.timeoutMinutes();

        FreezeOrder order = new FreezeOrder();
        order.setId(freezeOrderId);
        order.setFreezeNo(noGenerator.nextFreezeNo());
        order.setAccountId(account.getId());
        order.setAppId(appId);
        order.setUserId(request.userId());
        order.setAmount(request.amount());
        order.setStatus(FreezeStatus.FROZEN);
        order.setBizType(request.bizType());
        order.setBizNo(request.bizNo());
        order.setFreezeTxnId(result.txnId());
        // 0 表示不超时：某些业务的履约周期不确定，强制超时反而会造成额度被错误释放
        order.setTimeoutAt(timeoutMinutes > 0 ? now.plusSeconds(timeoutMinutes * 60L) : null);
        order.setRemark(request.remark());
        order.setCreatedAt(now);
        freezeOrderMapper.insert(order);

        metrics.txn("FREEZE", "success");
        metrics.amount("FREEZE", request.amount());
        return new Responses.Freeze(order.getFreezeNo(), order.getAmount(), order.getStatus().name(),
                order.getTimeoutAt(), result.availableBalance(), result.frozenBalance());
    }

    public Responses.FreezeSettled confirm(String appId, Requests.ConfirmFreeze request,
                                           String idempotencyKey) {
        return idempotent.execute(appId, "CONFIRM_FREEZE", idempotencyKey,
                PointsAppService.fingerprint(
                        "freezeNo", request.freezeNo(),
                        "confirmAmount", request.confirmAmount()),
                Responses.FreezeSettled.class,
                () -> tx.execute(status -> settle(appId, request.freezeNo(),
                        request.confirmAmount(), false, request.remark())));
    }

    public Responses.FreezeSettled release(String appId, Requests.ReleaseFreeze request,
                                           String idempotencyKey) {
        return idempotent.execute(appId, "RELEASE_FREEZE", idempotencyKey,
                PointsAppService.fingerprint("freezeNo", request.freezeNo()),
                Responses.FreezeSettled.class,
                () -> tx.execute(status -> settle(appId, request.freezeNo(), 0L, false, request.remark())));
    }

    /**
     * 结束冻结单。
     *
     * @param confirmAmount 确认扣减的金额，0 表示全额释放
     * @param byTimeout     是否由超时任务触发，只影响终态名称，不影响金额计算
     */
    public Responses.FreezeSettled settle(String appId, String freezeNo, long confirmAmount,
                                          boolean byTimeout, String remark) {
        FreezeOrder peek = freezeOrderMapper.selectByNo(appId, freezeNo);
        if (peek == null) {
            throw new BizException(ErrorCode.FREEZE_ORDER_NOT_FOUND);
        }

        // 先锁账户再锁冻结单，与超时释放任务保持同一顺序
        PointAccount account = accountRepository.lockById(peek.getAccountId());
        FreezeOrder order = freezeOrderMapper.lockByNo(freezeNo);

        if (order.getStatus().isFinished()) {
            return alreadySettled(order, account, confirmAmount);
        }
        order.validateConfirmAmount(confirmAmount);

        LedgerContext context = LedgerContext
                .ofApp(order.getBizType(), order.getBizNo(), null, remark)
                .withFreezeOrder(order.getId());
        UnfreezeOutcome outcome = ledgerEngine.finishFreeze(account, order.getFreezeTxnId(),
                order.getAmount(), confirmAmount, context);

        Instant now = clock.instant();
        if (confirmAmount > 0) {
            order.confirm(outcome.settled(), outcome.released(), outcome.expired(), now);
        } else {
            order.release(outcome.released(), outcome.expired(), now, byTimeout);
        }
        int rows = freezeOrderMapper.updateFinished(order, now);
        if (rows != 1) {
            throw new LedgerAssertionException(
                    "冻结单状态更新失败，说明有并发路径未持有账户锁：freezeNo=" + freezeNo);
        }

        metrics.txn(confirmAmount > 0 ? "SETTLE" : "UNFREEZE", "success");
        return new Responses.FreezeSettled(order.getFreezeNo(), order.getStatus().name(),
                outcome.settled(), outcome.released(), outcome.expired(),
                account.getAvailableBalance(), account.getFrozenBalance(),
                outcome.results().stream().map(LedgerResult::txnNo).toList());
    }

    /**
     * 冻结单已是终态时的重复请求。
     * <p>
     * 参数一致就返回当时的结果而不是报错：调用方超时重试是常态，让它拿到一致的终态
     * 比抛「已完成」更有用；参数不一致才是真正的业务冲突，必须报错。
     */
    private Responses.FreezeSettled alreadySettled(FreezeOrder order, PointAccount account,
                                                   long confirmAmount) {
        if (order.getConfirmedAmount() != confirmAmount) {
            throw new BizException(ErrorCode.FREEZE_ORDER_FINISHED, Map.of(
                    "freezeNo", order.getFreezeNo(),
                    "status", order.getStatus().name(),
                    "confirmedAmount", order.getConfirmedAmount()));
        }
        return new Responses.FreezeSettled(order.getFreezeNo(), order.getStatus().name(),
                order.getConfirmedAmount(), order.getReleasedAmount(), order.getExpiredAmount(),
                account.getAvailableBalance(), account.getFrozenBalance(), List.of());
    }

    public Responses.FreezeDetail query(String appId, String freezeNo) {
        FreezeOrder order = freezeOrderMapper.selectByNo(appId, freezeNo);
        if (order == null) {
            throw new BizException(ErrorCode.FREEZE_ORDER_NOT_FOUND);
        }
        return Responses.FreezeDetail.from(order);
    }
}
