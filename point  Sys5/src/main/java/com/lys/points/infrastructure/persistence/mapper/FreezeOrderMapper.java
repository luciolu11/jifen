package com.lys.points.infrastructure.persistence.mapper;

import com.lys.points.domain.freeze.FreezeOrder;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

public interface FreezeOrderMapper {

    /**
     * 预取冻结单 ID。冻结流水要记 freeze_order_id、冻结单要记 freeze_txn_id，
     * 两者互相引用；先取号打破这个循环，比事后回填一条本应不可变的流水要干净。
     */
    long nextId();

    int insert(@Param("f") FreezeOrder order);

    FreezeOrder selectByNo(@Param("appId") String appId, @Param("freezeNo") String freezeNo);

    FreezeOrder lockByNo(@Param("freezeNo") String freezeNo);

    FreezeOrder selectByBizNo(@Param("appId") String appId,
                              @Param("bizType") String bizType,
                              @Param("bizNo") String bizNo);

    int updateFinished(@Param("f") FreezeOrder order, @Param("now") Instant now);

    /**
     * 超时冻结单扫描。SKIP LOCKED 让多个任务实例并行处理不同的冻结单而互不阻塞，
     * 不需要额外的分片或选主逻辑。
     */
    List<FreezeOrder> lockTimeoutBatch(@Param("now") Instant now, @Param("size") int size);

    List<FreezeOrder> selectByAccount(@Param("accountId") Long accountId, @Param("size") int size);

    /** 对账：处于 FROZEN 状态的冻结单，其未结清金额应与桶的冻结额合计一致。 */
    Long sumOutstandingByAccount(@Param("accountId") Long accountId);

    long countPendingTimeout(@Param("now") Instant now);
}
