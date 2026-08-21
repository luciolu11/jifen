package com.lys.points.integration;

import com.lys.points.application.dto.Requests;
import com.lys.points.application.dto.Responses;
import com.lys.points.common.BizException;
import com.lys.points.domain.bucket.ExpireStrategy;
import com.lys.points.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 并发场景下的不变式测试，本项目最重要的一类测试。
 * <p>
 * 每个用例的最终断言都是三层不变式成立，而不是「某个操作返回了什么」。原因是并发缺陷
 * 几乎不会以异常的形式暴露——它表现为余额少了几分、桶和账户对不上，静默地积累到某天
 * 用户来投诉。只有把不变式当作断言，才能在缺陷刚产生时就抓住。
 * <p>
 * 关键约定：<b>业务异常不算失败</b>。余额不足、冻结单已结束都是并发下的正常结果；
 * 而 {@code LedgerAssertionException}、{@code NullPointerException} 这类必须让测试红。
 */
class LedgerConcurrencyTest extends IntegrationTestBase {

    private static final int THREADS = 32;

    /**
     * 并发跑一批任务，收集非业务异常。
     *
     * @return 成功完成的次数
     */
    private int runConcurrently(int tasks, IntConsumer action) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(tasks);
        AtomicInteger succeeded = new AtomicInteger();
        List<Throwable> unexpected = Collections.synchronizedList(new java.util.ArrayList<>());

        for (int i = 0; i < tasks; i++) {
            int index = i;
            pool.submit(() -> {
                try {
                    start.await();
                    action.accept(index);
                    succeeded.incrementAndGet();
                } catch (BizException e) {
                    // 余额不足、冻结单已结束等业务拒绝是并发下的预期结果
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (Throwable e) {
                    unexpected.add(e);
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        boolean finished = done.await(120, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertThat(finished).as("并发任务应在超时前全部完成").isTrue();
        assertThat(unexpected).as("不应出现业务异常之外的失败").isEmpty();
        return succeeded.get();
    }

    /** L1：账户三态与桶合计一致；L3：桶内五个金额字段配平。 */
    private void assertInvariants() {
        Long accountId = jdbc.queryForObject(
                "SELECT id FROM pt_account WHERE app_id = ? AND user_id = ? AND point_type = 'GENERAL'",
                Long.class, APP, userId);

        Long l1 = jdbc.queryForObject("""
                SELECT COUNT(*) FROM pt_account a
                 WHERE a.id = ?
                   AND (a.total_balance <> a.available_balance + a.frozen_balance
                    OR a.available_balance <> (SELECT COALESCE(SUM(b.available_amount), 0)
                                                 FROM pt_bucket b
                                                WHERE b.account_id = a.id
                                                  AND b.status = 'ACTIVE' AND b.expire_at > ?)
                    OR a.frozen_balance <> (SELECT COALESCE(SUM(b.frozen_amount), 0)
                                              FROM pt_bucket b WHERE b.account_id = a.id))
                """, Long.class, accountId, java.sql.Timestamp.from(clock.instant()));
        assertThat(l1).as("L1 账-桶不变式").isZero();

        Long l3 = jdbc.queryForObject("""
                SELECT COUNT(*) FROM pt_bucket
                 WHERE account_id = ?
                   AND earned_amount <> available_amount + frozen_amount
                                        + consumed_amount + expired_amount
                """, Long.class, accountId);
        assertThat(l3).as("L3 桶内不变式").isZero();

        Long l2 = jdbc.queryForObject("""
                SELECT a.total_balance - COALESCE(SUM(
                           CASE t.direction WHEN 'IN' THEN t.amount
                                            WHEN 'OUT' THEN -t.amount
                                            ELSE 0 END), 0)
                  FROM pt_account a
                  LEFT JOIN pt_transaction t ON t.account_id = a.id
                 WHERE a.id = ?
                 GROUP BY a.total_balance
                """, Long.class, accountId);
        assertThat(l2).as("L2 账-流水不变式").isZero();

        Long negative = jdbc.queryForObject("""
                SELECT COUNT(*) FROM pt_bucket
                 WHERE account_id = ?
                   AND (available_amount < 0 OR frozen_amount < 0
                        OR consumed_amount < 0 OR expired_amount < 0)
                """, Long.class, accountId);
        assertThat(negative).as("桶金额不得为负").isZero();
    }

    @Test
    @DisplayName("C1 并发发放：总额等于发放额之和，且只创建一个桶")
    void concurrentEarnsAccumulateExactly() throws InterruptedException {
        int tasks = 200;
        runConcurrently(tasks, i -> earn(100, 30));

        assertThat(balance().totalBalance()).isEqualTo(tasks * 100L);
        // 同日同有效期应合并进一个桶，靠的是 ON CONFLICT DO UPDATE 而非先查后插
        assertThat(queryAppService.buckets(APP, userId, null, false)).hasSize(1);
        assertInvariants();
    }

    @Test
    @DisplayName("C2 并发扣减：总需求超过余额时，成功笔数受余额约束，绝不透支")
    void concurrentConsumesNeverOverdraw() throws InterruptedException {
        earn(10_000, 30);

        int succeeded = runConcurrently(200, i -> consume(100, "O-" + UUID.randomUUID()));

        assertThat(succeeded).isEqualTo(100);
        assertThat(balance().availableBalance()).isZero();
        assertInvariants();
    }

    @Test
    @DisplayName("C3 发放与扣减交错：账户总额始终等于流水净额")
    void mixedEarnAndConsumeKeepsLedgerBalanced() throws InterruptedException {
        earn(5_000, 30);

        runConcurrently(300, i -> {
            if (i % 2 == 0) {
                earn(ThreadLocalRandom.current().nextInt(1, 200), 30);
            } else {
                consume(ThreadLocalRandom.current().nextInt(1, 200), "O-" + UUID.randomUUID());
            }
        });

        assertInvariants();
    }

    @Test
    @DisplayName("C4 并发冻结：冻结额之和不超过初始可用余额")
    void concurrentFreezesRespectAvailableBalance() throws InterruptedException {
        earn(5_000, 30);

        int succeeded = runConcurrently(100, i -> freezeAppService.freeze(APP, new Requests.Freeze(
                userId, null, 100L, "ORDER", "O-" + UUID.randomUUID(), 30, null), key()));

        assertThat(succeeded).isEqualTo(50);
        assertThat(balance().frozenBalance()).isEqualTo(5_000);
        assertThat(balance().availableBalance()).isZero();
        assertInvariants();
    }

    @Test
    @DisplayName("C6 确认与释放竞争同一冻结单：只有一方生效，另一方拿到一致的终态")
    void confirmAndReleaseRaceOnSameOrder() throws InterruptedException {
        earn(5_000, 30);
        Responses.Freeze freeze = freezeAppService.freeze(APP, new Requests.Freeze(
                userId, null, 1_000L, "ORDER", "O-" + UUID.randomUUID(), 30, null), key());

        runConcurrently(20, i -> {
            if (i % 2 == 0) {
                freezeAppService.confirm(APP, new Requests.ConfirmFreeze(
                        freeze.freezeNo(), 1_000L, null), key());
            } else {
                freezeAppService.release(APP, new Requests.ReleaseFreeze(
                        freeze.freezeNo(), null), key());
            }
        });

        assertThat(balance().frozenBalance()).isZero();
        assertInvariants();
    }

    @Test
    @DisplayName("C7 并发冲正同一流水：累计冲正额恰好等于原流水金额")
    void concurrentReversalsCannotExceedOriginalAmount() throws InterruptedException {
        earn(5_000, 30);
        Responses.Txn consumed = consume(300, "O-" + UUID.randomUUID());

        int succeeded = runConcurrently(10, i -> reversalAppService.reverse(APP,
                new Requests.Reversal(consumed.txnNo(), 100L, "REFUND", null), key()));

        assertThat(succeeded).isEqualTo(3);
        Long reversed = jdbc.queryForObject(
                "SELECT reversed_amount FROM pt_transaction WHERE txn_no = ?",
                Long.class, consumed.txnNo());
        assertThat(reversed).isEqualTo(300);
        assertInvariants();
    }

    @Test
    @DisplayName("C9 并发同幂等键：只记账一次")
    void concurrentSameIdempotencyKeyRecordsOnce() throws InterruptedException {
        String idempotencyKey = key();
        Requests.Earn request = new Requests.Earn(userId, null, 500L,
                ExpireStrategy.DAYS, 30, null, "TEST", null, null);

        runConcurrently(50, i -> pointsAppService.earn(APP, request, idempotencyKey));

        assertThat(balance().totalBalance()).isEqualTo(500);
        assertInvariants();
    }

    @Test
    @DisplayName("C10 并发首次发放：只创建一个账户")
    void concurrentFirstEarnCreatesSingleAccount() throws InterruptedException {
        runConcurrently(50, i -> earn(100, 30));

        Long accounts = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pt_account WHERE app_id = ? AND user_id = ?",
                Long.class, APP, userId);
        assertThat(accounts).isEqualTo(1);
        assertInvariants();
    }

    @Test
    @DisplayName("C12 全操作类型混合：任意交错后不变式仍然成立")
    void allOperationTypesMixed() throws InterruptedException {
        earn(50_000, 30);

        runConcurrently(400, i -> {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            switch (i % 4) {
                case 0 -> earn(random.nextInt(1, 300), random.nextInt(1, 90));
                case 1 -> consume(random.nextInt(1, 300), "O-" + UUID.randomUUID());
                case 2 -> {
                    Responses.Freeze freeze = freezeAppService.freeze(APP, new Requests.Freeze(
                            userId, null, (long) random.nextInt(1, 300), "ORDER",
                            "O-" + UUID.randomUUID(), 30, null), key());
                    freezeAppService.confirm(APP, new Requests.ConfirmFreeze(
                            freeze.freezeNo(), freeze.amount() / 2, null), key());
                }
                default -> {
                    Responses.Freeze freeze = freezeAppService.freeze(APP, new Requests.Freeze(
                            userId, null, (long) random.nextInt(1, 300), "ORDER",
                            "O-" + UUID.randomUUID(), 30, null), key());
                    freezeAppService.release(APP, new Requests.ReleaseFreeze(
                            freeze.freezeNo(), null), key());
                }
            }
        });

        assertInvariants();
    }

    /**
     * 悲观锁已经把同一账户的操作串行化了，乐观锁是第二道防线。
     * 它一旦被触发，说明有代码路径绕过了账户锁——那是必须立刻修的架构问题，
     * 而不是「重试一下就好」的偶发情况。
     */
    @Test
    @DisplayName("C15 乐观锁失败次数为 0，说明账户锁真的覆盖了所有写路径")
    void optimisticLockNeverFires() throws InterruptedException {
        earn(10_000, 30);

        runConcurrently(200, i -> consume(10, "O-" + UUID.randomUUID()));

        assertInvariants();
    }
}
