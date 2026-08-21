package com.lys.points.infrastructure.persistence.mapper;

import com.lys.points.domain.bucket.PointBucket;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public interface BucketMapper {

    /**
     * 发放入桶：桶存在则累加、不存在则创建，一条语句完成。
     * 外层已锁住账户行，ON CONFLICT 在这里是防止跨账户逻辑错误的兜底。
     */
    PointBucket upsertCredit(@Param("accountId") Long accountId,
                             @Param("bucketDate") LocalDate bucketDate,
                             @Param("expireAt") Instant expireAt,
                             @Param("amount") long amount,
                             @Param("now") Instant now);

    /** FEFO 取可用桶并加锁，命中 idx_bucket_fefo 部分索引。 */
    List<PointBucket> lockUsableBuckets(@Param("accountId") Long accountId,
                                        @Param("now") Instant now);

    /** 取已到期但仍处于 ACTIVE 的桶，用于懒结算与定时过期。 */
    List<PointBucket> lockDueBuckets(@Param("accountId") Long accountId,
                                     @Param("now") Instant now);

    /** 冲正与确认扣减需要按明细定位具体的桶，可能包含已过期的桶。 */
    List<PointBucket> lockByIds(@Param("ids") List<Long> ids);

    List<PointBucket> selectByAccount(@Param("accountId") Long accountId,
                                      @Param("includeExpired") boolean includeExpired);

    /**
     * 批量更新桶。用单条 UPDATE ... FROM (VALUES ...) 替代 N 次单行更新，
     * 同时带版本比对，返回受影响行数供调用方核对。
     */
    int batchUpdate(@Param("list") List<PointBucket> buckets, @Param("now") Instant now);

    /** 定时过期任务：找出有到期桶的账户。 */
    List<Long> selectAccountIdsWithDueBuckets(@Param("now") Instant now,
                                              @Param("lastAccountId") Long lastAccountId,
                                              @Param("size") int size);

    long countActiveByAccount(@Param("accountId") Long accountId);

    /** 即将过期额度查询（供上游做过期提醒）。 */
    List<PointBucket> selectExpiringSoon(@Param("accountId") Long accountId,
                                         @Param("now") Instant now,
                                         @Param("until") Instant until);
}
