package com.lys.points.activity;

/**
 * 领取周期，决定同一用户可重复参与的频率。
 */
public enum RewardCycle {
    ONCE,       // 每个用户仅可领取一次
    DAILY,      // 每天可领取一次（按 UTC 自然日）
    UNLIMITED   // 不限次数
}
