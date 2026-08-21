package com.lys.points.domain.repository;

import com.lys.points.domain.bucket.PointBucket;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public interface BucketRepository {

    /** 发放入桶：同日同到期时刻的桶累加，否则新建。返回累加后的桶。 */
    PointBucket credit(Long accountId, LocalDate bucketDate, Instant expireAt, long amount, Instant now);

    /** FEFO 顺序取可用桶并加锁。 */
    List<PointBucket> lockUsable(Long accountId, Instant now);

    /** 取已到期但仍为 ACTIVE 的桶并加锁，用于过期结算。 */
    List<PointBucket> lockDue(Long accountId, Instant now);

    /** 按 ID 取桶并加锁，可能包含已过期的桶（冲正与确认扣减需要）。 */
    List<PointBucket> lockByIds(List<Long> bucketIds);

    List<PointBucket> listByAccount(Long accountId, boolean includeExpired);

    List<PointBucket> listExpiringSoon(Long accountId, Instant now, Instant until);

    /** 批量保存，带乐观锁校验。 */
    void saveAll(List<PointBucket> buckets, Instant now);

    long countActive(Long accountId);
}
