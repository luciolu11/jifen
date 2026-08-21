package com.lys.points.domain.freeze;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.Map;

/**
 * 冻结单：一次冻结的业务凭证，与业务单号一一对应。
 * <p>
 * 终态时满足 {@code amount = confirmedAmount + releasedAmount + expiredAmount}。
 * expiredAmount 记录的是释放时发现原桶已过期、因而没能退回可用余额的部分。
 */
@Getter
@Setter
public class FreezeOrder {

    private Long id;
    private String freezeNo;
    private Long accountId;
    private String appId;
    private String userId;

    private long amount;
    private long confirmedAmount;
    private long releasedAmount;
    private long expiredAmount;

    private FreezeStatus status = FreezeStatus.FROZEN;
    private String bizType;
    private String bizNo;
    private Long freezeTxnId;
    private Instant timeoutAt;
    private Instant finishedAt;
    private String remark;
    private long version;
    private Instant createdAt;
    private Instant updatedAt;

    public FreezeOrder() {
    }

    public void requireOperable() {
        if (status.isFinished()) {
            throw new BizException(ErrorCode.FREEZE_ORDER_FINISHED, Map.of(
                    "freezeNo", freezeNo == null ? "" : freezeNo,
                    "status", status.name()));
        }
    }

    public void validateConfirmAmount(long confirmAmount) {
        if (confirmAmount < 0) {
            throw new BizException(ErrorCode.AMOUNT_INVALID);
        }
        if (confirmAmount > amount) {
            throw new BizException(ErrorCode.CONFIRM_AMOUNT_EXCEED, Map.of(
                    "confirmAmount", confirmAmount,
                    "freezeAmount", amount));
        }
    }

    /**
     * 确认扣减。冻结额中未被确认的部分会被自动处理：未过期的退回可用，已过期的作废。
     *
     * @param confirmed 实际结算金额
     * @param released  自动释放回可用的金额
     * @param expired   因原桶已过期而作废的金额
     */
    public void confirm(long confirmed, long released, long expired, Instant now) {
        requireOperable();
        this.confirmedAmount = confirmed;
        this.releasedAmount = released;
        this.expiredAmount = expired;
        this.status = FreezeStatus.CONFIRMED;
        this.finishedAt = now;
        assertSettled();
    }

    public void release(long released, long expired, Instant now, boolean byTimeout) {
        requireOperable();
        this.releasedAmount = released;
        this.expiredAmount = expired;
        this.status = byTimeout ? FreezeStatus.TIMEOUT_RELEASED : FreezeStatus.RELEASED;
        this.finishedAt = now;
        assertSettled();
    }

    public boolean isTimeoutAt(Instant now) {
        return timeoutAt != null && !timeoutAt.isAfter(now);
    }

    /** 终态时冻结额必须被完全分配到「确认 / 释放 / 过期」三个去向。 */
    public void assertSettled() {
        long sum = confirmedAmount + releasedAmount + expiredAmount;
        LedgerAssertionException.check(sum == amount,
                "冻结单未配平：freezeNo=%s, amount=%d, confirmed=%d, released=%d, expired=%d",
                freezeNo, amount, confirmedAmount, releasedAmount, expiredAmount);
    }
}
