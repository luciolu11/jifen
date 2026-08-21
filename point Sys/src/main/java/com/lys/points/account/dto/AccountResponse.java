package com.lys.points.account.dto;

import com.lys.points.account.PointAccount;

public record AccountResponse(
        Long userId,
        long balance,
        long totalEarned,
        long totalSpent
) {
    public static AccountResponse of(PointAccount a) {
        return new AccountResponse(a.getUserId(), a.getBalance(), a.getTotalEarned(), a.getTotalSpent());
    }
}
