package com.lys.points.domain.account;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.Map;

/**
 * 积分账户聚合根，同时也是并发控制的边界：
 * 所有对该用户积分的修改都必须先取得账户行的排他锁。
 * <p>
 * 三态余额恒满足 {@code total = available + frozen}。
 */
@Getter
@Setter
public class PointAccount {

    private Long id;
    private String appId;
    private String userId;
    private String pointType;

    private long totalBalance;
    private long availableBalance;
    private long frozenBalance;

    private long totalEarned;
    private long totalConsumed;
    private long totalExpired;
    private long totalReversed;

    private AccountStatus status = AccountStatus.NORMAL;
    private Instant lastSettleAt;
    private long version;
    private Instant createdAt;
    private Instant updatedAt;

    public PointAccount() {
    }

    // ---------------------------------------------------------------- 余额搬运

    /** 增加总额与可用额（发放、人工增加、冲正退回）。 */
    public void credit(long amount) {
        requirePositive(amount);
        totalBalance += amount;
        availableBalance += amount;
        assertInvariant();
    }

    /**
     * 减少总额与可用额（扣减、过期、人工扣减、冲正扣回）。
     *
     * @param allowNegative FORCE 冲正策略下允许可用余额为负
     */
    public void debit(long amount, boolean allowNegative) {
        requirePositive(amount);
        if (!allowNegative && availableBalance < amount) {
            throw new BizException(ErrorCode.INSUFFICIENT_BALANCE, Map.of(
                    "required", amount,
                    "availableBalance", availableBalance,
                    "shortage", amount - availableBalance));
        }
        totalBalance -= amount;
        availableBalance -= amount;
        assertInvariant();
    }

    /** 可用转冻结，总额不变。 */
    public void hold(long amount) {
        requirePositive(amount);
        if (availableBalance < amount) {
            throw new BizException(ErrorCode.INSUFFICIENT_BALANCE, Map.of(
                    "required", amount,
                    "availableBalance", availableBalance,
                    "shortage", amount - availableBalance));
        }
        availableBalance -= amount;
        frozenBalance += amount;
        assertInvariant();
    }

    /** 冻结转可用，总额不变。 */
    public void release(long amount) {
        requirePositive(amount);
        requireEnoughFrozen(amount);
        frozenBalance -= amount;
        availableBalance += amount;
        assertInvariant();
    }

    /** 冻结转消耗：总额与冻结额同时减少（确认扣减，或冻结额度到期作废）。 */
    public void settleFrozen(long amount) {
        requirePositive(amount);
        requireEnoughFrozen(amount);
        frozenBalance -= amount;
        totalBalance -= amount;
        assertInvariant();
    }

    // ---------------------------------------------------------------- 统计累计

    public void addEarned(long amount) {
        totalEarned += amount;
    }

    public void addConsumed(long amount) {
        totalConsumed += amount;
    }

    public void addExpired(long amount) {
        totalExpired += amount;
    }

    public void addReversed(long amount) {
        totalReversed += amount;
    }

    /** 冲正发放时抹掉「曾经获得」，而不是记成消费——否则累计消费统计会虚高。 */
    public void subtractEarned(long amount) {
        totalEarned -= amount;
    }

    public void subtractConsumed(long amount) {
        totalConsumed -= amount;
    }

    // ---------------------------------------------------------------- 状态校验

    public void requireCreditable() {
        if (!status.allowsCredit()) {
            throw new BizException(ErrorCode.ACCOUNT_CLOSED);
        }
    }

    public void requireDebitable() {
        if (status == AccountStatus.CLOSED) {
            throw new BizException(ErrorCode.ACCOUNT_CLOSED);
        }
        if (status == AccountStatus.FROZEN) {
            throw new BizException(ErrorCode.ACCOUNT_FROZEN);
        }
    }

    private void requireEnoughFrozen(long amount) {
        if (frozenBalance < amount) {
            throw new LedgerAssertionException(
                    "冻结余额不足以释放：frozen=%d, require=%d, accountId=%s"
                            .formatted(frozenBalance, amount, id));
        }
    }

    private static void requirePositive(long amount) {
        if (amount <= 0) {
            throw new BizException(ErrorCode.AMOUNT_INVALID);
        }
    }

    /** L1 不变式的账户内半边：total = available + frozen。 */
    public void assertInvariant() {
        LedgerAssertionException.check(totalBalance == availableBalance + frozenBalance,
                "账户三态余额不配平：accountId=%s, total=%d, available=%d, frozen=%d",
                id, totalBalance, availableBalance, frozenBalance);
        LedgerAssertionException.check(frozenBalance >= 0,
                "冻结余额为负：accountId=%s, frozen=%d", id, frozenBalance);
    }
}
