package com.lys.points.domain.bucket;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.domain.PointsConstants;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 有效期与自然日归集的计算规则。
 * <p>
 * 时间统一以 UTC 存储，但自然日按业务时区计算。v1 用 UTC 自然日划分桶，
 * 对国内业务意味着北京时间早上 8 点才切换到新的一天，跨天活动容易产生歧义。
 */
public record ExpirePolicy(ExpireStrategy strategy, Integer days, Instant fixedExpireAt) {

    public static ExpirePolicy ofDays(int days) {
        if (days <= 0) {
            throw new BizException(ErrorCode.INVALID_PARAMETER, "有效期天数必须为正整数");
        }
        return new ExpirePolicy(ExpireStrategy.DAYS, days, null);
    }

    public static ExpirePolicy ofFixed(Instant expireAt) {
        if (expireAt == null) {
            throw new BizException(ErrorCode.INVALID_PARAMETER, "指定到期时刻不能为空");
        }
        return new ExpirePolicy(ExpireStrategy.FIXED, null, expireAt);
    }

    public static ExpirePolicy never() {
        return new ExpirePolicy(ExpireStrategy.NEVER, null, null);
    }

    /**
     * 计算到期时刻。
     * <p>
     * DAYS 策略取「业务时区当日 23:59:59 再加 N 天」而非「当前时刻 + N×24 小时」，
     * 这样用户看到的过期日期是一个整天，不会出现「8 月 21 日 10:30 发的积分在 9 月 20 日 10:30 过期」
     * 这种需要精确到分钟才能解释的情况。
     */
    public Instant resolveExpireAt(Instant now, ZoneId businessZone) {
        return switch (strategy) {
            case NEVER -> PointsConstants.NEVER_EXPIRE;
            case FIXED -> {
                if (!fixedExpireAt.isAfter(now)) {
                    throw new BizException(ErrorCode.INVALID_PARAMETER, "指定的到期时刻必须晚于当前时间");
                }
                yield fixedExpireAt;
            }
            case DAYS -> LocalDate.ofInstant(now, businessZone)
                    .plusDays(days)
                    .atTime(23, 59, 59)
                    .atZone(businessZone)
                    .toInstant();
        };
    }

    /** 按业务时区计算桶的归集自然日。 */
    public static LocalDate resolveBucketDate(Instant now, ZoneId businessZone) {
        return LocalDate.ofInstant(now, businessZone);
    }
}
