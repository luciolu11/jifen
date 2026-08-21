package com.lys.points.user.dto;

public record AuthResponse(
        String token,
        long expiresInMs,
        Long userId,
        String username,
        String nickname,
        String role
) {
}
