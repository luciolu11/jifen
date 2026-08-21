package com.lys.points.activity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * 用户领取活动奖励的记录，用于校验领取周期限制。
 * dayBucket 用于 DAILY 周期的唯一约束（UNLIMITED 用领取序号占位）。
 */
@Entity
@Table(name = "user_activity_logs",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_user_activity_bucket",
                columnNames = {"userId", "activityId", "dayBucket"}),
        indexes = {
                @Index(name = "idx_ual_user", columnList = "userId"),
                @Index(name = "idx_ual_activity", columnList = "activityId")
        })
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserActivityLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long activityId;

    /**
     * 领取桶标识：
     * ONCE -> "ONCE"
     * DAILY -> "2026-08-20"（UTC 日期）
     * UNLIMITED -> 时间戳纳秒，保证唯一
     */
    @Column(nullable = false, length = 40)
    private String dayBucket;

    @Column(nullable = false)
    private long rewardPoints;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @jakarta.persistence.PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }
}
