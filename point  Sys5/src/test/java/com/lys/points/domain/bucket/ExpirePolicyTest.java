package com.lys.points.domain.bucket;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.domain.PointsConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 有效期与自然日归集的计算规则测试。
 * <p>
 * 这里的每条用例都对应 v1 的一个真实问题：UTC 自然日让国内业务的「一天」从早上 8 点开始，
 * 「当前时刻 + N×24 小时」让过期时间精确到分钟因而无法向用户解释。
 */
class ExpirePolicyTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    @DisplayName("DAYS 策略过期在业务时区第 N 天的 23:59:59，用户看到的是一个整天")
    void daysStrategyExpiresAtEndOfBusinessDay() {
        // 北京时间 2026-08-21 10:30
        Instant now = Instant.parse("2026-08-21T02:30:00Z");

        Instant expireAt = ExpirePolicy.ofDays(30).resolveExpireAt(now, SHANGHAI);

        // 北京时间 2026-09-20 23:59:59
        assertThat(expireAt).isEqualTo(Instant.parse("2026-09-20T15:59:59Z"));
    }

    @Test
    @DisplayName("同一天内不同时刻发放，过期时刻完全相同，因而能合并进同一个桶")
    void sameDayEarningsShareExpiry() {
        Instant morning = Instant.parse("2026-08-21T00:30:00Z");
        Instant evening = Instant.parse("2026-08-21T13:30:00Z");
        ExpirePolicy policy = ExpirePolicy.ofDays(30);

        assertThat(policy.resolveExpireAt(morning, SHANGHAI))
                .isEqualTo(policy.resolveExpireAt(evening, SHANGHAI));
    }

    @Test
    @DisplayName("FIXED 策略原样返回指定时刻")
    void fixedStrategyReturnsGivenInstant() {
        Instant now = Instant.parse("2026-08-21T02:30:00Z");
        Instant fixed = Instant.parse("2026-12-31T00:00:00Z");

        assertThat(ExpirePolicy.ofFixed(fixed).resolveExpireAt(now, SHANGHAI)).isEqualTo(fixed);
    }

    @Test
    @DisplayName("FIXED 策略指定了过去的时刻时拒绝，否则会发出一笔生下来就过期的积分")
    void fixedStrategyRejectsPastInstant() {
        Instant now = Instant.parse("2026-08-21T02:30:00Z");
        Instant past = Instant.parse("2026-08-01T00:00:00Z");

        assertThatThrownBy(() -> ExpirePolicy.ofFixed(past).resolveExpireAt(now, SHANGHAI))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_PARAMETER);
    }

    @Test
    @DisplayName("NEVER 策略用哨兵时间而非 NULL，让排序与比较逻辑保持统一")
    void neverStrategyUsesSentinel() {
        Instant now = Instant.parse("2026-08-21T02:30:00Z");

        assertThat(ExpirePolicy.never().resolveExpireAt(now, SHANGHAI))
                .isEqualTo(PointsConstants.NEVER_EXPIRE);
    }

    @Test
    @DisplayName("有效期天数非正时拒绝")
    void nonPositiveDaysAreRejected() {
        assertThatThrownBy(() -> ExpirePolicy.ofDays(0)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> ExpirePolicy.ofDays(-1)).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("FIXED 策略未给出到期时刻时拒绝")
    void fixedStrategyRequiresInstant() {
        assertThatThrownBy(() -> ExpirePolicy.ofFixed(null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_PARAMETER);
    }

    /**
     * v1 用 UTC 自然日归集，导致北京时间 00:30 发放的积分被算进前一天的桶。
     * 对跨天活动来说，这意味着「活动第一天」的积分有一部分挂在活动开始前。
     */
    @Test
    @DisplayName("归集自然日按业务时区算：UTC 前一天 17:00 对应北京时间的第二天")
    void bucketDateFollowsBusinessTimezone() {
        Instant utcEvening = Instant.parse("2026-08-20T17:00:00Z");

        assertThat(ExpirePolicy.resolveBucketDate(utcEvening, SHANGHAI))
                .isEqualTo(LocalDate.of(2026, 8, 21));
        assertThat(ExpirePolicy.resolveBucketDate(utcEvening, ZoneId.of("UTC")))
                .isEqualTo(LocalDate.of(2026, 8, 20));
    }
}
