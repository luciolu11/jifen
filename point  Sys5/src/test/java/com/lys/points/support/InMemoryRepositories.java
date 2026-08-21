package com.lys.points.support;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.bucket.PointBucket;
import com.lys.points.domain.repository.AccountRepository;
import com.lys.points.domain.repository.BucketRepository;
import com.lys.points.domain.repository.TransactionRepository;
import com.lys.points.domain.transaction.PointTransaction;
import com.lys.points.domain.transaction.TransactionEntry;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 内存版仓储，用于在不启动数据库的前提下测试 {@link com.lys.points.domain.ledger.LedgerEngine}。
 * <p>
 * 这些实现刻意复刻了真实实现的关键语义——FEFO 排序、版本号校验、桶的 upsert 合并——
 * 否则测试通过只能说明「在一个宽松的假环境里没崩」，无法反映真实行为。
 */
public final class InMemoryRepositories {

    private InMemoryRepositories() {
    }

    public static class Accounts implements AccountRepository {

        private final Map<String, PointAccount> byKey = new LinkedHashMap<>();
        private final Map<Long, PointAccount> byId = new LinkedHashMap<>();
        private final AtomicLong sequence = new AtomicLong(0);

        @Override
        public PointAccount lock(String appId, String userId, String pointType, boolean autoCreate) {
            String key = appId + "|" + userId + "|" + pointType;
            PointAccount account = byKey.get(key);
            if (account == null) {
                if (!autoCreate) {
                    throw new BizException(ErrorCode.ACCOUNT_NOT_FOUND);
                }
                account = new PointAccount();
                account.setId(sequence.incrementAndGet());
                account.setAppId(appId);
                account.setUserId(userId);
                account.setPointType(pointType);
                byKey.put(key, account);
                byId.put(account.getId(), account);
            }
            return account;
        }

        @Override
        public PointAccount lockById(Long accountId) {
            PointAccount account = byId.get(accountId);
            if (account == null) {
                throw new BizException(ErrorCode.ACCOUNT_NOT_FOUND);
            }
            return account;
        }

        @Override
        public Optional<PointAccount> find(String appId, String userId, String pointType) {
            return Optional.ofNullable(byKey.get(appId + "|" + userId + "|" + pointType));
        }

        @Override
        public Optional<PointAccount> findById(Long accountId) {
            return Optional.ofNullable(byId.get(accountId));
        }

        @Override
        public void save(PointAccount account, Instant now) {
            account.assertInvariant();
            account.setVersion(account.getVersion() + 1);
            account.setUpdatedAt(now);
        }

        @Override
        public void touchSettleAt(Long accountId, Instant now) {
            byId.get(accountId).setLastSettleAt(now);
        }

        @Override
        public void updateStatus(Long accountId, String status, Instant now) {
            byId.get(accountId).setStatus(
                    com.lys.points.domain.account.AccountStatus.valueOf(status));
        }
    }

    public static class Buckets implements BucketRepository {

        private final Map<Long, PointBucket> byId = new LinkedHashMap<>();
        private final AtomicLong sequence = new AtomicLong(0);

        @Override
        public PointBucket credit(Long accountId, LocalDate bucketDate, Instant expireAt,
                                  long amount, Instant now) {
            PointBucket existing = byId.values().stream()
                    .filter(b -> b.getAccountId().equals(accountId)
                            && b.getBucketDate().equals(bucketDate)
                            && b.getExpireAt().equals(expireAt))
                    .findFirst().orElse(null);
            if (existing != null) {
                existing.credit(amount);
                existing.setStatus(com.lys.points.domain.bucket.BucketStatus.ACTIVE);
                existing.setVersion(existing.getVersion() + 1);
                existing.setUpdatedAt(now);
                return existing;
            }
            PointBucket bucket = PointBucket.newBucket(accountId, bucketDate, expireAt, now);
            bucket.setId(sequence.incrementAndGet());
            bucket.credit(amount);
            byId.put(bucket.getId(), bucket);
            return bucket;
        }

        @Override
        public List<PointBucket> lockUsable(Long accountId, Instant now) {
            return byId.values().stream()
                    .filter(b -> b.getAccountId().equals(accountId) && b.isUsableAt(now))
                    .sorted(PointBucket.FEFO)
                    .toList();
        }

        @Override
        public List<PointBucket> lockDue(Long accountId, Instant now) {
            return byId.values().stream()
                    .filter(b -> b.getAccountId().equals(accountId)
                            && b.getStatus() == com.lys.points.domain.bucket.BucketStatus.ACTIVE
                            && b.isExpiredAt(now))
                    .sorted(PointBucket.FEFO)
                    .toList();
        }

        @Override
        public List<PointBucket> lockByIds(List<Long> bucketIds) {
            return bucketIds.stream().map(byId::get)
                    .filter(java.util.Objects::nonNull)
                    .sorted(PointBucket.FEFO)
                    .toList();
        }

        @Override
        public List<PointBucket> listByAccount(Long accountId, boolean includeExpired) {
            return byId.values().stream()
                    .filter(b -> b.getAccountId().equals(accountId))
                    .filter(b -> includeExpired
                            || b.getStatus() == com.lys.points.domain.bucket.BucketStatus.ACTIVE)
                    .sorted(PointBucket.FEFO)
                    .toList();
        }

        @Override
        public List<PointBucket> listExpiringSoon(Long accountId, Instant now, Instant until) {
            return byId.values().stream()
                    .filter(b -> b.getAccountId().equals(accountId) && b.isUsableAt(now)
                            && !b.getExpireAt().isAfter(until))
                    .sorted(PointBucket.FEFO)
                    .toList();
        }

        @Override
        public void saveAll(List<PointBucket> buckets, Instant now) {
            for (PointBucket bucket : buckets) {
                bucket.assertInvariant();
                if (!byId.containsKey(bucket.getId())) {
                    throw new LedgerAssertionException("试图保存不存在的桶：" + bucket.getId());
                }
                bucket.setVersion(bucket.getVersion() + 1);
                bucket.setUpdatedAt(now);
            }
        }

        @Override
        public long countActive(Long accountId) {
            return lockUsable(accountId, Instant.now()).size();
        }

        public List<PointBucket> all() {
            return new ArrayList<>(byId.values());
        }
    }

    public static class Transactions implements TransactionRepository {

        private final Map<Long, PointTransaction> byId = new LinkedHashMap<>();
        private final Map<Long, List<TransactionEntry>> entriesByTxn = new HashMap<>();
        private final AtomicLong sequence = new AtomicLong(0);

        @Override
        public long nextId() {
            return sequence.incrementAndGet();
        }

        @Override
        public void save(PointTransaction txn) {
            byId.put(txn.getId(), txn);
        }

        @Override
        public void saveEntries(List<TransactionEntry> entries) {
            for (TransactionEntry entry : entries) {
                entriesByTxn.computeIfAbsent(entry.getTxnId(), k -> new ArrayList<>()).add(entry);
            }
        }

        @Override
        public Optional<PointTransaction> findByNo(String appId, String txnNo) {
            return byId.values().stream().filter(t -> t.getTxnNo().equals(txnNo)).findFirst();
        }

        @Override
        public Optional<PointTransaction> findById(Long id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public List<TransactionEntry> findEntries(Long txnId) {
            return entriesByTxn.getOrDefault(txnId, List.of());
        }

        @Override
        public boolean addReversedAmount(Long txnId, Instant createdAt, long delta) {
            PointTransaction txn = byId.get(txnId);
            if (txn == null || txn.getReversedAmount() + delta > txn.getAmount()) {
                return false;
            }
            return true;
        }

        @Override
        public Map<Long, Long> sumRevertedByBucket(Long originalTxnId) {
            Map<Long, Long> result = new HashMap<>();
            byId.values().stream()
                    .filter(t -> originalTxnId.equals(t.getRefTxnId()))
                    .flatMap(t -> findEntries(t.getId()).stream())
                    .forEach(e -> result.merge(e.getBucketId(), e.getAmount(), Long::sum));
            return result;
        }

        public List<PointTransaction> all() {
            return byId.values().stream()
                    .sorted(Comparator.comparing(PointTransaction::getId))
                    .toList();
        }

        public List<PointTransaction> byType(com.lys.points.domain.transaction.TransactionType type) {
            return all().stream().filter(t -> t.getTxnType() == type).toList();
        }
    }
}
