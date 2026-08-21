package com.lys.points.activity;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserActivityLogRepository extends JpaRepository<UserActivityLog, Long> {

    boolean existsByUserIdAndActivityIdAndDayBucket(Long userId, Long activityId, String dayBucket);
}
