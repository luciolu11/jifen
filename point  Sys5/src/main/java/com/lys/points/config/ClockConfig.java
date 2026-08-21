package com.lys.points.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 全局注入 Clock，业务代码一律不直接调用 {@code Instant.now()}。
 * 过期、冻结超时、有效期这些逻辑的测试必须能操纵时间，
 * 否则只能靠 sleep 或把有效期设成秒级，两种做法都会让测试变慢且不稳定。
 */
@Configuration
public class ClockConfig {

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock clock() {
        return Clock.systemUTC();
    }
}
