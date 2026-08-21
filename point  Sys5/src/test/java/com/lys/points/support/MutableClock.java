package com.lys.points.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/**
 * 可手动推进的时钟。
 * <p>
 * 过期、冻结超时、有效期这些逻辑如果用真实时间测，只能靠 sleep 或把有效期设成秒级，
 * 前者让测试变慢、后者让测试变得不稳定，而且都无法覆盖「跨年过期」这类场景。
 */
public class MutableClock extends Clock {

    private Instant instant;
    private final ZoneId zone;

    public MutableClock(Instant instant, ZoneId zone) {
        this.instant = instant;
        this.zone = zone;
    }

    public static MutableClock at(String isoInstant) {
        return new MutableClock(Instant.parse(isoInstant), ZoneId.of("UTC"));
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new MutableClock(instant, zone);
    }

    @Override
    public Instant instant() {
        return instant;
    }

    public void advance(Duration duration) {
        this.instant = this.instant.plus(duration);
    }

    public void advanceDays(long days) {
        advance(Duration.ofDays(days));
    }

    public void setInstant(Instant instant) {
        this.instant = instant;
    }

    /** 集成测试里容器与 Spring 上下文跨用例复用，每个用例开头要把时钟拨回起点。 */
    public void reset(Instant instant) {
        this.instant = instant;
    }
}
