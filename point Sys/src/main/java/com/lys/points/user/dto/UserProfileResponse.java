package com.lys.points.user.dto;

public record UserProfileResponse(
        Long userId,
        String username,
        String nickname,
        String role,
        long balance,
        long totalEarned,
        long totalSpent
) {
}
