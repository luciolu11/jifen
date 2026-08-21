package com.lys.points.domain.repository;

import com.lys.points.domain.transaction.PointTransaction;
import com.lys.points.domain.transaction.TransactionEntry;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface TransactionRepository {

    long nextId();

    void save(PointTransaction txn);

    void saveEntries(List<TransactionEntry> entries);

    Optional<PointTransaction> findByNo(String appId, String txnNo);

    Optional<PointTransaction> findById(Long id);

    List<TransactionEntry> findEntries(Long txnId);

    /**
     * 累加已冲正金额。返回 false 表示会超过原流水金额，调用方应拒绝本次冲正。
     * 上限校验放在 SQL 的 WHERE 里，即使账户锁失效也不会出现超额冲正。
     */
    boolean addReversedAmount(Long txnId, Instant createdAt, long delta);

    /** 该原流水此前已冲正的金额，按桶汇总。 */
    Map<Long, Long> sumRevertedByBucket(Long originalTxnId);
}
