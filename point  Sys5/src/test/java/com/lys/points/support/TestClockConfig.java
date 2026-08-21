package com.lys.points.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

/**
 * 把全局 Clock 换成可推进的实现。
 * <p>
 * 声明为 {@code Clock} 类型的 {@code @Primary} Bean，这样 LedgerEngine、各应用服务、
 * 定时任务拿到的都是同一个时钟，测试推进时间时整个系统的「现在」是一致的。
 */
@TestConfiguration
public class TestClockConfig {

    @Bean
    @Primary
    public Clock clock() {
        return new MutableClock(Instant.parse("2026-08-21T02:00:00Z"), ZoneId.of("UTC"));
    }

    @Bean
    public MutableClock mutableClock(Clock clock) {
        return (MutableClock) clock;
    }
}
