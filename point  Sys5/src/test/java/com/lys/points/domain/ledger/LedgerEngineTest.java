package com.lys.points.domain.ledger;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.bucket.ExpirePolicy;
import com.lys.points.domain.bucket.ExpiredBucketPolicy;
import com.lys.points.domain.bucket.PointBucket;
import com.lys.points.domain.transaction.EntryType;
import com.lys.points.domain.transaction.PointTransaction;
import com.lys.points.domain.transaction.TransactionEntry;
import com.lys.points.domain.transaction.TransactionType;
import com.lys.points.support.InMemoryRepositories;
import com.lys.points.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 记账引擎的行为测试。
 * <p>
 * 用内存仓储而非数据库，是因为这里要验证的是记账逻辑本身：分摊顺序、金额去向、
 * 不变式维持。这些跟持久化无关，用真实数据库只会让每个用例慢几百毫秒，
 * 却不会多发现任何一个逻辑缺陷。
 */
class LedgerEngineTest {

    private static final String APP = "demo";
    private static final String USER = "u-1001";
    private static final String TYPE = "GENERAL";

    private MutableClock clock;
    private InMemoryRepositories.Accounts accounts;
    private InMemoryRepositories.Buckets buckets;
    private InMemoryRepositories.Transactions transactions;
    private LedgerEngine engine;

    @BeforeEach
    void setUp() {
        // 北京时间 2026-08-21 10:00
        clock = MutableClock.at("2026-08-21T02:00:00Z");
        accounts = new InMemoryRepositories.Accounts();
        buckets = new InMemoryRepositories.Buckets();
        transactions = new InMemoryRepositories.Transactions();
        AtomicLong sequence = new AtomicLong();
        engine = new LedgerEngine(accounts, buckets, transactions, clock,
                ZoneId.of("Asia/Shanghai"), () -> "TX" + sequence.incrementAndGet(), 0L);
    }

    private PointAccount account() {
        return engine.lockAccount(APP, USER, TYPE, true);
    }

    private LedgerResult earn(long amount, int expireDays) {
        return engine.credit(account(), amount, ExpirePolicy.ofDays(expireDays),
                TransactionType.EARN, LedgerContext.ofApp("TEST", null, null, null));
    }

    @Nested
    @DisplayName("发放")
    class Earning {

        @Test
        @DisplayName("发放后余额与桶同步增加，并留下 CREDIT 明细")
        void creditsAccountAndBucket() {
            LedgerResult result = earn(100, 30);

            PointAccount account = account();
            assertThat(account.getTotalBalance()).isEqualTo(100);
            assertThat(account.getAvailableBalance()).isEqualTo(100);
            assertThat(account.getTotalEarned()).isEqualTo(100);
            assertThat(buckets.all()).hasSize(1);
            assertThat(buckets.all().get(0).getAvailableAmount()).isEqualTo(100);

            List<TransactionEntry> entries = transactions.findEntries(result.txnId());
            assertThat(entries).hasSize(1);
            assertThat(entries.get(0).getEntryType()).isEqualTo(EntryType.CREDIT);
            assertThat(entries.get(0).getAmount()).isEqualTo(100);
        }

        @Test
        @DisplayName("同日同有效期的多次发放合并进同一个桶，避免桶数量随发放次数膨胀")
        void mergesIntoSameBucket() {
            earn(100, 30);
            earn(50, 30);

            assertThat(buckets.all()).hasSize(1);
            assertThat(buckets.all().get(0).getEarnedAmount()).isEqualTo(150);
            assertThat(account().getAvailableBalance()).isEqualTo(150);
        }

        @Test
        @DisplayName("有效期不同则分桶，因为它们的过期时刻不同")
        void separatesByExpiry() {
            earn(100, 30);
            earn(50, 60);

            assertThat(buckets.all()).hasSize(2);
        }

        @Test
        @DisplayName("有效期按业务时区的自然日算，用户看到的是一个整天")
        void expiryAlignsToBusinessDayEnd() {
            LedgerResult result = earn(100, 30);
            PointBucket bucket = buckets.all().get(0);

            // 北京时间 2026-09-20 23:59:59 == UTC 2026-09-20 15:59:59
            assertThat(bucket.getExpireAt().toString()).isEqualTo("2026-09-20T15:59:59Z");
            assertThat(result.amount()).isEqualTo(100);
        }
    }

    @Nested
    @DisplayName("扣减")
    class Consuming {

        @Test
        @DisplayName("按 FEFO 跨桶扣减，先扣最早过期的")
        void consumesEarliestExpiringFirst() {
            earn(100, 60);
            earn(50, 10);

            LedgerResult result = engine.debit(account(), 80, TransactionType.CONSUME,
                    LedgerContext.ofApp("ORDER", "O-1", null, null));

            List<TransactionEntry> entries = transactions.findEntries(result.txnId());
            assertThat(entries).hasSize(2);
            // 10 天有效期的桶先被扣光
            assertThat(entries.get(0).getAmount()).isEqualTo(50);
            assertThat(entries.get(1).getAmount()).isEqualTo(30);
            assertThat(account().getAvailableBalance()).isEqualTo(70);
            assertThat(account().getTotalConsumed()).isEqualTo(80);
        }

        @Test
        @DisplayName("余额不足整笔拒绝，账户与桶都不变")
        void rejectsWhenInsufficient() {
            earn(50, 30);

            assertThatThrownBy(() -> engine.debit(account(), 80, TransactionType.CONSUME,
                    LedgerContext.ofApp("ORDER", "O-1", null, null)))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);

            assertThat(account().getAvailableBalance()).isEqualTo(50);
            assertThat(buckets.all().get(0).getConsumedAmount()).isZero();
        }

        @Test
        @DisplayName("扣减前先做懒结算，已过期的额度不会被扣到")
        void settlesExpiredBeforeConsuming() {
            earn(100, 10);
            earn(200, 90);

            clock.advanceDays(20);

            engine.debit(account(), 150, TransactionType.CONSUME,
                    LedgerContext.ofApp("ORDER", "O-1", null, null));

            PointAccount account = account();
            assertThat(account.getTotalExpired()).isEqualTo(100);
            assertThat(account.getAvailableBalance()).isEqualTo(50);
            assertThat(transactions.byType(TransactionType.EXPIRE)).hasSize(1);
        }
    }

    @Nested
    @DisplayName("冻结")
    class Freezing {

        @Test
        @DisplayName("冻结只在可用与冻结之间搬运，总额不变")
        void holdKeepsTotalUnchanged() {
            earn(100, 30);

            engine.hold(account(), 40, LedgerContext.ofApp("ORDER", "O-1", null, null));

            PointAccount account = account();
            assertThat(account.getTotalBalance()).isEqualTo(100);
            assertThat(account.getAvailableBalance()).isEqualTo(60);
            assertThat(account.getFrozenBalance()).isEqualTo(40);
        }

        @Test
        @DisplayName("部分确认：未确认的部分自动退回可用")
        void partialConfirmReleasesRemainder() {
            earn(100, 30);
            LedgerResult freeze = engine.hold(account(), 40,
                    LedgerContext.ofApp("ORDER", "O-1", null, null));

            UnfreezeOutcome outcome = engine.finishFreeze(account(), freeze.txnId(), 40, 25,
                    LedgerContext.ofApp("ORDER", "O-1", null, null));

            assertThat(outcome.settled()).isEqualTo(25);
            assertThat(outcome.released()).isEqualTo(15);
            assertThat(outcome.expired()).isZero();

            PointAccount account = account();
            assertThat(account.getTotalBalance()).isEqualTo(75);
            assertThat(account.getAvailableBalance()).isEqualTo(75);
            assertThat(account.getFrozenBalance()).isZero();
        }

        @Test
        @DisplayName("冻结期间原桶过期：未确认部分作废而不是退回，因为它本就该在过期时消失")
        void expiredBucketIsNotReleasedBack() {
            earn(100, 10);
            LedgerResult freeze = engine.hold(account(), 60,
                    LedgerContext.ofApp("ORDER", "O-1", null, null));

            clock.advanceDays(20);

            UnfreezeOutcome outcome = engine.finishFreeze(account(), freeze.txnId(), 60, 0,
                    LedgerContext.ofApp("ORDER", "O-1", null, null));

            assertThat(outcome.released()).isZero();
            assertThat(outcome.expired()).isEqualTo(60);

            PointAccount account = account();
            assertThat(account.getFrozenBalance()).isZero();
            assertThat(account.getAvailableBalance()).isZero();
            assertThat(account.getTotalBalance()).isZero();
        }

        @Test
        @DisplayName("确认金额超过冻结额时拒绝")
        void rejectsConfirmBeyondFrozenAmount() {
            earn(100, 30);
            LedgerResult freeze = engine.hold(account(), 40,
                    LedgerContext.ofApp("ORDER", "O-1", null, null));

            assertThatThrownBy(() -> engine.finishFreeze(account(), freeze.txnId(), 40, 50,
                    LedgerContext.ofApp("ORDER", "O-1", null, null)))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getErrorCode())
                    .isEqualTo(ErrorCode.CONFIRM_AMOUNT_EXCEED);
        }
    }

    @Nested
    @DisplayName("过期")
    class Expiring {

        @Test
        @DisplayName("到期后可用额度作废，并写一笔 EXPIRE 流水")
        void expiresAvailableAmount() {
            earn(100, 10);
            clock.advanceDays(20);

            long expired = engine.settleExpired(account(), true);

            assertThat(expired).isEqualTo(100);
            assertThat(account().getTotalBalance()).isZero();
            assertThat(account().getTotalExpired()).isEqualTo(100);
            assertThat(transactions.byType(TransactionType.EXPIRE)).hasSize(1);
        }

        @Test
        @DisplayName("重复执行过期结算不会重复扣减")
        void expiryIsIdempotent() {
            earn(100, 10);
            clock.advanceDays(20);

            engine.settleExpired(account(), true);
            long second = engine.settleExpired(account(), true);

            assertThat(second).isZero();
            assertThat(account().getTotalExpired()).isEqualTo(100);
            assertThat(transactions.byType(TransactionType.EXPIRE)).hasSize(1);
        }
    }

    @Nested
    @DisplayName("冲正")
    class Reversing {

        private PointTransaction consume(long amount) {
            LedgerResult result = engine.debit(account(), amount, TransactionType.CONSUME,
                    LedgerContext.ofApp("ORDER", "O-1", null, null));
            return transactions.findById(result.txnId()).orElseThrow();
        }

        @Test
        @DisplayName("冲正扣减把积分退回原桶，有效期保持不变")
        void reversalReturnsToOriginalBucket() {
            earn(100, 30);
            PointTransaction original = consume(60);
            PointBucket bucket = buckets.all().get(0);

            engine.revertDebit(account(), original, 60, ExpiredBucketPolicy.REJECT,
                    ExpirePolicy.ofDays(365), LedgerContext.ofApp("REVERSAL", null, null, null));

            assertThat(buckets.all()).hasSize(1);
            assertThat(bucket.getAvailableAmount()).isEqualTo(100);
            assertThat(bucket.getConsumedAmount()).isZero();
            assertThat(account().getAvailableBalance()).isEqualTo(100);
            assertThat(account().getTotalConsumed()).isZero();
        }

        @Test
        @DisplayName("部分冲正两次，累计不得超过原流水金额")
        void partialReversalsCannotExceedOriginal() {
            earn(100, 30);
            PointTransaction original = consume(60);

            engine.revertDebit(account(), original, 40, ExpiredBucketPolicy.REJECT,
                    ExpirePolicy.ofDays(365), LedgerContext.ofApp("REVERSAL", null, null, null));

            assertThat(original.getReversedAmount()).isEqualTo(40);
            assertThatThrownBy(() -> engine.revertDebit(account(), original, 30,
                    ExpiredBucketPolicy.REJECT, ExpirePolicy.ofDays(365),
                    LedgerContext.ofApp("REVERSAL", null, null, null)))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getErrorCode())
                    .isEqualTo(ErrorCode.REVERSAL_AMOUNT_EXCEED);
        }

        @Test
        @DisplayName("原桶已过期且策略为 REJECT：整笔拒绝，并给出可退上限")
        void rejectsWhenOriginalBucketExpired() {
            earn(100, 10);
            PointTransaction original = consume(60);
            clock.advanceDays(20);

            assertThatThrownBy(() -> engine.revertDebit(account(), original, 60,
                    ExpiredBucketPolicy.REJECT, ExpirePolicy.ofDays(365),
                    LedgerContext.ofApp("REVERSAL", null, null, null)))
                    .isInstanceOf(BizException.class)
                    .satisfies(e -> {
                        BizException biz = (BizException) e;
                        assertThat(biz.getErrorCode()).isEqualTo(ErrorCode.REVERSAL_BUCKET_EXPIRED);
                        assertThat(biz.getDetails()).containsKey("expiredBucketIds");
                    });
        }

        @Test
        @DisplayName("原桶已过期且策略为 NEW_BUCKET：退到当日新桶")
        void createsNewBucketWhenAllowed() {
            earn(100, 10);
            PointTransaction original = consume(60);
            clock.advanceDays(20);

            LedgerResult result = engine.revertDebit(account(), original, 60,
                    ExpiredBucketPolicy.NEW_BUCKET, ExpirePolicy.ofDays(365),
                    LedgerContext.ofApp("REVERSAL", null, null, null));

            assertThat(result.amount()).isEqualTo(60);
            assertThat(account().getAvailableBalance()).isEqualTo(60);
            assertThat(buckets.all()).hasSize(2);
        }

        @Test
        @DisplayName("冲正发放从原桶扣回，抹掉 earned 而不是记一笔消费")
        void reversalOfEarnReducesEarned() {
            LedgerResult earn = earn(100, 30);
            PointTransaction original = transactions.findById(earn.txnId()).orElseThrow();

            engine.revertCredit(account(), original, 40, ExpiredBucketPolicy.REJECT,
                    LedgerContext.ofApp("REVERSAL", null, null, null));

            PointBucket bucket = buckets.all().get(0);
            assertThat(bucket.getEarnedAmount()).isEqualTo(60);
            assertThat(bucket.getConsumedAmount()).isZero();
            assertThat(account().getAvailableBalance()).isEqualTo(60);
            assertThat(account().getTotalEarned()).isEqualTo(60);
        }

        @Test
        @DisplayName("冲正发放但积分已被花掉且策略为 REJECT：拒绝并给出可扣上限")
        void rejectsReversalOfSpentEarn() {
            LedgerResult earn = earn(100, 30);
            PointTransaction original = transactions.findById(earn.txnId()).orElseThrow();
            consume(80);

            assertThatThrownBy(() -> engine.revertCredit(account(), original, 100,
                    ExpiredBucketPolicy.REJECT, LedgerContext.ofApp("REVERSAL", null, null, null)))
                    .isInstanceOf(BizException.class)
                    .satisfies(e -> {
                        BizException biz = (BizException) e;
                        assertThat(biz.getErrorCode()).isEqualTo(ErrorCode.REVERSAL_INSUFFICIENT);
                        assertThat(biz.getDetails()).containsEntry("reversibleAmount", 20L);
                    });
        }

        @Test
        @DisplayName("冲正发放余额不足且策略为 FORCE：按 FEFO 扣其他桶补足")
        void forcePolicyFallsBackToOtherBuckets() {
            LedgerResult earn = earn(100, 30);
            PointTransaction original = transactions.findById(earn.txnId()).orElseThrow();
            consume(80);
            earn(200, 60);

            LedgerResult result = engine.revertCredit(account(), original, 100,
                    ExpiredBucketPolicy.FORCE, LedgerContext.ofApp("REVERSAL", null, null, null));

            assertThat(result.amount()).isEqualTo(100);
            assertThat(account().getAvailableBalance()).isEqualTo(120);

            List<TransactionEntry> entries = transactions.findEntries(result.txnId());
            assertThat(entries).extracting(TransactionEntry::getEntryType)
                    .containsExactly(EntryType.REVERT_DEBIT, EntryType.DEBIT);
        }

        @Test
        @DisplayName("冻结与过期类型的流水不可冲正")
        void rejectsNonReversibleTypes() {
            earn(100, 30);
            LedgerResult freeze = engine.hold(account(), 40,
                    LedgerContext.ofApp("ORDER", "O-1", null, null));
            PointTransaction freezeTxn = transactions.findById(freeze.txnId()).orElseThrow();

            assertThatThrownBy(() -> engine.revertDebit(account(), freezeTxn, 40,
                    ExpiredBucketPolicy.REJECT, ExpirePolicy.ofDays(365),
                    LedgerContext.ofApp("REVERSAL", null, null, null)))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getErrorCode())
                    .isEqualTo(ErrorCode.TXN_TYPE_NOT_REVERSIBLE);
        }
    }

    @Test
    @DisplayName("完整生命周期后，账户三态余额与桶合计始终一致")
    void keepsAccountAndBucketsConsistentThroughFullLifecycle() {
        earn(500, 30);
        earn(300, 90);
        engine.debit(account(), 200, TransactionType.CONSUME,
                LedgerContext.ofApp("ORDER", "O-1", null, null));
        LedgerResult freeze = engine.hold(account(), 150,
                LedgerContext.ofApp("ORDER", "O-2", null, null));
        engine.finishFreeze(account(), freeze.txnId(), 150, 100,
                LedgerContext.ofApp("ORDER", "O-2", null, null));

        clock.advance(Duration.ofDays(40));
        engine.settleExpired(account(), true);

        PointAccount account = account();
        long bucketAvailable = buckets.all().stream()
                .filter(b -> b.isUsableAt(clock.instant()))
                .mapToLong(PointBucket::getAvailableAmount).sum();
        long bucketFrozen = buckets.all().stream()
                .mapToLong(PointBucket::getFrozenAmount).sum();

        assertThat(account.getAvailableBalance()).isEqualTo(bucketAvailable);
        assertThat(account.getFrozenBalance()).isEqualTo(bucketFrozen);
        assertThat(account.getTotalBalance())
                .isEqualTo(account.getAvailableBalance() + account.getFrozenBalance());
        buckets.all().forEach(PointBucket::assertInvariant);
    }
}
