package com.lys.points.account;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface PointBucketRepository extends JpaRepository<PointBucket, Long> {

    Optional<PointBucket> findByUserIdAndBucketDate(Long userId, LocalDate bucketDate);

    /** 用户当前有效（未过期、仍有剩余）的桶，按最早过期优先排序，供 FIFO 扣减。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from PointBucket b where b.userId = :userId and b.expired = false "
            + "and b.remainingAmount > 0 order by b.expireAt asc, b.bucketDate asc")
    List<PointBucket> findActiveForUpdate(@Param("userId") Long userId);

    /** 用户已到期但尚未处理的桶（剩余>0 且已过期时刻）。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from PointBucket b where b.userId = :userId and b.expired = false "
            + "and b.remainingAmount > 0 and b.expireAt <= :now order by b.expireAt asc")
    List<PointBucket> findDueForUpdate(@Param("userId") Long userId, @Param("now") Instant now);

    /** 展示用：用户所有未过期且有剩余的桶。 */
    @Query("select b from PointBucket b where b.userId = :userId and b.expired = false "
            + "and b.remainingAmount > 0 order by b.expireAt asc")
    List<PointBucket> findActive(@Param("userId") Long userId);

    /** 存在到期待处理桶的用户 ID（定时任务用）。 */
    @Query("select distinct b.userId from PointBucket b where b.expired = false "
            + "and b.remainingAmount > 0 and b.expireAt <= :now")
    List<Long> findUserIdsWithDueBuckets(@Param("now") Instant now);
}
