package com.lys.points.interfaces.security;

import com.lys.points.config.PointsProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Date;
import java.util.Optional;

@Component
public class JwtService {

    private final SecretKey key;
    private final Duration ttl;
    private final Clock clock;

    public JwtService(PointsProperties properties, Clock clock) {
        String secret = properties.getSecurity().getJwtSecret();
        // 宁可起不来也不给默认密钥：带默认密钥上线的系统，等于后台完全没有鉴权，
        // 而这种问题在部署清单里最容易被漏掉
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "未配置 points.security.jwt-secret，请通过环境变量 POINTS_JWT_SECRET 注入");
        }
        if (secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("points.security.jwt-secret 长度不足 32 字节，无法满足 HS256 要求");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.ttl = Duration.ofMinutes(properties.getSecurity().getJwtTtlMinutes());
        this.clock = clock;
    }

    public String issue(String username, String role) {
        Date now = Date.from(clock.instant());
        return Jwts.builder()
                .subject(username)
                .claim("role", role)
                .issuedAt(now)
                .expiration(Date.from(clock.instant().plus(ttl)))
                .signWith(key)
                .compact();
    }

    public Optional<Claims> verify(String token) {
        try {
            return Optional.of(Jwts.parser().verifyWith(key).build()
                    .parseSignedClaims(token).getPayload());
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public long ttlSeconds() {
        return ttl.toSeconds();
    }
}
