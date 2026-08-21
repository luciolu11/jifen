package com.lys.points.application.dto;

import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.bucket.PointBucket;
import com.lys.points.domain.freeze.FreezeOrder;
import com.lys.points.domain.ledger.LedgerResult;
import com.lys.points.domain.transaction.PointTransaction;
import com.lys.points.domain.transaction.TransactionEntry;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class Responses {

    private Responses() {
    }

    /** 写接口的统一返回：带上变更后的三态余额，调用方不必再查一次。 */
    public record Txn(
            String txnNo,
            long amount,
            long totalBalance,
            long availableBalance,
            long frozenBalance,
            Instant occurredAt
    ) {
        public static Txn from(LedgerResult result) {
            return new Txn(result.txnNo(), result.amount(), result.totalBalance(),
                    result.availableBalance(), result.frozenBalance(), result.occurredAt());
        }
    }

    public record Balance(
            String userId,
            String pointType,
            long totalBalance,
            long availableBalance,
            long frozenBalance,
            long totalEarned,
            long totalConsumed,
            long totalExpired,
            String status
    ) {
        public static Balance from(PointAccount account) {
            return new Balance(account.getUserId(), account.getPointType(),
                    account.getTotalBalance(), account.getAvailableBalance(),
                    account.getFrozenBalance(), account.getTotalEarned(),
                    account.getTotalConsumed(), account.getTotalExpired(),
                    account.getStatus().name());
        }
    }

    public record Bucket(
            long bucketId,
            LocalDate bucketDate,
            Instant expireAt,
            long earnedAmount,
            long availableAmount,
            long frozenAmount,
            long consumedAmount,
            long expiredAmount,
            String status
    ) {
        public static Bucket from(PointBucket bucket) {
            return new Bucket(bucket.getId(), bucket.getBucketDate(), bucket.getExpireAt(),
                    bucket.getEarnedAmount(), bucket.getAvailableAmount(), bucket.getFrozenAmount(),
                    bucket.getConsumedAmount(), bucket.getExpiredAmount(), bucket.getStatus().name());
        }
    }

    public record ExpiringPoints(long totalExpiring, List<Bucket> buckets) {
    }

    public record Freeze(
            String freezeNo,
            long amount,
            String status,
            Instant timeoutAt,
            long availableBalance,
            long frozenBalance
    ) {
    }

    public record FreezeDetail(
            String freezeNo,
            String bizType,
            String bizNo,
            long amount,
            long confirmedAmount,
            long releasedAmount,
            long expiredAmount,
            String status,
            Instant timeoutAt,
            Instant finishedAt,
            Instant createdAt
    ) {
        public static FreezeDetail from(FreezeOrder order) {
            return new FreezeDetail(order.getFreezeNo(), order.getBizType(), order.getBizNo(),
                    order.getAmount(), order.getConfirmedAmount(), order.getReleasedAmount(),
                    order.getExpiredAmount(), order.getStatus().name(), order.getTimeoutAt(),
                    order.getFinishedAt(), order.getCreatedAt());
        }
    }

    /** 冻结单结束的返回，三个去向的金额都要暴露，否则调用方无法解释「为什么退回的比冻结的少」。 */
    public record FreezeSettled(
            String freezeNo,
            String status,
            long confirmedAmount,
            long releasedAmount,
            long expiredAmount,
            long availableBalance,
            long frozenBalance,
            List<String> txnNos
    ) {
    }

    public record TxnDetail(
            String txnNo,
            String txnType,
            String direction,
            long amount,
            long reversedAmount,
            long balanceAfter,
            long availableAfter,
            long frozenAfter,
            String bizType,
            String bizNo,
            String remark,
            Instant createdAt
    ) {
        public static TxnDetail from(PointTransaction txn) {
            return new TxnDetail(txn.getTxnNo(), txn.getTxnType().name(), txn.getDirection().name(),
                    txn.getAmount(), txn.getReversedAmount(), txn.getBalanceAfter(),
                    txn.getAvailableAfter(), txn.getFrozenAfter(), txn.getBizType(), txn.getBizNo(),
                    txn.getRemark(), txn.getCreatedAt());
        }
    }

    public record Entry(
            long bucketId,
            String entryType,
            long amount,
            Instant bucketExpireAt
    ) {
        public static Entry from(TransactionEntry entry) {
            return new Entry(entry.getBucketId(), entry.getEntryType().name(),
                    entry.getAmount(), entry.getBucketExpireAt());
        }
    }

    /** 游标分页：流水表持续写入，offset 分页在深翻时既慢又可能重复或遗漏。 */
    public record Page<T>(List<T> items, String nextCursor, boolean hasMore) {
    }

    public record ReconTask(
            long id,
            LocalDate reconDate,
            String reconType,
            String status,
            long totalAccounts,
            long checkedAccounts,
            long diffCount,
            Instant startedAt,
            Instant finishedAt
    ) {
    }
}
