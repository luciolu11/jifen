package com.lys.points.common.util;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 对外单号生成器：{前缀}{yyyyMMdd}{16 位序列}。
 * <p>
 * 序列由「毫秒时间戳低位 + 进程内自增」拼成，单实例内严格递增；多实例下重复概率极低，
 * 且最终由数据库唯一索引兜底。刻意不暴露自增主键，避免接入方推算业务量。
 */
@Component
public class NoGenerator {

    private static final String TXN_PREFIX = "PT";
    private static final String FREEZE_PREFIX = "FZ";

    private final Clock clock;
    private final AtomicLong sequence = new AtomicLong(0);
    private final long nodeId;

    public NoGenerator(Clock clock) {
        this.clock = clock;
        this.nodeId = Math.floorMod(java.util.UUID.randomUUID().getMostSignificantBits(), 1000L);
    }

    public String nextTxnNo() {
        return next(TXN_PREFIX);
    }

    public String nextFreezeNo() {
        return next(FREEZE_PREFIX);
    }

    private String next(String prefix) {
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        long seq = sequence.incrementAndGet() % 1_000_000L;
        long millisOfDay = clock.millis() % 86_400_000L;
        return "%s%04d%02d%02d%08d%03d%05d".formatted(
                prefix, today.getYear(), today.getMonthValue(), today.getDayOfMonth(),
                millisOfDay, nodeId, seq);
    }
}
