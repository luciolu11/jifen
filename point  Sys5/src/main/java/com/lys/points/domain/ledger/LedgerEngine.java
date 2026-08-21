package com.lys.points.domain.ledger;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.bucket.Allocation;
import com.lys.points.domain.bucket.BucketAllocator;
import com.lys.points.domain.bucket.ExpirePolicy;
import com.lys.points.domain.bucket.ExpiredBucketPolicy;
import com.lys.points.domain.bucket.PointBucket;
import com.lys.points.domain.repository.AccountRepository;
import com.lys.points.domain.repository.BucketRepository;
import com.lys.points.domain.repository.TransactionRepository;
import com.lys.points.domain.transaction.EntryType;
import com.lys.points.domain.transaction.PointTransaction;
import com.lys.points.domain.transaction.TransactionEntry;
import com.lys.points.domain.transaction.TransactionType;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 记账引擎：系统中唯一允许修改账户余额与桶金额的组件。
 * <p>
 * 把所有余额变更收敛到一个类，是为了让「先锁账户 → 再动桶 → 再记流水 → 校验不变式」
 * 这条顺序只有一处实现。v1 的余额修改散落在多个 Service 里，每加一个业务场景就要重新
 * review 一遍锁与顺序，是过账错误的主要来源。
 * <p>
 * 本类刻意不带任何 Spring 注解，由配置类装配。这样记账逻辑可以用纯 JUnit 覆盖，
 * 不需要启动容器，也让 ArchUnit 能强制「领域层不依赖框架」这条约束。
 * <p>
 * <b>调用约定</b>：所有方法都必须在已开启的数据库事务中调用，且账户必须已通过
 * {@link #lockAccount} 加锁。引擎自身不管理事务边界——事务边界属于应用层的决定。
 */
public class LedgerEngine {

    private final AccountRepository accountRepository;
    private final BucketRepository bucketRepository;
    private final TransactionRepository transactionRepository;
    private final Clock clock;
    private final ZoneId businessZone;
    private final Supplier<String> txnNoSupplier;
    private final long settleThrottleMillis;

    public LedgerEngine(AccountRepository accountRepository,
                        BucketRepository bucketRepository,
                        TransactionRepository transactionRepository,
                        Clock clock,
                        ZoneId businessZone,
                        Supplier<String> txnNoSupplier,
                        long settleThrottleMillis) {
        this.accountRepository = accountRepository;
        this.bucketRepository = bucketRepository;
        this.transactionRepository = transactionRepository;
        this.clock = clock;
        this.businessZone = businessZone;
        this.txnNoSupplier = txnNoSupplier;
        this.settleThrottleMillis = settleThrottleMillis;
    }

    public Instant now() {
        return clock.instant();
    }

    public PointAccount lockAccount(String appId, String userId, String pointType, boolean autoCreate) {
        return accountRepository.lock(appId, userId, pointType, autoCreate);
    }

    // ================================================================ 发放

    /**
     * 发放积分：入到「当日 + 该到期时刻」的桶，桶已存在则累加。
     *
     * @param type EARN / ADJUST_IN，决定统计口径
     */
    public LedgerResult credit(PointAccount account, long amount, ExpirePolicy expirePolicy,
                               TransactionType type, LedgerContext context) {
        account.requireCreditable();
        requirePositive(amount);
        settleExpired(account);

        Instant now = now();

        Instant expireAt = expirePolicy.resolveExpireAt(now, businessZone);
        LocalDate bucketDate = ExpirePolicy.resolveBucketDate(now, businessZone);
        PointBucket bucket = bucketRepository.credit(account.getId(), bucketDate, expireAt, amount, now);
        bucket.assertInvariant();

        account.credit(amount);
        applyStatistics(account, type, amount);
        accountRepository.save(account, now);

        List<TransactionEntry> entries = List.of(TransactionEntry.of(
                account.getId(), bucket.getId(), EntryType.CREDIT, amount, bucket.getExpireAt(), now));
        PointTransaction txn = writeTransaction(account, type, amount, entries, context, now);
        return LedgerResult.from(txn, toAllocations(entries));
    }

    // ================================================================ 扣减

    /**
     * 直接扣减：按 FEFO 从可用桶中取。
     *
     * @param type CONSUME / ADJUST_OUT
     */
    public LedgerResult debit(PointAccount account, long amount, TransactionType type,
                              LedgerContext context) {
        account.requireDebitable();
        requirePositive(amount);
        settleExpired(account);

        Instant now = now();
        List<PointBucket> buckets = bucketRepository.lockUsable(account.getId(), now);
        List<Allocation> allocations = BucketAllocator.allocateFromAvailable(buckets, amount);

        Map<Long, PointBucket> index = indexById(buckets);
        for (Allocation allocation : allocations) {
            index.get(allocation.bucketId()).debit(allocation.amount());
        }
        bucketRepository.saveAll(touched(index, allocations), now);

        account.debit(amount, false);
        applyStatistics(account, type, amount);
        accountRepository.save(account, now);

        List<TransactionEntry> entries = toEntries(account, allocations, index, EntryType.DEBIT, now);
        PointTransaction txn = writeTransaction(account, type, amount, entries, context, now);
        return LedgerResult.from(txn, allocations);
    }

    // ================================================================ 冻结

    /** 冻结：按 FEFO 把可用额度转为冻结额度，账户总额不变。 */
    public LedgerResult hold(PointAccount account, long amount, LedgerContext context) {
        account.requireDebitable();
        requirePositive(amount);
        settleExpired(account);

        Instant now = now();
        List<PointBucket> buckets = bucketRepository.lockUsable(account.getId(), now);
        List<Allocation> allocations = BucketAllocator.allocateFromAvailable(buckets, amount);

        Map<Long, PointBucket> index = indexById(buckets);
        for (Allocation allocation : allocations) {
            index.get(allocation.bucketId()).hold(allocation.amount());
        }
        bucketRepository.saveAll(touched(index, allocations), now);

        account.hold(amount);
        accountRepository.save(account, now);

        List<TransactionEntry> entries = toEntries(account, allocations, index, EntryType.HOLD, now);
        PointTransaction txn = writeTransaction(account, TransactionType.FREEZE, amount, entries, context, now);
        return LedgerResult.from(txn, allocations);
    }

    /**
     * 结束冻结单：把冻结额度分配到「确认扣减 / 退回可用 / 到期作废」三个去向。
     * <p>
     * 结算严格沿用冻结时的桶明细顺序，不重新做 FEFO。冻结那一刻已经确定了额度来自哪些桶，
     * 确认扣减只是把这个占用兑现；重新排序会让冻结明细与结算明细对不上，冲正时无从回退。
     * <p>
     * 冻结期间原桶可能已经过期。这部分额度没有理由退回给用户（它本来就该在过期时消失，
     * 只是因为被冻结单占用才延后至今），因此计入 expired 而不是 released。
     *
     * @param confirmAmount 确认扣减的金额，0 表示全额释放
     */
    public UnfreezeOutcome finishFreeze(PointAccount account, Long freezeTxnId, long freezeAmount,
                                        long confirmAmount, LedgerContext context) {
        if (confirmAmount < 0 || confirmAmount > freezeAmount) {
            throw new BizException(ErrorCode.CONFIRM_AMOUNT_EXCEED, Map.of(
                    "confirmAmount", confirmAmount, "freezeAmount", freezeAmount));
        }
        settleExpired(account);

        Instant now = now();

        Map<Long, Long> heldByBucket = aggregateHeld(transactionRepository.findEntries(freezeTxnId));
        long heldTotal = heldByBucket.values().stream().mapToLong(Long::longValue).sum();
        LedgerAssertionException.check(heldTotal == freezeAmount,
                "冻结明细与冻结额不一致：freezeTxnId=%s, entries=%d, order=%d",
                freezeTxnId, heldTotal, freezeAmount);

        List<Allocation> capacities = heldByBucket.entrySet().stream()
                .map(e -> new Allocation(e.getKey(), e.getValue()))
                .toList();
        List<PointBucket> buckets = bucketRepository.lockByIds(new ArrayList<>(heldByBucket.keySet()));
        Map<Long, PointBucket> index = indexById(buckets);

        List<Allocation> settleAllocations = confirmAmount > 0
                ? BucketAllocator.allocateInOrder(capacities, confirmAmount)
                : List.of();

        // 冻结额减去已确认的部分，剩下的按原桶是否过期分流
        Map<Long, Long> leftover = new LinkedHashMap<>(heldByBucket);
        for (Allocation allocation : settleAllocations) {
            leftover.merge(allocation.bucketId(), -allocation.amount(), Long::sum);
        }

        List<Allocation> releaseAllocations = new ArrayList<>();
        List<Allocation> expireAllocations = new ArrayList<>();
        for (Map.Entry<Long, Long> entry : leftover.entrySet()) {
            if (entry.getValue() <= 0) {
                continue;
            }
            PointBucket bucket = index.get(entry.getKey());
            if (bucket.isExpiredAt(now)) {
                expireAllocations.add(new Allocation(entry.getKey(), entry.getValue()));
            } else {
                releaseAllocations.add(new Allocation(entry.getKey(), entry.getValue()));
            }
        }

        for (Allocation allocation : settleAllocations) {
            index.get(allocation.bucketId()).settle(allocation.amount());
        }
        for (Allocation allocation : releaseAllocations) {
            index.get(allocation.bucketId()).release(allocation.amount());
        }
        for (Allocation allocation : expireAllocations) {
            index.get(allocation.bucketId()).expireFrozen(allocation.amount());
        }
        bucketRepository.saveAll(buckets, now);

        long releasedTotal = sum(releaseAllocations);
        long expiredTotal = sum(expireAllocations);
        LedgerAssertionException.check(confirmAmount + releasedTotal + expiredTotal == freezeAmount,
                "冻结结算未配平：freeze=%d, settled=%d, released=%d, expired=%d",
                freezeAmount, confirmAmount, releasedTotal, expiredTotal);

        List<LedgerResult> results = new ArrayList<>();
        if (confirmAmount > 0) {
            account.settleFrozen(confirmAmount);
            account.addConsumed(confirmAmount);
            accountRepository.save(account, now);
            List<TransactionEntry> entries = toEntries(account, settleAllocations, index, EntryType.SETTLE, now);
            results.add(LedgerResult.from(
                    writeTransaction(account, TransactionType.SETTLE, confirmAmount, entries, context, now),
                    settleAllocations));
        }
        if (releasedTotal > 0) {
            account.release(releasedTotal);
            accountRepository.save(account, now);
            List<TransactionEntry> entries = toEntries(account, releaseAllocations, index, EntryType.RELEASE, now);
            results.add(LedgerResult.from(
                    writeTransaction(account, TransactionType.UNFREEZE, releasedTotal, entries, context, now),
                    releaseAllocations));
        }
        if (expiredTotal > 0) {
            account.settleFrozen(expiredTotal);
            account.addExpired(expiredTotal);
            accountRepository.save(account, now);
            List<TransactionEntry> entries = toEntries(account, expireAllocations, index, EntryType.EXPIRE, now);
            results.add(LedgerResult.from(
                    writeTransaction(account, TransactionType.EXPIRE, expiredTotal, entries, context, now),
                    expireAllocations));
        }
        return new UnfreezeOutcome(confirmAmount, releasedTotal, expiredTotal, results);
    }

    // ================================================================ 过期

    /**
     * 结算该账户所有已到期的桶。既被定时任务调用，也在每次扣减/冻结前作为懒结算调用。
     * <p>
     * 定时任务与懒结算的组合是有意的：只靠定时任务，用户在任务跑之前看到的余额是虚高的；
     * 只靠懒结算，长期不活跃的账户永远不会被清理，过期积分会一直挂在余额上。
     *
     * @return 本次作废的总额，0 表示无到期额度
     */
    public long settleExpired(PointAccount account) {
        return settleExpired(account, false);
    }

    /**
     * @param force 定时任务传 true 跳过节流。节流是为了避免高频扣减时反复扫描到期桶，
     *              但定时任务本身就是兜底手段，被节流挡掉会让不活跃账户永远得不到清理
     */
    public long settleExpired(PointAccount account, boolean force) {
        Instant now = now();
        if (!force && isSettleThrottled(account, now)) {
            return 0;
        }
        List<PointBucket> dueBuckets = bucketRepository.lockDue(account.getId(), now);
        if (dueBuckets.isEmpty()) {
            accountRepository.touchSettleAt(account.getId(), now);
            account.setLastSettleAt(now);
            return 0;
        }

        List<Allocation> allocations = new ArrayList<>();
        for (PointBucket bucket : dueBuckets) {
            long expired = bucket.expireAvailable();
            if (expired > 0) {
                allocations.add(new Allocation(bucket.getId(), expired));
            }
        }
        // 只剩冻结额的桶没有可作废金额，但状态已变为 EXPIRED，仍需落库
        bucketRepository.saveAll(dueBuckets, now);

        long total = sum(allocations);
        if (total == 0) {
            accountRepository.touchSettleAt(account.getId(), now);
            account.setLastSettleAt(now);
            return 0;
        }

        account.debit(total, false);
        account.addExpired(total);
        account.setLastSettleAt(now);
        accountRepository.save(account, now);

        Map<Long, PointBucket> index = indexById(dueBuckets);
        List<TransactionEntry> entries = toEntries(account, allocations, index, EntryType.EXPIRE, now);
        writeTransaction(account, TransactionType.EXPIRE, total,
                entries, LedgerContext.ofSystem("EXPIRE", "积分到期作废"), now);
        return total;
    }

    private boolean isSettleThrottled(PointAccount account, Instant now) {
        Instant last = account.getLastSettleAt();
        return last != null && now.toEpochMilli() - last.toEpochMilli() < settleThrottleMillis;
    }

    // ================================================================ 冲正

    /**
     * 冲正扣减：把已消耗的积分退回原桶（REVERSAL_IN）。
     * <p>
     * 退回原桶而不是新建桶，是为了不改变积分的有效期。用户消费时用掉的是即将过期的积分，
     * 退款后如果变成一年有效，等于系统悄悄给了他额外权益。
     */
    public LedgerResult revertDebit(PointAccount account, PointTransaction original, long amount,
                                    ExpiredBucketPolicy policy, ExpirePolicy fallbackPolicy,
                                    LedgerContext context) {
        settleExpired(account);

        Instant now = now();
        List<Allocation> shares = planReversal(original, amount);

        List<PointBucket> buckets = bucketRepository.lockByIds(bucketIds(shares));
        Map<Long, PointBucket> index = indexById(buckets);

        List<Allocation> revertToOriginal = new ArrayList<>();
        long toNewBucket = 0;
        List<Long> expiredBucketIds = new ArrayList<>();
        for (Allocation share : shares) {
            PointBucket bucket = index.get(share.bucketId());
            if (bucket.isExpiredAt(now)) {
                expiredBucketIds.add(share.bucketId());
                if (policy == ExpiredBucketPolicy.REJECT) {
                    continue;
                }
                toNewBucket += share.amount();
            } else {
                revertToOriginal.add(share);
            }
        }
        if (policy == ExpiredBucketPolicy.REJECT && !expiredBucketIds.isEmpty()) {
            throw new BizException(ErrorCode.REVERSAL_BUCKET_EXPIRED, Map.of(
                    "expiredBucketIds", expiredBucketIds,
                    "reversibleAmount", sum(revertToOriginal)));
        }

        for (Allocation allocation : revertToOriginal) {
            index.get(allocation.bucketId()).revertCredit(allocation.amount());
        }
        bucketRepository.saveAll(touched(index, revertToOriginal), now);

        List<TransactionEntry> entries = new ArrayList<>(
                toEntries(account, revertToOriginal, index, EntryType.REVERT_CREDIT, now));
        List<Allocation> allocations = new ArrayList<>(revertToOriginal);
        if (toNewBucket > 0) {
            Instant expireAt = fallbackPolicy.resolveExpireAt(now, businessZone);
            LocalDate bucketDate = ExpirePolicy.resolveBucketDate(now, businessZone);
            PointBucket fresh = bucketRepository.credit(account.getId(), bucketDate, expireAt, toNewBucket, now);
            entries.add(TransactionEntry.of(account.getId(), fresh.getId(), EntryType.CREDIT,
                    toNewBucket, fresh.getExpireAt(), now));
            allocations.add(new Allocation(fresh.getId(), toNewBucket));
        }

        account.credit(amount);
        applyStatistics(account, TransactionType.REVERSAL_IN, amount);
        accountRepository.save(account, now);

        commitReversal(original, amount);
        PointTransaction txn = writeTransaction(account, TransactionType.REVERSAL_IN, amount, entries,
                context.withRefTxn(original.getId()), now);
        return LedgerResult.from(txn, allocations);
    }

    /**
     * 冲正发放：把发放的积分从原桶扣回（REVERSAL_OUT）。
     * <p>
     * 扣的是桶的 earned 而非记一笔 consumed：撤销发放意味着这笔积分本来就不该存在，
     * 记成消费会让累计消费统计虚高，用户账单上也会多出一笔莫名其妙的消费记录。
     */
    public LedgerResult revertCredit(PointAccount account, PointTransaction original, long amount,
                                     ExpiredBucketPolicy policy, LedgerContext context) {
        settleExpired(account);

        Instant now = now();
        List<Allocation> shares = planReversal(original, amount);

        List<PointBucket> buckets = bucketRepository.lockByIds(bucketIds(shares));
        Map<Long, PointBucket> index = indexById(buckets);

        List<Allocation> fromOriginal = new ArrayList<>();
        long shortage = 0;
        List<Long> blockedBucketIds = new ArrayList<>();
        for (Allocation share : shares) {
            PointBucket bucket = index.get(share.bucketId());
            long usable = bucket.isExpiredAt(now) ? 0 : Math.min(bucket.getAvailableAmount(), share.amount());
            if (usable > 0) {
                fromOriginal.add(new Allocation(share.bucketId(), usable));
            }
            if (usable < share.amount()) {
                blockedBucketIds.add(share.bucketId());
                shortage += share.amount() - usable;
            }
        }
        if (shortage > 0 && policy == ExpiredBucketPolicy.REJECT) {
            throw new BizException(ErrorCode.REVERSAL_INSUFFICIENT, Map.of(
                    "blockedBucketIds", blockedBucketIds,
                    "reversibleAmount", sum(fromOriginal),
                    "shortage", shortage));
        }

        // 兜底方案必须在动桶之前算完：allocateFallback 可能整笔拒绝，
        // 若此时原桶已经被扣过，回滚就只能依赖事务，而领域层不应假设自己一定跑在事务里
        List<Allocation> fallbackAllocations = List.of();
        Map<Long, PointBucket> fallbackIndex = Map.of();
        if (shortage > 0) {
            // FORCE / NEW_BUCKET：原桶扣不动的部分退而求其次，按 FEFO 扣其他可用桶
            List<PointBucket> fallback = bucketRepository.lockUsable(account.getId(), now).stream()
                    .filter(b -> !index.containsKey(b.getId()))
                    .toList();
            fallbackAllocations = allocateFallback(fallback, shortage, blockedBucketIds);
            fallbackIndex = indexById(fallback);
        }

        for (Allocation allocation : fromOriginal) {
            index.get(allocation.bucketId()).revertDebit(allocation.amount());
        }
        for (Allocation allocation : fallbackAllocations) {
            fallbackIndex.get(allocation.bucketId()).debit(allocation.amount());
        }
        List<PointBucket> dirty = new ArrayList<>(touched(index, fromOriginal));
        dirty.addAll(touched(fallbackIndex, fallbackAllocations));
        bucketRepository.saveAll(dirty, now);

        List<TransactionEntry> entries = new ArrayList<>(
                toEntries(account, fromOriginal, index, EntryType.REVERT_DEBIT, now));
        entries.addAll(toEntries(account, fallbackAllocations, fallbackIndex, EntryType.DEBIT, now));
        List<Allocation> allocations = new ArrayList<>(fromOriginal);
        allocations.addAll(fallbackAllocations);

        account.debit(amount, false);
        applyStatistics(account, TransactionType.REVERSAL_OUT, amount);
        accountRepository.save(account, now);

        commitReversal(original, amount);
        PointTransaction txn = writeTransaction(account, TransactionType.REVERSAL_OUT, amount, entries,
                context.withRefTxn(original.getId()), now);
        return LedgerResult.from(txn, allocations);
    }

    /**
     * FORCE 策略的兜底扣减。
     * <p>
     * 文档最初设想「仍不足则允许余额为负」，实现时改为整笔拒绝：桶金额有非负的数据库约束，
     * 账户余额却为负，会让每天的 L1 对账都报出差异——一次业务例外变成了永久的对账噪音，
     * 而对账噪音会让真正的问题被淹没。宁可让这种极端情况显式失败、转人工处理。
     */
    private List<Allocation> allocateFallback(List<PointBucket> candidates, long shortage,
                                              List<Long> blockedBucketIds) {
        try {
            return BucketAllocator.allocateFromAvailable(candidates, shortage);
        } catch (BizException e) {
            if (e.getErrorCode() != ErrorCode.INSUFFICIENT_BALANCE) {
                throw e;
            }
            long available = candidates.stream().mapToLong(PointBucket::getAvailableAmount).sum();
            throw new BizException(ErrorCode.REVERSAL_INSUFFICIENT, Map.of(
                    "blockedBucketIds", blockedBucketIds,
                    "shortage", shortage - available,
                    "fallbackAvailable", available));
        }
    }

    /** 校验可冲正性并计算各桶份额。 */
    private List<Allocation> planReversal(PointTransaction original, long amount) {
        original.requireReversible();
        requirePositive(amount);
        if (amount > original.reversibleAmount()) {
            throw new BizException(ErrorCode.REVERSAL_AMOUNT_EXCEED, Map.of(
                    "requestedAmount", amount,
                    "originalAmount", original.getAmount(),
                    "totalReversedAmount", original.getReversedAmount(),
                    "reversibleAmount", original.reversibleAmount()));
        }
        List<Allocation> originalEntries = transactionRepository.findEntries(original.getId()).stream()
                .map(TransactionEntry::toAllocation)
                .toList();
        if (originalEntries.isEmpty()) {
            throw new BizException(ErrorCode.ORIGINAL_TXN_NOT_FOUND, "原流水缺少桶明细，无法冲正");
        }
        Map<Long, Long> alreadyReverted = transactionRepository.sumRevertedByBucket(original.getId());
        return BucketAllocator.allocateProportional(originalEntries, alreadyReverted, amount);
    }

    /** 累计冲正额的上限校验放在 SQL 条件里，即使账户锁失效也不会超额冲正。 */
    private void commitReversal(PointTransaction original, long amount) {
        boolean applied = transactionRepository.addReversedAmount(
                original.getId(), original.getCreatedAt(), amount);
        if (!applied) {
            throw new BizException(ErrorCode.REVERSAL_AMOUNT_EXCEED, Map.of(
                    "requestedAmount", amount,
                    "originalAmount", original.getAmount(),
                    "totalReversedAmount", original.getReversedAmount()));
        }
        original.reverse(amount);
    }

    // ================================================================ 内部工具

    private PointTransaction writeTransaction(PointAccount account, TransactionType type, long amount,
                                              List<TransactionEntry> entries, LedgerContext context,
                                              Instant now) {
        BucketAllocator.assertBalanced(toAllocations(entries), amount);
        account.assertInvariant();

        long txnId = transactionRepository.nextId();
        PointTransaction txn = new PointTransaction();
        txn.setId(txnId);
        txn.setTxnNo(txnNoSupplier.get());
        txn.setAccountId(account.getId());
        txn.setAppId(account.getAppId());
        txn.setUserId(account.getUserId());
        txn.setPointType(account.getPointType());
        txn.setTxnType(type);
        txn.setDirection(type.direction());
        txn.setAmount(amount);
        txn.setBalanceAfter(account.getTotalBalance());
        txn.setAvailableAfter(account.getAvailableBalance());
        txn.setFrozenAfter(account.getFrozenBalance());
        txn.setRefTxnId(context.refTxnId());
        txn.setFreezeOrderId(context.freezeOrderId());
        txn.setBizType(context.bizType());
        txn.setBizNo(context.bizNo());
        txn.setIdempotencyKey(context.idempotencyKey());
        txn.setOperatorType(context.operatorType());
        txn.setOperatorId(context.operatorId());
        txn.setRemark(context.remark());
        txn.setCreatedAt(now);
        transactionRepository.save(txn);

        for (TransactionEntry entry : entries) {
            entry.setTxnId(txnId);
            entry.setTxnNo(txn.getTxnNo());
        }
        if (!entries.isEmpty()) {
            transactionRepository.saveEntries(entries);
        }
        return txn;
    }

    private static void applyStatistics(PointAccount account, TransactionType type, long amount) {
        switch (type) {
            case EARN, ADJUST_IN -> account.addEarned(amount);
            case CONSUME, ADJUST_OUT, SETTLE -> account.addConsumed(amount);
            case EXPIRE -> account.addExpired(amount);
            case REVERSAL_IN -> {
                account.addReversed(amount);
                account.subtractConsumed(amount);
            }
            case REVERSAL_OUT -> {
                account.addReversed(amount);
                account.subtractEarned(amount);
            }
            case FREEZE, UNFREEZE -> {
                // 不改变总额，也不计入任何累计统计
            }
        }
    }

    /** 冻结明细按桶合并，保持 FEFO 顺序，供结算时按序消耗。 */
    private static Map<Long, Long> aggregateHeld(List<TransactionEntry> entries) {
        Map<Long, Long> held = new LinkedHashMap<>();
        for (TransactionEntry entry : entries) {
            if (entry.getEntryType() == EntryType.HOLD) {
                held.merge(entry.getBucketId(), entry.getAmount(), Long::sum);
            }
        }
        return held;
    }

    private static List<TransactionEntry> toEntries(PointAccount account, List<Allocation> allocations,
                                                    Map<Long, PointBucket> index, EntryType entryType,
                                                    Instant now) {
        List<TransactionEntry> entries = new ArrayList<>(allocations.size());
        for (Allocation allocation : allocations) {
            PointBucket bucket = index.get(allocation.bucketId());
            entries.add(TransactionEntry.of(account.getId(), allocation.bucketId(), entryType,
                    allocation.amount(), bucket.getExpireAt(), now));
        }
        return entries;
    }

    private static List<Allocation> toAllocations(List<TransactionEntry> entries) {
        return entries.stream().map(TransactionEntry::toAllocation).toList();
    }

    private static Map<Long, PointBucket> indexById(List<PointBucket> buckets) {
        Map<Long, PointBucket> index = new HashMap<>();
        for (PointBucket bucket : buckets) {
            index.put(bucket.getId(), bucket);
        }
        return index;
    }

    /** 只把真正被改动的桶交给批量更新，避免无谓的版本号自增。 */
    private static List<PointBucket> touched(Map<Long, PointBucket> index, List<Allocation> allocations) {
        return allocations.stream().map(a -> index.get(a.bucketId())).distinct().toList();
    }

    private static List<Long> bucketIds(List<Allocation> allocations) {
        return allocations.stream().map(Allocation::bucketId).distinct().toList();
    }

    private static long sum(List<Allocation> allocations) {
        return allocations.stream().mapToLong(Allocation::amount).sum();
    }

    private static void requirePositive(long amount) {
        if (amount <= 0) {
            throw new BizException(ErrorCode.AMOUNT_INVALID);
        }
    }
}
