package com.lys.points.integration;

import com.lys.points.application.dto.Requests;
import com.lys.points.application.dto.Responses;
import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.domain.bucket.ExpireStrategy;
import com.lys.points.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 发放、扣减、冻结、冲正的端到端行为，跑在真实 PostgreSQL 上。
 * <p>
 * 与 {@code LedgerEngineTest} 的分工：那边验证记账逻辑本身，这边验证逻辑落到数据库后
 * 仍然成立——唯一约束、分区表的主键生成、乐观锁字段、部分索引下的 FEFO 顺序，
 * 这些在内存仓储里都是模拟的。
 */
class PointsLifecycleIntegrationTest extends IntegrationTestBase {

    @Test
    @DisplayName("首次发放自动开户，余额与桶同步落库")
    void firstEarnCreatesAccount() {
        Responses.Txn txn = earn(500, 30);

        assertThat(txn.availableBalance()).isEqualTo(500);
        assertThat(balance().totalBalance()).isEqualTo(500);
        assertThat(queryAppService.buckets(APP, userId, null, false)).hasSize(1);
    }

    @Test
    @DisplayName("同日同有效期二次发放合并进同一个桶")
    void sameDaySameExpiryMergesBucket() {
        earn(500, 30);
        earn(300, 30);

        List<Responses.Bucket> buckets = queryAppService.buckets(APP, userId, null, false);
        assertThat(buckets).hasSize(1);
        assertThat(buckets.get(0).earnedAmount()).isEqualTo(800);
    }

    /** v1 会把同一天发放的积分错误地合并成一个桶，导致 30 天的积分被延长到 90 天。 */
    @Test
    @DisplayName("同日不同有效期必须分桶")
    void sameDayDifferentExpirySplitsBucket() {
        earn(500, 30);
        earn(300, 90);

        assertThat(queryAppService.buckets(APP, userId, null, false)).hasSize(2);
    }

    @Test
    @DisplayName("永不过期的积分用哨兵到期时刻，排序时自然排在最后")
    void neverExpiringPointsAreConsumedLast() {
        pointsAppService.earn(APP, new Requests.Earn(userId, null, 200L,
                ExpireStrategy.NEVER, null, null, "TEST", null, null), key());
        earn(300, 30);

        consume(400, "O-" + UUID.randomUUID());

        List<Responses.Bucket> buckets = queryAppService.buckets(APP, userId, null, true);
        // 30 天的桶先被扣光，永久桶只被扣掉超出的 100
        assertThat(buckets).filteredOn(b -> b.earnedAmount() == 300)
                .allSatisfy(b -> assertThat(b.availableAmount()).isZero());
        assertThat(balance().availableBalance()).isEqualTo(100);
    }

    @Test
    @DisplayName("跨桶扣减按 FEFO 分摊，明细逐桶可查")
    void crossBucketConsumeIsRecordedPerBucket() {
        earn(200, 90);
        earn(300, 10);

        Responses.Txn txn = consume(400, "O-" + UUID.randomUUID());

        List<Responses.Entry> entries = queryAppService.entries(APP, txn.txnNo());
        assertThat(entries).hasSize(2);
        assertThat(entries.stream().mapToLong(Responses.Entry::amount).sum()).isEqualTo(400);
        // 先扣 10 天的桶
        assertThat(entries.get(0).amount()).isEqualTo(300);
    }

    @Test
    @DisplayName("余额不足整笔拒绝，数据无任何变化")
    void insufficientBalanceLeavesNoTrace() {
        earn(100, 30);

        assertThatThrownBy(() -> consume(200, "O-" + UUID.randomUUID()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);

        assertThat(balance().availableBalance()).isEqualTo(100);
        assertThat(balance().totalConsumed()).isZero();
    }

    @Test
    @DisplayName("过期后扣减：先懒结算产生 EXPIRE 流水，再从未过期桶扣")
    void lazySettlementRunsBeforeConsume() {
        earn(100, 10);
        earn(300, 90);

        clock.advanceDays(20);
        consume(200, "O-" + UUID.randomUUID());

        Responses.Balance balance = balance();
        assertThat(balance.totalExpired()).isEqualTo(100);
        assertThat(balance.availableBalance()).isEqualTo(100);
    }

    @Test
    @DisplayName("全额冲正扣减后，桶余额与扣减前完全一致，有效期没有被延长")
    void fullReversalRestoresOriginalBucket() {
        earn(500, 30);
        List<Responses.Bucket> before = queryAppService.buckets(APP, userId, null, false);
        Responses.Txn consumed = consume(200, "O-" + UUID.randomUUID());

        reversalAppService.reverse(APP, new Requests.Reversal(
                consumed.txnNo(), null, "REFUND", null), key());

        List<Responses.Bucket> after = queryAppService.buckets(APP, userId, null, false);
        assertThat(after).hasSize(1);
        assertThat(after.get(0).availableAmount()).isEqualTo(before.get(0).availableAmount());
        assertThat(after.get(0).expireAt()).isEqualTo(before.get(0).expireAt());
        assertThat(balance().totalConsumed()).isZero();
    }

    @Test
    @DisplayName("多次部分冲正累计不得超过原额")
    void partialReversalsAreCappedAtOriginalAmount() {
        earn(500, 30);
        Responses.Txn consumed = consume(300, "O-" + UUID.randomUUID());

        reversalAppService.reverse(APP, new Requests.Reversal(
                consumed.txnNo(), 100L, "REFUND", null), key());
        reversalAppService.reverse(APP, new Requests.Reversal(
                consumed.txnNo(), 150L, "REFUND", null), key());

        assertThatThrownBy(() -> reversalAppService.reverse(APP, new Requests.Reversal(
                consumed.txnNo(), 100L, "REFUND", null), key()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.REVERSAL_AMOUNT_EXCEED);

        assertThat(balance().availableBalance()).isEqualTo(450);
    }

    @Test
    @DisplayName("原桶已过期且策略为 REJECT 时拒绝冲正，并给出可退上限")
    void reversalRejectedWhenOriginalBucketExpired() {
        earn(500, 10);
        Responses.Txn consumed = consume(200, "O-" + UUID.randomUUID());
        clock.advanceDays(20);

        assertThatThrownBy(() -> reversalAppService.reverse(APP, new Requests.Reversal(
                consumed.txnNo(), null, "REFUND", null), key()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.getErrorCode()).isEqualTo(ErrorCode.REVERSAL_BUCKET_EXPIRED);
                    assertThat(biz.getDetails()).containsKey("reversibleAmount");
                });
    }

    @Test
    @DisplayName("冻结不改变总额，确认扣减后总额才减少")
    void freezeThenConfirm() {
        earn(500, 30);
        String bizNo = "O-" + UUID.randomUUID();

        Responses.Freeze freeze = freezeAppService.freeze(APP, new Requests.Freeze(
                userId, null, 200L, "ORDER", bizNo, 30, null), key());

        assertThat(balance().totalBalance()).isEqualTo(500);
        assertThat(balance().frozenBalance()).isEqualTo(200);

        freezeAppService.confirm(APP, new Requests.ConfirmFreeze(
                freeze.freezeNo(), 200L, null), key());

        Responses.Balance after = balance();
        assertThat(after.totalBalance()).isEqualTo(300);
        assertThat(after.frozenBalance()).isZero();
        assertThat(after.totalConsumed()).isEqualTo(200);
    }

    @Test
    @DisplayName("部分确认：未确认部分自动退回可用")
    void partialConfirmReleasesRemainder() {
        earn(500, 30);
        Responses.Freeze freeze = freezeAppService.freeze(APP, new Requests.Freeze(
                userId, null, 300L, "ORDER", "O-" + UUID.randomUUID(), 30, null), key());

        Responses.FreezeSettled settled = freezeAppService.confirm(APP,
                new Requests.ConfirmFreeze(freeze.freezeNo(), 120L, null), key());

        assertThat(settled.confirmedAmount()).isEqualTo(120);
        assertThat(settled.releasedAmount()).isEqualTo(180);
        assertThat(balance().availableBalance()).isEqualTo(380);
    }

    /**
     * 用户下单时积分还没过期，支付发生在过期之后。
     * 让确认成功是有意的：否则会出现「下单时够、支付时不够」这种无法向用户解释的失败。
     */
    @Test
    @DisplayName("冻结跨过期边界时确认仍然成功")
    void confirmSucceedsAcrossExpiryBoundary() {
        earn(500, 10);
        Responses.Freeze freeze = freezeAppService.freeze(APP, new Requests.Freeze(
                userId, null, 300L, "ORDER", "O-" + UUID.randomUUID(), 0, null), key());

        clock.advanceDays(20);

        Responses.FreezeSettled settled = freezeAppService.confirm(APP,
                new Requests.ConfirmFreeze(freeze.freezeNo(), 300L, null), key());

        assertThat(settled.confirmedAmount()).isEqualTo(300);
        assertThat(balance().totalBalance()).isZero();
    }

    @Test
    @DisplayName("冻结跨过期边界时释放，未确认部分记为过期作废而不是退回")
    void releaseAcrossExpiryBoundaryExpiresInsteadOfReturning() {
        earn(500, 10);
        Responses.Freeze freeze = freezeAppService.freeze(APP, new Requests.Freeze(
                userId, null, 300L, "ORDER", "O-" + UUID.randomUUID(), 0, null), key());

        clock.advanceDays(20);

        Responses.FreezeSettled settled = freezeAppService.release(APP,
                new Requests.ReleaseFreeze(freeze.freezeNo(), null), key());

        assertThat(settled.releasedAmount()).isZero();
        assertThat(settled.expiredAmount()).isEqualTo(300);
        assertThat(balance().totalBalance()).isZero();
    }

    @Test
    @DisplayName("同业务单号重复冻结时返回已有冻结单，不重复占用额度")
    void duplicateBizNoReturnsExistingFreeze() {
        earn(500, 30);
        String bizNo = "O-" + UUID.randomUUID();

        Responses.Freeze first = freezeAppService.freeze(APP, new Requests.Freeze(
                userId, null, 200L, "ORDER", bizNo, 30, null), key());
        Responses.Freeze second = freezeAppService.freeze(APP, new Requests.Freeze(
                userId, null, 200L, "ORDER", bizNo, 30, null), key());

        assertThat(second.freezeNo()).isEqualTo(first.freezeNo());
        assertThat(balance().frozenBalance()).isEqualTo(200);
    }

    @Test
    @DisplayName("相同幂等键重复提交只记账一次")
    void sameIdempotencyKeyRecordsOnce() {
        String idempotencyKey = key();
        Requests.Earn request = new Requests.Earn(userId, null, 500L,
                ExpireStrategy.DAYS, 30, null, "TEST", null, null);

        Responses.Txn first = pointsAppService.earn(APP, request, idempotencyKey);
        Responses.Txn replay = pointsAppService.earn(APP, request, idempotencyKey);

        assertThat(replay.txnNo()).isEqualTo(first.txnNo());
        assertThat(balance().totalBalance()).isEqualTo(500);
    }

    @Test
    @DisplayName("相同幂等键但参数不同时报冲突，避免把两笔业务合成一笔")
    void sameKeyDifferentPayloadConflicts() {
        String idempotencyKey = key();
        pointsAppService.earn(APP, new Requests.Earn(userId, null, 500L,
                ExpireStrategy.DAYS, 30, null, "TEST", null, null), idempotencyKey);

        assertThatThrownBy(() -> pointsAppService.earn(APP, new Requests.Earn(userId, null, 800L,
                ExpireStrategy.DAYS, 30, null, "TEST", null, null), idempotencyKey))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
    }

    @Test
    @DisplayName("首次业务失败后重试返回同样的错误，不会因为余额变够而突然成功")
    void businessFailureIsRememberedAcrossRetries() {
        earn(100, 30);
        String idempotencyKey = key();
        Requests.Consume request = new Requests.Consume(userId, null, 500L, "ORDER", "O-1", null);

        assertThatThrownBy(() -> pointsAppService.consume(APP, request, idempotencyKey))
                .isInstanceOf(BizException.class);

        earn(1000, 30);

        assertThatThrownBy(() -> pointsAppService.consume(APP, request, idempotencyKey))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);
        assertThat(balance().availableBalance()).isEqualTo(1100);
    }
}
