package com.lys.points.domain.bucket;

import com.lys.points.common.LedgerAssertionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PointBucketTest {

    private static final Instant NOW = Instant.parse("2026-08-21T00:00:00Z");
    private static final Instant EXPIRE_AT = Instant.parse("2026-09-30T23:59:59Z");

    private PointBucket newBucket(long amount) {
        PointBucket bucket = PointBucket.newBucket(1L, LocalDate.parse("2026-08-21"), EXPIRE_AT, NOW);
        bucket.setId(1L);
        bucket.credit(amount);
        return bucket;
    }

    @Test
    @DisplayName("每次金额搬运后 earned = available + frozen + consumed + expired 恒成立")
    void keepsL3Invariant() {
        PointBucket bucket = newBucket(100);

        bucket.hold(30);
        bucket.debit(20);
        bucket.settle(10);
        bucket.release(20);

        assertThat(bucket.getEarnedAmount()).isEqualTo(100);
        assertThat(bucket.getAvailableAmount() + bucket.getFrozenAmount()
                + bucket.getConsumedAmount() + bucket.getExpiredAmount()).isEqualTo(100);
        bucket.assertInvariant();
    }

    @Test
    @DisplayName("到期只作废可用额度，被冻结占用的额度保持悬挂")
    void expireLeavesFrozenAmountHanging() {
        PointBucket bucket = newBucket(100);
        bucket.hold(40);

        long expired = bucket.expireAvailable();

        assertThat(expired).isEqualTo(60);
        assertThat(bucket.getFrozenAmount()).isEqualTo(40);
        assertThat(bucket.getExpiredAmount()).isEqualTo(60);
        // 仍有冻结额悬挂，所以不能直接关闭
        assertThat(bucket.getStatus()).isEqualTo(BucketStatus.EXPIRED);
    }

    @Test
    @DisplayName("没有冻结额悬挂时，到期直接关闭")
    void expireClosesBucketWhenNothingHeld() {
        PointBucket bucket = newBucket(100);

        assertThat(bucket.expireAvailable()).isEqualTo(100);
        assertThat(bucket.getStatus()).isEqualTo(BucketStatus.CLOSED);
    }

    @Test
    @DisplayName("悬挂的冻结额作废后，桶才关闭")
    void expiringHeldAmountClosesBucket() {
        PointBucket bucket = newBucket(100);
        bucket.hold(40);
        bucket.expireAvailable();

        bucket.expireFrozen(40);

        assertThat(bucket.getStatus()).isEqualTo(BucketStatus.CLOSED);
        assertThat(bucket.getExpiredAmount()).isEqualTo(100);
    }

    @Test
    @DisplayName("冲正发放减 earned 而不是加 consumed，避免累计消费虚高")
    void revertDebitReducesEarned() {
        PointBucket bucket = newBucket(100);

        bucket.revertDebit(30);

        assertThat(bucket.getEarnedAmount()).isEqualTo(70);
        assertThat(bucket.getConsumedAmount()).isZero();
        assertThat(bucket.getAvailableAmount()).isEqualTo(70);
    }

    @Test
    @DisplayName("冲正扣减把消耗退回可用")
    void revertCreditReturnsToAvailable() {
        PointBucket bucket = newBucket(100);
        bucket.debit(40);

        bucket.revertCredit(25);

        assertThat(bucket.getConsumedAmount()).isEqualTo(15);
        assertThat(bucket.getAvailableAmount()).isEqualTo(85);
        assertThat(bucket.getEarnedAmount()).isEqualTo(100);
    }

    @Test
    @DisplayName("超额搬运立刻抛断言异常，而不是让负数落库")
    void rejectsOverdraw() {
        PointBucket bucket = newBucket(50);

        assertThatThrownBy(() -> bucket.debit(60)).isInstanceOf(LedgerAssertionException.class);
        assertThatThrownBy(() -> bucket.release(10)).isInstanceOf(LedgerAssertionException.class);
        assertThatThrownBy(() -> bucket.settle(10)).isInstanceOf(LedgerAssertionException.class);
        assertThatThrownBy(() -> bucket.revertCredit(10)).isInstanceOf(LedgerAssertionException.class);
    }

    @Test
    @DisplayName("到期判定以到期时刻为界，到点即失效")
    void expiryBoundaryIsInclusive() {
        PointBucket bucket = newBucket(10);

        assertThat(bucket.isExpiredAt(EXPIRE_AT.minusMillis(1))).isFalse();
        assertThat(bucket.isExpiredAt(EXPIRE_AT)).isTrue();
        assertThat(bucket.isUsableAt(EXPIRE_AT)).isFalse();
    }

    @Test
    @DisplayName("余额为零的桶不参与分摊，即使还没到期")
    void emptyBucketIsNotUsable() {
        PointBucket bucket = newBucket(10);
        bucket.debit(10);

        assertThat(bucket.isUsableAt(NOW)).isFalse();
    }

    @Test
    @DisplayName("金额非正的搬运一律拒绝，避免用零金额刷出空明细")
    void rejectsNonPositiveAmounts() {
        PointBucket bucket = newBucket(100);

        assertThatThrownBy(() -> bucket.credit(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bucket.debit(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bucket.hold(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bucket.expireFrozen(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bucket.revertDebit(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("到期结算可重入：已无可用额度时返回 0，状态不回退")
    void expireAvailableIsIdempotent() {
        PointBucket bucket = newBucket(100);
        bucket.expireAvailable();

        assertThat(bucket.expireAvailable()).isZero();
        assertThat(bucket.getExpiredAmount()).isEqualTo(100);
        assertThat(bucket.getStatus()).isEqualTo(BucketStatus.CLOSED);
    }

    /**
     * 冻结额作废发生在桶还没到期时（比如冲正路径），桶不该被顺手关掉——
     * 它可能马上又要接收冲正退回的额度。
     */
    @Test
    @DisplayName("桶仍处于 ACTIVE 时作废冻结额不会关闭它")
    void expiringFrozenOnActiveBucketKeepsItOpen() {
        PointBucket bucket = newBucket(100);
        bucket.hold(100);

        bucket.expireFrozen(100);

        assertThat(bucket.getStatus()).isEqualTo(BucketStatus.ACTIVE);
        assertThat(bucket.getExpiredAmount()).isEqualTo(100);
    }

    @Test
    @DisplayName("已到期的桶仍有可用额度时不关闭，等下一次结算处理")
    void expiredBucketWithAvailableStaysOpen() {
        PointBucket bucket = newBucket(100);
        bucket.hold(30);
        bucket.expireAvailable();
        bucket.release(20);

        bucket.expireFrozen(10);

        assertThat(bucket.getAvailableAmount()).isEqualTo(20);
        assertThat(bucket.getStatus()).isEqualTo(BucketStatus.EXPIRED);
    }

    @Test
    @DisplayName("金额被外部改成不配平的状态时，断言立刻暴露而不是等到对账")
    void assertInvariantDetectsUnbalancedAmounts() {
        PointBucket bucket = newBucket(100);
        bucket.setAvailableAmount(80);

        assertThatThrownBy(bucket::assertInvariant)
                .isInstanceOf(LedgerAssertionException.class)
                .hasMessageContaining("桶不配平");
    }

    @Test
    @DisplayName("金额出现负值时断言暴露，数据库的 CHECK 约束是第二道防线")
    void assertInvariantDetectsNegativeAmounts() {
        PointBucket bucket = newBucket(100);
        bucket.setAvailableAmount(-20);
        bucket.setConsumedAmount(120);

        assertThatThrownBy(bucket::assertInvariant)
                .isInstanceOf(LedgerAssertionException.class)
                .hasMessageContaining("负值");
    }
}
