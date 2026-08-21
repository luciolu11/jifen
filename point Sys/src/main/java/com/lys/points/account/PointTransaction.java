package com.lys.points.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * 积分流水（账本）。每一次余额变动都会产生一条不可变记录。
 */
@Entity
@Table(name = "point_transactions", indexes = {
        @Index(name = "idx_tx_user", columnList = "userId"),
        @Index(name = "idx_tx_created", columnList = "createdAt"),
        @Index(name = "uk_tx_idempotency", columnList = "idempotencyKey", unique = true)
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PointTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TransactionType type;

    /** 正数表示收入，负数表示支出。 */
    @Column(nullable = false)
    private long amount;

    /** 变动后的余额快照。 */
    @Column(nullable = false)
    private long balanceAfter;

    @Column(length = 255)
    private String description;

    /** 关联业务对象类型，如 ACTIVITY / PRODUCT / TRANSFER。 */
    @Column(length = 30)
    private String refType;

    @Column
    private Long refId;

    /** 对手方用户（转账场景）。 */
    @Column
    private Long counterpartyUserId;

    /**
     * 幂等键：同一业务请求重复提交时保证只生效一次。
     * 为空表示不做幂等约束；数据库唯一约束允许多个 NULL（SQL 标准）。
     */
    @Column(unique = true, length = 80)
    private String idempotencyKey;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @jakarta.persistence.PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }
}
