package com.lys.points.infrastructure.persistence.mapper;

import com.lys.points.domain.transaction.PointTransaction;
import com.lys.points.domain.transaction.TransactionEntry;
import com.lys.points.infrastructure.persistence.po.BucketAmount;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

public interface TransactionMapper {

    /**
     * 分区表上的自增主键取值。刻意用 nextval 而非 JDBC getGeneratedKeys：
     * 后者在声明式分区表上的行为依赖驱动实现，显式取号更可控。
     */
    long nextId();

    int insert(@Param("t") PointTransaction txn);

    int batchInsertEntries(@Param("list") List<TransactionEntry> entries);

    PointTransaction selectByNo(@Param("appId") String appId, @Param("txnNo") String txnNo);

    PointTransaction selectById(@Param("id") Long id);

    List<TransactionEntry> selectEntriesByTxnId(@Param("txnId") Long txnId);

    /**
     * 累加原流水的已冲正金额。条件里带上限校验，一条语句既完成更新又拒绝超额冲正。
     * 返回 0 表示会超过原流水金额。
     */
    int addReversedAmount(@Param("id") Long id,
                          @Param("createdAt") Instant createdAt,
                          @Param("delta") long delta);

    /** 该原流水此前已冲正的金额，按桶汇总，作为本次分摊的单桶上限。 */
    List<BucketAmount> sumRevertedByBucket(@Param("originalTxnId") Long originalTxnId);

    /**
     * 游标分页。流水表持续写入且量大，offset 分页在深翻时会急剧退化，
     * 且期间的新写入会造成重复或遗漏。
     */
    List<PointTransaction> selectPageByCursor(@Param("accountId") Long accountId,
                                              @Param("types") List<String> types,
                                              @Param("startTime") Instant startTime,
                                              @Param("endTime") Instant endTime,
                                              @Param("cursorCreatedAt") Instant cursorCreatedAt,
                                              @Param("cursorId") Long cursorId,
                                              @Param("size") int size);

    List<PointTransaction> selectByBizNo(@Param("appId") String appId,
                                         @Param("bizType") String bizType,
                                         @Param("bizNo") String bizNo);

    /**
     * L2 对账：账户总额应等于流水净额（HOLD/RELEASE 不改变总额，不计入）。
     * 带时间区间是为了支持基于日快照的增量对账——全量扫历史流水的成本会随时间线性增长，
     * 上线一年后日终对账就跑不完了。
     */
    Long sumNetAmountByAccount(@Param("accountId") Long accountId,
                               @Param("from") Instant from,
                               @Param("until") Instant until);

    /** 明细配平校验：找出明细之和与流水金额不一致的流水。 */
    List<Long> findUnbalancedTxnIds(@Param("accountId") Long accountId);
}
