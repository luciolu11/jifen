package com.lys.points.job;

import com.lys.points.application.FreezeAppService;
import com.lys.points.config.PointsProperties;
import com.lys.points.domain.freeze.FreezeOrder;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import com.lys.points.infrastructure.persistence.mapper.FreezeOrderMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;

/**
 * 冻结超时释放。
 * <p>
 * 扫描用 {@code FOR UPDATE SKIP LOCKED}，多个实例可以并行处理不同的冻结单而互不阻塞，
 * 不需要选主或按 ID 取模分片。
 */
@Component
public class FreezeTimeoutJob {

    private static final Logger log = LoggerFactory.getLogger(FreezeTimeoutJob.class);

    private final FreezeOrderMapper freezeOrderMapper;
    private final FreezeAppService freezeAppService;
    private final PointsProperties properties;
    private final LedgerMetrics metrics;
    private final Clock clock;
    private final TransactionTemplate tx;

    public FreezeTimeoutJob(FreezeOrderMapper freezeOrderMapper, FreezeAppService freezeAppService,
                            PointsProperties properties, LedgerMetrics metrics, Clock clock,
                            PlatformTransactionManager transactionManager) {
        this.freezeOrderMapper = freezeOrderMapper;
        this.freezeAppService = freezeAppService;
        this.properties = properties;
        this.metrics = metrics;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Scheduled(cron = "${points.freeze-timeout.cron}")
    public void run() {
        if (!properties.getFreezeTimeout().isEnabled()) {
            return;
        }
        int batchSize = properties.getFreezeTimeout().getBatchSize();
        long released = 0;
        try {
            while (true) {
                // 扫描本身在只读事务里完成，拿到快照后立刻结束，避免长事务持有大批行锁
                List<FreezeOrder> batch = tx.execute(status ->
                        freezeOrderMapper.lockTimeoutBatch(clock.instant(), batchSize));
                if (batch == null || batch.isEmpty()) {
                    break;
                }
                for (FreezeOrder order : batch) {
                    if (releaseOne(order)) {
                        released++;
                    }
                }
                if (batch.size() < batchSize) {
                    break;
                }
            }
            metrics.job("freeze-timeout", "success");
            if (released > 0) {
                log.info("冻结超时释放完成：count={}", released);
            }
        } catch (RuntimeException e) {
            metrics.job("freeze-timeout", "failed");
            log.error("冻结超时释放异常中断：released={}", released, e);
        }
    }

    private boolean releaseOne(FreezeOrder order) {
        try {
            tx.executeWithoutResult(status -> freezeAppService.settle(
                    order.getAppId(), order.getFreezeNo(), 0L, true, "冻结超时自动释放"));
            return true;
        } catch (RuntimeException e) {
            // 业务方可能刚好在同一时刻确认了这笔冻结，此时状态已变，跳过即可
            log.warn("冻结单超时释放失败，跳过：freezeNo={}, reason={}", order.getFreezeNo(), e.toString());
            return false;
        }
    }
}
