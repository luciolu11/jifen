package com.lys.points.domain.freeze;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 冻结单状态机的测试。
 * <p>
 * 冻结单是唯一一处「一笔金额可以有三种归宿」的地方（确认 / 释放 / 过期作废），
 * 所以每个终态都要断言 amount 被完全分配，不允许有额度悄悄消失。
 */
class FreezeOrderTest {

    private static final Instant NOW = Instant.parse("2026-08-21T02:00:00Z");

    private FreezeOrder order;

    @BeforeEach
    void setUp() {
        order = new FreezeOrder();
        order.setId(1L);
        order.setFreezeNo("FZ-1");
        order.setAmount(600);
    }

    @Test
    @DisplayName("全额确认后进入 CONFIRMED，确认额等于冻结额")
    void fullConfirm() {
        order.confirm(600, 0, 0, NOW);

        assertThat(order.getStatus()).isEqualTo(FreezeStatus.CONFIRMED);
        assertThat(order.getConfirmedAmount()).isEqualTo(600);
        assertThat(order.getFinishedAt()).isEqualTo(NOW);
        order.assertSettled();
    }

    @Test
    @DisplayName("部分确认后，未确认部分记为释放，三项之和等于冻结额")
    void partialConfirm() {
        order.confirm(400, 200, 0, NOW);

        assertThat(order.getStatus()).isEqualTo(FreezeStatus.CONFIRMED);
        assertThat(order.getConfirmedAmount()).isEqualTo(400);
        assertThat(order.getReleasedAmount()).isEqualTo(200);
        order.assertSettled();
    }

    @Test
    @DisplayName("确认时原桶已过期：未确认部分记为过期作废而非释放")
    void partialConfirmWithExpiredRemainder() {
        order.confirm(400, 50, 150, NOW);

        assertThat(order.getExpiredAmount()).isEqualTo(150);
        order.assertSettled();
    }

    @Test
    @DisplayName("主动释放进入 RELEASED")
    void manualRelease() {
        order.release(600, 0, NOW, false);

        assertThat(order.getStatus()).isEqualTo(FreezeStatus.RELEASED);
        assertThat(order.getStatus().isReleased()).isTrue();
        order.assertSettled();
    }

    @Test
    @DisplayName("超时释放进入 TIMEOUT_RELEASED，与主动释放区分开以便排查")
    void timeoutRelease() {
        order.release(600, 0, NOW, true);

        assertThat(order.getStatus()).isEqualTo(FreezeStatus.TIMEOUT_RELEASED);
        assertThat(order.getStatus().isReleased()).isTrue();
        order.assertSettled();
    }

    @Test
    @DisplayName("已确认的单再确认时拒绝，避免重复扣减")
    void confirmedOrderCannotBeConfirmedAgain() {
        order.confirm(600, 0, 0, NOW);

        assertThatThrownBy(() -> order.confirm(600, 0, 0, NOW))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.FREEZE_ORDER_FINISHED);
    }

    @Test
    @DisplayName("已释放的单不能再确认，也不能再释放")
    void releasedOrderIsTerminal() {
        order.release(600, 0, NOW, false);

        assertThatThrownBy(() -> order.confirm(100, 500, 0, NOW))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> order.release(600, 0, NOW, false))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("确认额超过冻结额时拒绝，并返回两个金额供调用方比对")
    void confirmAmountCannotExceedFrozenAmount() {
        assertThatThrownBy(() -> order.validateConfirmAmount(700))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.getErrorCode()).isEqualTo(ErrorCode.CONFIRM_AMOUNT_EXCEED);
                    assertThat(biz.getDetails())
                            .containsEntry("confirmAmount", 700L)
                            .containsEntry("freezeAmount", 600L);
                });
    }

    @Test
    @DisplayName("确认额为负时拒绝")
    void negativeConfirmAmountIsRejected() {
        assertThatThrownBy(() -> order.validateConfirmAmount(-1))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.AMOUNT_INVALID);
    }

    @Test
    @DisplayName("确认额为 0 等价于全额释放")
    void zeroConfirmIsFullRelease() {
        order.validateConfirmAmount(0);
        order.confirm(0, 600, 0, NOW);

        assertThat(order.getConfirmedAmount()).isZero();
        assertThat(order.getReleasedAmount()).isEqualTo(600);
        order.assertSettled();
    }

    @Test
    @DisplayName("终态三项之和对不上冻结额时抛断言异常，这是代码缺陷而非业务错误")
    void unbalancedSettlementIsADefect() {
        assertThatThrownBy(() -> order.confirm(400, 100, 0, NOW))
                .isInstanceOf(LedgerAssertionException.class);
    }

    @Test
    @DisplayName("超时判定以时刻比较为准，恰好到点即算超时")
    void timeoutBoundaryIsInclusive() {
        order.setTimeoutAt(NOW);

        assertThat(order.isTimeoutAt(NOW)).isTrue();
        assertThat(order.isTimeoutAt(NOW.minusSeconds(1))).isFalse();
    }

    @Test
    @DisplayName("未设置超时时刻的冻结单永不被超时任务回收")
    void orderWithoutTimeoutIsNeverReclaimed() {
        assertThat(order.isTimeoutAt(NOW.plusSeconds(86400))).isFalse();
    }
}
