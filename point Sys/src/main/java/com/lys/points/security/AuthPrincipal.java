package com.lys.points.security;

/**
 * 存放在 SecurityContext 中的当前登录用户信息。
 */
public record AuthPrincipal(Long userId, String username, String role) {
}
