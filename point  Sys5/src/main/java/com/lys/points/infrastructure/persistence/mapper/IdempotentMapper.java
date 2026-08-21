package com.lys.points.infrastructure.persistence.mapper;

import com.lys.points.infrastructure.persistence.po.IdempotentRecord;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;

public interface IdempotentMapper {

    /**
     * 抢占幂等键。一条语句完成三件事：新键直接插入并抢占；
     * PROCESSING 超时的僵死记录被接管（原事务已随进程崩溃回滚，重新执行是安全的）；
     * 已完成的记录不受影响，返回 0 行，由调用方走「读取首次结果」分支。
     */
    int tryAcquire(@Param("appId") String appId,
                   @Param("bizScene") String bizScene,
                   @Param("key") String key,
                   @Param("hash") String hash,
                   @Param("now") Instant now,
                   @Param("expireAt") Instant expireAt,
                   @Param("staleBefore") Instant staleBefore);

    IdempotentRecord select(@Param("appId") String appId,
                            @Param("bizScene") String bizScene,
                            @Param("key") String key);

    int markSuccess(@Param("appId") String appId,
                    @Param("bizScene") String bizScene,
                    @Param("key") String key,
                    @Param("txnNo") String txnNo,
                    @Param("responseBody") String responseBody,
                    @Param("now") Instant now);

    int markFailed(@Param("appId") String appId,
                   @Param("bizScene") String bizScene,
                   @Param("key") String key,
                   @Param("errorCode") String errorCode,
                   @Param("errorMessage") String errorMessage,
                   @Param("now") Instant now);

    /** 系统性失败时删除记录，让重试能真正重新执行，而不是被固化成失败。 */
    int delete(@Param("appId") String appId,
               @Param("bizScene") String bizScene,
               @Param("key") String key);

    int deleteExpired(@Param("now") Instant now, @Param("size") int size);
}
