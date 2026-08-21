package com.lys.points.job;

import com.lys.points.config.PointsProperties;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import com.lys.points.infrastructure.persistence.mapper.IdempotentMapper;
import com.lys.points.infrastructure.persistence.mapper.MaintenanceMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

@Component
public class MaintenanceJob {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceJob.class);
    private static final int PARTITION_LOOKAHEAD_MONTHS = 3;

    private final IdempotentMapper idempotentMapper;
    private final MaintenanceMapper maintenanceMapper;
    private final PointsProperties properties;
    private final LedgerMetrics metrics;
    private final Clock clock;

    public MaintenanceJob(IdempotentMapper idempotentMapper, MaintenanceMapper maintenanceMapper,
                          PointsProperties properties, LedgerMetrics metrics, Clock clock) {
        this.idempotentMapper = idempotentMapper;
        this.maintenanceMapper = maintenanceMapper;
        this.properties = properties;
        this.metrics = metrics;
        this.clock = clock;
    }

    /**
     * 清理过期的幂等记录。
     * <p>
     * 分批删除而不是一条 DELETE 删完：单条大事务会长时间持有大量行锁并撑大 WAL，
     * 在业务低峰期也可能拖慢正常写入。
     */
    @Scheduled(cron = "${points.idempotent.clean-cron}")
    public void cleanIdempotentRecords() {
        long deleted = 0;
        try {
            int batch;
            do {
                batch = idempotentMapper.deleteExpired(clock.instant(), 1000);
                deleted += batch;
            } while (batch > 0);
            metrics.job("idempotent-clean", "success");
            if (deleted > 0) {
                log.info("清理过期幂等记录：count={}", deleted);
            }
        } catch (RuntimeException e) {
            metrics.job("idempotent-clean", "failed");
            log.error("清理幂等记录失败：deleted={}", deleted, e);
        }
    }

    /**
     * 提前创建流水分区。
     * <p>
     * 提前 3 个月而不是当月才建：分区缺失会让所有写入直接失败，是最不该发生的可用性事故，
     * 而多建几个空分区几乎没有成本。
     */
    @Scheduled(cron = "0 30 3 * * *")
    public void ensurePartitions() {
        try {
            LocalDate month = LocalDate.now(clock.withZone(ZoneOffset.UTC)).withDayOfMonth(1);
            for (int i = 0; i <= PARTITION_LOOKAHEAD_MONTHS; i++) {
                LocalDate target = month.plusMonths(i);
                maintenanceMapper.ensureMonthPartition("pt_transaction", target);
                maintenanceMapper.ensureMonthPartition("pt_transaction_entry", target);
            }
            metrics.job("partition-maintain", "success");
        } catch (RuntimeException e) {
            metrics.job("partition-maintain", "failed");
            log.error("分区维护失败", e);
        }
    }
}
