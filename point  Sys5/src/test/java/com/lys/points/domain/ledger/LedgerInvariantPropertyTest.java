package com.lys.points.domain.ledger;

import com.lys.points.common.BizException;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.bucket.ExpirePolicy;
import com.lys.points.domain.bucket.ExpiredBucketPolicy;
import com.lys.points.domain.bucket.PointBucket;
import com.lys.points.domain.transaction.Direction;
import com.lys.points.domain.transaction.PointTransaction;
import com.lys.points.domain.transaction.TransactionType;
import com.lys.points.support.InMemoryRepositories;
import com.lys.points.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 属性测试：随机组合操作序列，验证不变式在任何路径下都成立。
 * <p>
 * 逐个场景写用例只能覆盖想得到的路径，而记账缺陷往往藏在「先冻结、再过期、再部分冲正」
 * 这种没人会主动去想的组合里。随机序列的价值就在于它不受想象力限制。
 * <p>
 * 用固定种子而不是真随机：失败时能精确复现，否则一个偶发失败要靠运气才能再现一次。
 */
class LedgerInvariantPropertyTest {

    private static final String APP = "demo";
    private static final String USER = "u-prop";
    private static final String TYPE = "GENERAL";
    private static final int OPERATIONS_PER_RUN = 200;

    @ParameterizedTest(name = "随机种子 {0}")
    @ValueSource(longs = {1L, 7L, 42L, 2026L, 99991L})
    @DisplayName("任意操作序列后，L1/L3 不变式与流水配平始终成立")
    void invariantsHoldForRandomOperationSequences(long seed) {
        Random random = new Random(seed);
        MutableClock clock = MutableClock.at("2026-08-21T02:00:00Z");
        var accounts = new InMemoryRepositories.Accounts();
        var buckets = new InMemoryRepositories.Buckets();
        var transactions = new InMemoryRepositories.Transactions();
        AtomicLong sequence = new AtomicLong();
        LedgerEngine engine = new LedgerEngine(accounts, buckets, transactions, clock,
                ZoneId.of("Asia/Shanghai"), () -> "TX" + sequence.incrementAndGet(), 0L);

        List<PointTransaction> reversibleTxns = new ArrayList<>();
        List<Long> openFreezes = new ArrayList<>();
        LedgerContext context = LedgerContext.ofApp("PROP", null, null, null);

        for (int i = 0; i < OPERATIONS_PER_RUN; i++) {
            PointAccount account = engine.lockAccount(APP, USER, TYPE, true);
            try {
                switch (random.nextInt(7)) {
                    case 0 -> {
                        LedgerResult result = engine.credit(account, 1 + random.nextInt(500),
                                ExpirePolicy.ofDays(1 + random.nextInt(60)),
                                TransactionType.EARN, context);
                        transactions.findById(result.txnId()).ifPresent(reversibleTxns::add);
                    }
                    case 1 -> {
                        LedgerResult result = engine.debit(account, 1 + random.nextInt(300),
                                TransactionType.CONSUME, context);
                        transactions.findById(result.txnId()).ifPresent(reversibleTxns::add);
                    }
                    case 2 -> {
                        LedgerResult result = engine.hold(account, 1 + random.nextInt(200), context);
                        openFreezes.add(result.txnId());
                    }
                    case 3 -> {
                        if (!openFreezes.isEmpty()) {
                            Long freezeTxnId = openFreezes.remove(random.nextInt(openFreezes.size()));
                            long held = transactions.findById(freezeTxnId).orElseThrow().getAmount();
                            engine.finishFreeze(account, freezeTxnId, held,
                                    random.nextInt((int) held + 1), context);
                        }
                    }
                    case 4 -> clock.advance(Duration.ofDays(random.nextInt(20)));
                    case 5 -> engine.settleExpired(account, true);
                    case 6 -> {
                        if (!reversibleTxns.isEmpty()) {
                            PointTransaction original =
                                    reversibleTxns.get(random.nextInt(reversibleTxns.size()));
                            long reversible = original.reversibleAmount();
                            if (reversible > 0) {
                                long amount = 1 + random.nextInt((int) reversible);
                                if (original.getDirection() == Direction.OUT) {
                                    engine.revertDebit(account, original, amount,
                                            ExpiredBucketPolicy.NEW_BUCKET,
                                            ExpirePolicy.ofDays(365), context);
                                } else {
                                    engine.revertCredit(account, original, amount,
                                            ExpiredBucketPolicy.FORCE, context);
                                }
                            }
                        }
                    }
                    default -> {
                    }
                }
            } catch (BizException ignored) {
                // 余额不足、无可冲正额度等业务拒绝是预期内的，属性测试只关心被拒绝后状态是否仍然自洽
            }
            assertInvariants(accounts, buckets, transactions);
        }

        // 时钟前进不是记账操作，过期额度要等下一次记账或定时任务才落账。
        // 因此文档口径的 L1（只统计未过期桶）必须在结算之后校验。
        PointAccount account = engine.lockAccount(APP, USER, TYPE, false);
        engine.settleExpired(account, true);
        long usableAvailable = buckets.all().stream()
                .filter(b -> b.isUsableAt(clock.instant()))
                .mapToLong(PointBucket::getAvailableAmount).sum();
        assertThat(account.getAvailableBalance())
                .as("结算后账户可用应等于未过期桶可用之和").isEqualTo(usableAvailable);
    }

    private void assertInvariants(InMemoryRepositories.Accounts accounts,
                                  InMemoryRepositories.Buckets buckets,
                                  InMemoryRepositories.Transactions transactions) {
        PointAccount account = accounts.lock(APP, USER, TYPE, false);

        // P1：账户三态配平
        assertThat(account.getTotalBalance())
                .isEqualTo(account.getAvailableBalance() + account.getFrozenBalance());
        // P6：余额不为负
        assertThat(account.getAvailableBalance()).isGreaterThanOrEqualTo(0);
        assertThat(account.getFrozenBalance()).isGreaterThanOrEqualTo(0);

        long bucketAvailable = buckets.all().stream()
                .mapToLong(PointBucket::getAvailableAmount).sum();
        long bucketFrozen = buckets.all().stream()
                .mapToLong(PointBucket::getFrozenAmount).sum();

        // P2 / P3：账户余额等于桶合计。这里统计所有桶而非只统计未过期桶——
        // 过期桶在结算前 available 仍大于 0，账户余额也还没减，两边是一致的
        assertThat(account.getAvailableBalance()).isEqualTo(bucketAvailable);
        assertThat(account.getFrozenBalance()).isEqualTo(bucketFrozen);

        // P4 / P5：桶内配平且非负
        buckets.all().forEach(PointBucket::assertInvariant);

        for (PointTransaction txn : transactions.all()) {
            // P8：明细之和等于流水金额
            long entrySum = transactions.findEntries(txn.getId()).stream()
                    .mapToLong(e -> e.getAmount()).sum();
            assertThat(entrySum).as("流水 %s 的明细配平", txn.getTxnNo()).isEqualTo(txn.getAmount());
            // P9：累计冲正不超过原额
            assertThat(txn.getReversedAmount()).isLessThanOrEqualTo(txn.getAmount());
        }

        // P7：账户总额等于流水净额
        long net = transactions.all().stream()
                .mapToLong(t -> switch (t.getDirection()) {
                    case IN -> t.getAmount();
                    case OUT -> -t.getAmount();
                    default -> 0L;
                }).sum();
        assertThat(account.getTotalBalance()).as("账户总额应等于流水净额").isEqualTo(net);
    }
}
