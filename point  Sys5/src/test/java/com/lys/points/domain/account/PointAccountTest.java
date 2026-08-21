package com.lys.points.domain.account;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 账户三态余额的行为测试。
 * <p>
 * 每个用例都以「total = available + frozen」收尾，因为这条等式一旦漂移，
 * 后续所有基于总额的查询和对账都会跟着错，而且错得很安静。
 */
class PointAccountTest {

    private PointAccount account;

    @BeforeEach
    void setUp() {
        account = new PointAccount();
        account.setId(1L);
        account.credit(1000);
    }

    private void assertBalances(long total, long available, long frozen) {
        assertThat(account.getTotalBalance()).isEqualTo(total);
        assertThat(account.getAvailableBalance()).isEqualTo(available);
        assertThat(account.getFrozenBalance()).isEqualTo(frozen);
        account.assertInvariant();
    }

    @Test
    @DisplayName("发放同时增加总额与可用额")
    void creditIncreasesTotalAndAvailable() {
        account.credit(500);
        assertBalances(1500, 1500, 0);
    }

    @Test
    @DisplayName("扣减同时减少总额与可用额")
    void debitDecreasesTotalAndAvailable() {
        account.debit(300, false);
        assertBalances(700, 700, 0);
    }

    @Test
    @DisplayName("扣减超过可用余额时拒绝，并返回缺口")
    void debitBeyondAvailableIsRejected() {
        assertThatThrownBy(() -> account.debit(1500, false))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);
                    assertThat(biz.getDetails()).containsEntry("shortage", 500L);
                });
        assertBalances(1000, 1000, 0);
    }

    @Test
    @DisplayName("FORCE 冲正允许可用余额为负，此时仍要保持三态配平")
    void debitCanGoNegativeWhenExplicitlyAllowed() {
        account.debit(1500, true);
        assertBalances(-500, -500, 0);
    }

    @Test
    @DisplayName("冻结只在可用与冻结之间搬运，总额不变")
    void holdKeepsTotalUnchanged() {
        account.hold(400);
        assertBalances(1000, 600, 400);
    }

    @Test
    @DisplayName("冻结超过可用余额时拒绝")
    void holdBeyondAvailableIsRejected() {
        assertThatThrownBy(() -> account.hold(1500))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);
        assertBalances(1000, 1000, 0);
    }

    @Test
    @DisplayName("释放把冻结额退回可用，总额不变")
    void releaseMovesFrozenBackToAvailable() {
        account.hold(400);
        account.release(150);
        assertBalances(1000, 750, 250);
    }

    @Test
    @DisplayName("确认扣减同时减少冻结额与总额，可用额不受影响")
    void settleFrozenReducesTotalAndFrozen() {
        account.hold(400);
        account.settleFrozen(400);
        assertBalances(600, 600, 0);
    }

    /**
     * 释放超额是代码缺陷而非业务异常，因此抛的是断言异常。
     * 这个区分很重要：业务异常会被幂等层缓存成「确定性失败」，
     * 而代码缺陷必须让调用方重试后仍然暴露出来。
     */
    @Test
    @DisplayName("释放超过冻结额抛断言异常，而不是业务异常")
    void releaseBeyondFrozenIsADefect() {
        account.hold(100);
        assertThatThrownBy(() -> account.release(200))
                .isInstanceOf(LedgerAssertionException.class);
    }

    @Test
    @DisplayName("金额非正一律拒绝，避免用零金额刷流水")
    void nonPositiveAmountsAreRejected() {
        assertThatThrownBy(() -> account.credit(0))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.AMOUNT_INVALID);
        assertThatThrownBy(() -> account.debit(-1, false))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> account.hold(0))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("账户冻结时禁止扣减，但仍允许发放")
    void frozenAccountBlocksDebitButAllowsCredit() {
        account.setStatus(AccountStatus.FROZEN);

        assertThatThrownBy(() -> account.requireDebitable())
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_FROZEN);
        // 风控封禁期间发放仍要入账，否则用户解封后会凭空少一笔应得积分
        account.requireCreditable();
    }

    @Test
    @DisplayName("账户关闭后发放与扣减都被拒绝")
    void closedAccountBlocksEverything() {
        account.setStatus(AccountStatus.CLOSED);

        assertThatThrownBy(() -> account.requireCreditable())
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_CLOSED);
        assertThatThrownBy(() -> account.requireDebitable())
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_CLOSED);
    }

    @Test
    @DisplayName("冲正发放抹掉累计获得，冲正扣减抹掉累计消费")
    void reversalAdjustsAggregateCounters() {
        account.addEarned(1000);
        account.addConsumed(300);

        account.subtractEarned(200);
        account.subtractConsumed(100);

        assertThat(account.getTotalEarned()).isEqualTo(800);
        assertThat(account.getTotalConsumed()).isEqualTo(200);
    }
}
