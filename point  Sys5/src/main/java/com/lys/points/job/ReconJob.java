package com.lys.points.job;

import com.lys.points.application.ReconService;
import com.lys.points.config.PointsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;

@Component
public class ReconJob {

    private static final Logger log = LoggerFactory.getLogger(ReconJob.class);

    private final ReconService reconService;
    private final PointsProperties properties;
    private final Clock clock;

    public ReconJob(ReconService reconService, PointsProperties properties, Clock clock) {
        this.reconService = reconService;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(cron = "${points.recon.cron}")
    public void run() {
        if (!properties.getRecon().isEnabled()) {
            return;
        }
        // 对前一天做日终对账：当天的数据还在持续变动，对出来的差异没有意义
        LocalDate target = LocalDate.now(clock.withZone(properties.businessZoneId())).minusDays(1);
        log.info("启动日终对账：date={}", target);
        reconService.run(target, "DAILY");
    }
}
