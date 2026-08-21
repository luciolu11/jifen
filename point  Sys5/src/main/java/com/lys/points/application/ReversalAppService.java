package com.lys.points.application;

import com.lys.points.application.dto.Requests;
import com.lys.points.application.dto.Responses;
import com.lys.points.application.idempotent.IdempotentExecutor;
import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.bucket.ExpirePolicy;
import com.lys.points.domain.bucket.ExpiredBucketPolicy;
import com.lys.points.domain.ledger.LedgerContext;
import com.lys.points.domain.ledger.LedgerEngine;
import com.lys.points.domain.ledger.LedgerResult;
import com.lys.points.domain.repository.AccountRepository;
import com.lys.points.domain.repository.TransactionRepository;
import com.lys.points.domain.transaction.PointTransaction;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ReversalAppService {

    private final LedgerEngine ledgerEngine;
    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final IdempotentExecutor idempotent;
    private final AppRegistry appRegistry;
    private final LedgerMetrics metrics;
    private final TransactionTemplate tx;

    public ReversalAppService(LedgerEngine ledgerEngine, AccountRepository accountRepository,
                              TransactionRepository transactionRepository,
                              IdempotentExecutor idempotent, AppRegistry appRegistry,
                              LedgerMetrics metrics, PlatformTransactionManager transactionManager) {
        this.ledgerEngine = ledgerEngine;
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.idempotent = idempotent;
        this.appRegistry = appRegistry;
        this.metrics = metrics;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public Responses.Txn reverse(String appId, Requests.Reversal request, String idempotencyKey) {
        return idempotent.execute(appId, "REVERSAL", idempotencyKey, PointsAppService.fingerprint(
                        "originalTxnNo", request.originalTxnNo(),
                        "amount", request.amount()),
                Responses.Txn.class,
                () -> tx.execute(status -> doReverse(appId, request, idempotencyKey)));
    }

    private Responses.Txn doReverse(String appId, Requests.Reversal request, String idempotencyKey) {
        PointTransaction peek = transactionRepository.findByNo(appId, request.originalTxnNo())
                .orElseThrow(() -> new BizException(ErrorCode.ORIGINAL_TXN_NOT_FOUND));
        peek.requireReversible();

        // 先锁账户，再重新读原流水：reversed_amount 可能在读到锁之间被其他冲正改过
        PointAccount account = accountRepository.lockById(peek.getAccountId());
        PointTransaction original = transactionRepository.findById(peek.getId())
                .orElseThrow(() -> new BizException(ErrorCode.ORIGINAL_TXN_NOT_FOUND));
        original.requireReversible();

        long amount = request.amount() == null ? original.reversibleAmount() : request.amount();
        ExpiredBucketPolicy policy = appRegistry.expiredBucketPolicy(appId);
        LedgerContext context = LedgerContext.ofApp("REVERSAL", request.reason(),
                idempotencyKey, request.remark());

        LedgerResult result;
        switch (original.getDirection()) {
            case OUT -> {
                // 原流水减少了余额，冲正要把积分退回原桶
                ExpirePolicy fallback = ExpirePolicy.ofDays(appRegistry.defaultExpireDays(appId));
                result = ledgerEngine.revertDebit(account, original, amount, policy, fallback, context);
            }
            case IN -> result = ledgerEngine.revertCredit(account, original, amount, policy, context);
            default -> throw new BizException(ErrorCode.TXN_TYPE_NOT_REVERSIBLE);
        }

        metrics.reversal("success");
        metrics.txn(original.getDirection() == com.lys.points.domain.transaction.Direction.OUT
                ? "REVERSAL_IN" : "REVERSAL_OUT", "success");
        return Responses.Txn.from(result);
    }
}
