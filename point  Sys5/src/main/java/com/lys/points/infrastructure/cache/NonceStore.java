package com.lys.points.infrastructure.cache;

import com.lys.points.config.PointsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 防重放的 nonce 记录。
 * <p>
 * Redis 不可用时放行而不是拒绝：签名与时间戳窗口已经挡住了绝大部分攻击，
 * nonce 只是在窗口内再加一层。为了这一层的可用性把整个写接口停掉，代价与收益不匹配。
 */
@Component
public class NonceStore {

    private static final Logger log = LoggerFactory.getLogger(NonceStore.class);
    private static final String KEY_PREFIX = "points:nonce:";

    private final StringRedisTemplate redisTemplate;
    private final Duration ttl;

    public NonceStore(StringRedisTemplate redisTemplate, PointsProperties properties) {
        this.redisTemplate = redisTemplate;
        this.ttl = Duration.ofSeconds(properties.getSecurity().getNonceTtlSeconds());
    }

    /** @return true 表示首次使用；Redis 故障时同样返回 true（降级放行） */
    public boolean tryUse(String appId, String nonce) {
        try {
            Boolean fresh = redisTemplate.opsForValue()
                    .setIfAbsent(KEY_PREFIX + appId + ":" + nonce, "1", ttl);
            return !Boolean.FALSE.equals(fresh);
        } catch (RuntimeException e) {
            log.warn("nonce 校验降级放行，Redis 不可用：{}", e.toString());
            return true;
        }
    }
}
