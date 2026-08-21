package com.lys.points.infrastructure.persistence;

import com.lys.points.domain.repository.TransactionRepository;
import com.lys.points.domain.transaction.PointTransaction;
import com.lys.points.domain.transaction.TransactionEntry;
import com.lys.points.infrastructure.persistence.mapper.TransactionMapper;
import com.lys.points.infrastructure.persistence.po.BucketAmount;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class TransactionRepositoryImpl implements TransactionRepository {

    private final TransactionMapper transactionMapper;

    public TransactionRepositoryImpl(TransactionMapper transactionMapper) {
        this.transactionMapper = transactionMapper;
    }

    @Override
    public long nextId() {
        return transactionMapper.nextId();
    }

    @Override
    public void save(PointTransaction txn) {
        transactionMapper.insert(txn);
    }

    @Override
    public void saveEntries(List<TransactionEntry> entries) {
        if (!entries.isEmpty()) {
            transactionMapper.batchInsertEntries(entries);
        }
    }

    @Override
    public Optional<PointTransaction> findByNo(String appId, String txnNo) {
        return Optional.ofNullable(transactionMapper.selectByNo(appId, txnNo));
    }

    @Override
    public Optional<PointTransaction> findById(Long id) {
        return Optional.ofNullable(transactionMapper.selectById(id));
    }

    @Override
    public List<TransactionEntry> findEntries(Long txnId) {
        return transactionMapper.selectEntriesByTxnId(txnId);
    }

    @Override
    public boolean addReversedAmount(Long txnId, Instant createdAt, long delta) {
        return transactionMapper.addReversedAmount(txnId, createdAt, delta) == 1;
    }

    @Override
    public Map<Long, Long> sumRevertedByBucket(Long originalTxnId) {
        Map<Long, Long> result = new HashMap<>();
        for (BucketAmount row : transactionMapper.sumRevertedByBucket(originalTxnId)) {
            result.put(row.getBucketId(), row.getAmount());
        }
        return result;
    }
}
