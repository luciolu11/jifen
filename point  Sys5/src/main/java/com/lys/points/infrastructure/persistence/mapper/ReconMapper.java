package com.lys.points.infrastructure.persistence.mapper;

import com.lys.points.infrastructure.persistence.po.ReconRows;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public interface ReconMapper {

    /** 任务唯一约束防重：多实例并发启动时只有一个能插入成功，不依赖分布式锁。 */
    int insertTask(@Param("t") ReconRows.Task task, @Param("now") Instant now);

    ReconRows.Task selectTask(@Param("reconDate") LocalDate reconDate,
                              @Param("reconType") String reconType);

    int updateTask(@Param("t") ReconRows.Task task);

    List<ReconRows.Task> selectRecentTasks(@Param("size") int size);

    int insertDiff(@Param("d") ReconRows.Diff diff, @Param("now") Instant now);

    List<ReconRows.Diff> selectDiffs(@Param("taskId") Long taskId,
                                     @Param("accountId") Long accountId,
                                     @Param("handleStatus") String handleStatus,
                                     @Param("size") int size);

    ReconRows.Diff selectDiffById(@Param("id") Long id);

    int updateDiffHandled(@Param("id") Long id,
                          @Param("handleStatus") String handleStatus,
                          @Param("handledBy") String handledBy,
                          @Param("remark") String remark,
                          @Param("now") Instant now);

    /**
     * L1 校验：账户余额与桶合计的对照。只返回有差异的账户，正常情况下结果集为空。
     */
    List<ReconRows.AccountBucketSum> checkL1(@Param("accountIds") List<Long> accountIds,
                                             @Param("now") Instant now);

    /** L3 校验：桶内四项之和与 earned 不一致。数据库 CHECK 约束已挡住大部分，这里是兜底。 */
    List<ReconRows.UnbalancedBucket> checkL3(@Param("accountIds") List<Long> accountIds);

    /** 余额为负的账户（非 FORCE 策略下不应出现）。 */
    List<ReconRows.AccountBucketSum> checkNegative(@Param("accountIds") List<Long> accountIds);

    int upsertSnapshot(@Param("snapshotDate") LocalDate snapshotDate,
                       @Param("accountIds") List<Long> accountIds,
                       @Param("now") Instant now);

    Long selectSnapshotTotal(@Param("snapshotDate") LocalDate snapshotDate,
                             @Param("accountId") Long accountId);
}
