package com.lys.points.domain.transaction;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 流水的冲正额度控制。
 * <p>
 * 这是防止「凭空产生积分」的最后一道闸门：账户锁失效、并发绕过、调用方重试，
 * 最终都会落到「累计冲正额有没有超过原额」这一个判断上。
 */
class PointTransactionTest {

    private PointTransaction txn(TransactionType type, long amount, long reversed) {
        PointTransaction txn = new PointTransaction();
        txn.setId(1L);
        txn.setTxnNo("TX-1");
        txn.setTxnType(type);
        txn.setDirection(type.direction());
        txn.setAmount(amount);
        txn.setReversedAmount(reversed);
        return txn;
    }

    @Test
    @DisplayName("可冲正额等于原额减去已冲正额")
    void reversibleAmountIsRemainder() {
        assertThat(txn(TransactionType.CONSUME, 300, 100).reversibleAmount()).isEqualTo(200);
    }

    @Test
    @DisplayName("多次部分冲正逐次累加")
    void partialReversalsAccumulate() {
        PointTransaction txn = txn(TransactionType.CONSUME, 300, 0);

        txn.reverse(100);
        txn.reverse(150);

        assertThat(txn.getReversedAmount()).isEqualTo(250);
        assertThat(txn.reversibleAmount()).isEqualTo(50);
    }

    @Test
    @DisplayName("冲正额超过剩余可冲正额时拒绝，并给出四个金额供调用方定位")
    void reversalBeyondRemainderIsRejected() {
        PointTransaction txn = txn(TransactionType.CONSUME, 300, 250);

        assertThatThrownBy(() -> txn.reverse(100))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.getErrorCode()).isEqualTo(ErrorCode.REVERSAL_AMOUNT_EXCEED);
                    assertThat(biz.getDetails())
                            .containsEntry("requestedAmount", 100L)
                            .containsEntry("originalAmount", 300L)
                            .containsEntry("totalReversedAmount", 250L)
                            .containsEntry("reversibleAmount", 50L);
                });
        assertThat(txn.getReversedAmount()).isEqualTo(250);
    }

    @Test
    @DisplayName("冲正额非正时拒绝")
    void nonPositiveReversalIsRejected() {
        PointTransaction txn = txn(TransactionType.CONSUME, 300, 0);

        assertThatThrownBy(() -> txn.reverse(0))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.AMOUNT_INVALID);
        assertThatThrownBy(() -> txn.reverse(-10)).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("已冲正满的流水在校验阶段就被拒绝，不必等到分摊算完")
    void fullyReversedTransactionIsNotReversible() {
        PointTransaction txn = txn(TransactionType.CONSUME, 300, 300);

        assertThatThrownBy(txn::requireReversible)
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.getErrorCode()).isEqualTo(ErrorCode.REVERSAL_AMOUNT_EXCEED);
                    assertThat(biz.getDetails()).containsEntry("reversibleAmount", 0L);
                });
    }

    @ParameterizedTest
    @EnumSource(value = TransactionType.class,
            names = {"EARN", "CONSUME", "SETTLE", "ADJUST_IN", "ADJUST_OUT"})
    @DisplayName("业务操作类的流水可以冲正")
    void businessTransactionsAreReversible(TransactionType type) {
        txn(type, 300, 0).requireReversible();
        assertThat(type.isReversible()).isTrue();
    }

    /**
     * 冻结/释放有自己的状态机，过期是系统行为，冲正的冲正会形成引用环——
     * 三类都不该走冲正通道，需要撤销时各有各的正确做法。
     */
    @ParameterizedTest
    @EnumSource(value = TransactionType.class,
            names = {"FREEZE", "UNFREEZE", "EXPIRE", "REVERSAL_IN", "REVERSAL_OUT"})
    @DisplayName("冻结、释放、过期与冲正本身都不可冲正")
    void nonBusinessTransactionsAreNotReversible(TransactionType type) {
        PointTransaction txn = txn(type, 300, 0);

        assertThatThrownBy(txn::requireReversible)
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.TXN_TYPE_NOT_REVERSIBLE);
        assertThatThrownBy(type::reversalType).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("冲正流水的方向与原流水相反")
    void reversalTypeFlipsDirection() {
        assertThat(TransactionType.CONSUME.reversalType()).isEqualTo(TransactionType.REVERSAL_IN);
        assertThat(TransactionType.SETTLE.reversalType()).isEqualTo(TransactionType.REVERSAL_IN);
        assertThat(TransactionType.EARN.reversalType()).isEqualTo(TransactionType.REVERSAL_OUT);
        assertThat(TransactionType.ADJUST_IN.reversalType()).isEqualTo(TransactionType.REVERSAL_OUT);
    }

    @Test
    @DisplayName("只有 IN/OUT 计入总额，冻结与释放在 L2 对账求和时被跳过")
    void onlyInAndOutAffectTotal() {
        assertThat(Direction.IN.affectsTotal()).isTrue();
        assertThat(Direction.OUT.affectsTotal()).isTrue();
        assertThat(Direction.HOLD.affectsTotal()).isFalse();
        assertThat(Direction.RELEASE.affectsTotal()).isFalse();
    }

    @Test
    @DisplayName("每种流水类型的方向与文档一致")
    void directionsMatchSpecification() {
        assertThat(TransactionType.EARN.direction()).isEqualTo(Direction.IN);
        assertThat(TransactionType.CONSUME.direction()).isEqualTo(Direction.OUT);
        assertThat(TransactionType.FREEZE.direction()).isEqualTo(Direction.HOLD);
        assertThat(TransactionType.UNFREEZE.direction()).isEqualTo(Direction.RELEASE);
        assertThat(TransactionType.SETTLE.direction()).isEqualTo(Direction.OUT);
        assertThat(TransactionType.EXPIRE.direction()).isEqualTo(Direction.OUT);
    }

    @Test
    @DisplayName("明细能转成分摊记录，供冲正时反向执行")
    void entryConvertsToAllocation() {
        TransactionEntry entry = TransactionEntry.of(1L, 88L, EntryType.DEBIT, 120,
                java.time.Instant.parse("2026-09-20T15:59:59Z"),
                java.time.Instant.parse("2026-08-21T02:00:00Z"));

        assertThat(entry.toAllocation().bucketId()).isEqualTo(88L);
        assertThat(entry.toAllocation().amount()).isEqualTo(120);
    }
}
