package com.lys.points.admin.dto;

import java.time.Instant;

public record AdminUserResponse(
        Long userId,
        String username,
        String nickname,
        String role,
        boolean enabled,
        long balance,
        long totalEarned,
        long totalSpent,
        Instant createdAt
) {
}
