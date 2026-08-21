package com.lys.points.account;

/**
 * 积分流水类型。
 */
public enum TransactionType {
    EARN_ACTIVITY,   // 活动获取（签到/任务/活动奖励）
    TRANSFER_IN,     // 转账收入
    TRANSFER_OUT,    // 转账支出
    SHOP_REDEEM,     // 商城兑换消耗
    ADMIN_ADJUST,    // 管理员调整（可正可负）
    EXPIRE           // 每日桶到期自动过期
}
