package com.lys.points.application;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.config.PointsProperties;
import com.lys.points.domain.bucket.ExpiredBucketPolicy;
import com.lys.points.infrastructure.persistence.mapper.AppMapper;
import com.lys.points.infrastructure.persistence.po.AppInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 接入方信息与接入方级配置。
 * <p>
 * 用进程内缓存而不是 Redis：接入方数量在百级，数据极少变更，
 * 而验签在每个请求的关键路径上，多一次网络往返不划算。缓存有 TTL，
 * 后台改配置后最迟一个 TTL 生效，这个延迟对配置类数据是可以接受的。
 */
@Service
public class AppRegistry {

    private static final Logger log = LoggerFactory.getLogger(AppRegistry.class);
    private static final Duration CACHE_TTL = Duration.ofSeconds(60);

    private final AppMapper appMapper;
    private final PointsProperties properties;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public AppRegistry(AppMapper appMapper, PointsProperties properties) {
        this.appMapper = appMapper;
        this.properties = properties;
    }

    public AppInfo require(String appId) {
        AppInfo app = load(appId).app();
        if (app == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        if (!app.isEnabled()) {
            throw new BizException(ErrorCode.APP_DISABLED);
        }
        return app;
    }

    /** 默认有效期天数，接入方可覆盖。 */
    public int defaultExpireDays(String appId) {
        return intConfig(appId, "bucket.default-expire-days",
                properties.getBucket().getDefaultExpireDays());
    }

    public ExpiredBucketPolicy expiredBucketPolicy(String appId) {
        String value = load(appId).configs().get("reversal.expired-bucket-policy");
        if (value == null) {
            return properties.getReversal().getExpiredBucketPolicy();
        }
        try {
            return ExpiredBucketPolicy.valueOf(value);
        } catch (IllegalArgumentException e) {
            log.warn("接入方 {} 的冲正策略配置非法，回退到全局默认：{}", appId, value);
            return properties.getReversal().getExpiredBucketPolicy();
        }
    }

    public int defaultFreezeTimeoutMinutes(String appId) {
        return intConfig(appId, "freeze.default-timeout-minutes",
                properties.getFreeze().getDefaultTimeoutMinutes());
    }

    public void evict(String appId) {
        cache.remove(appId);
    }

    private int intConfig(String appId, String key, int fallback) {
        String value = load(appId).configs().get(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            log.warn("接入方 {} 的配置 {} 非法，回退到全局默认：{}", appId, key, value);
            return fallback;
        }
    }

    private CacheEntry load(String appId) {
        CacheEntry cached = cache.get(appId);
        if (cached != null && cached.loadedAt().plus(CACHE_TTL).isAfter(Instant.now())) {
            return cached;
        }
        AppInfo app = appMapper.selectByAppId(appId);
        Map<String, String> configs = new HashMap<>();
        if (app != null) {
            List<Map<String, Object>> rows = appMapper.selectConfigs(appId);
            for (Map<String, Object> row : rows) {
                Object key = row.get("config_key");
                Object value = row.get("config_value");
                if (key != null && value != null) {
                    configs.put(key.toString(), value.toString());
                }
            }
        }
        CacheEntry entry = new CacheEntry(app, configs, Instant.now());
        cache.put(appId, entry);
        return entry;
    }

    private record CacheEntry(AppInfo app, Map<String, String> configs, Instant loadedAt) {
    }
}
