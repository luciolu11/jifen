package com.lys.points.account;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定时结算到期的每日余额桶：作废过期积分并从余额中扣除。
 * 默认每小时执行一次；也会在应用启动后延迟一分钟先跑一次。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BucketExpiryJob {

    private final AccountService accountService;

    @Scheduled(initialDelay = 60_000, fixedDelay = 3_600_000)
    public void expireDueBuckets() {
        try {
            int affected = accountService.expireAllDue();
            if (affected > 0) {
                log.info("积分桶到期结算完成，处理用户数: {}", affected);
            }
        } catch (Exception ex) {
            log.error("积分桶到期结算失败", ex);
        }
    }
}
