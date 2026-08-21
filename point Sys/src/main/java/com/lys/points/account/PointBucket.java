package com.lys.points.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;

/**
 * 每日余额桶：用户当天（按 UTC 自然日）获取的积分归集到同一个桶。
 * 桶自获取日起具有固定有效期，消费按「最早过期优先（FIFO）」扣减，到期未用完则自动过期。
 * 不变式：账户 balance == 该用户所有「未过期且 remaining>0」桶的 remaining 之和。
 */
@Entity
@Table(name = "point_buckets",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_bucket_user_date",
                columnNames = {"userId", "bucketDate"}),
        indexes = {
                @Index(name = "idx_bucket_user", columnList = "userId"),
                @Index(name = "idx_bucket_expire", columnList = "expireAt")
        })
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PointBucket {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    /** 归集日期（UTC 自然日）。 */
    @Column(nullable = false)
    private LocalDate bucketDate;

    /** 累计入桶积分（历史获取总额）。 */
    @Column(nullable = false)
    private long earnedAmount;

    /** 当前剩余可用积分。 */
    @Column(nullable = false)
    private long remainingAmount;

    /** 过期时刻（含之后视为过期）。 */
    @Column(nullable = false)
    private Instant expireAt;

    /** 是否已过期关闭。 */
    @Column(nullable = false)
    private boolean expired;

    @Version
    private long version;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @jakarta.persistence.PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @jakarta.persistence.PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
