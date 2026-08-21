package com.lys.points.job;

import com.lys.points.config.PointsProperties;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.ledger.LedgerEngine;
import com.lys.points.domain.repository.AccountRepository;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import com.lys.points.infrastructure.persistence.mapper.BucketMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * 积分过期结算。
 * <p>
 * 与懒结算是互补关系，两者缺一不可：只有懒结算，长期不活跃的账户永远不会被清理，
 * 过期积分会一直挂在余额上；只有定时任务，用户在任务跑之前看到的可用余额是虚高的。
 * <p>
 * 多实例并发运行是安全的：每个账户单独加锁处理，重复执行时到期桶已是 EXPIRED 状态，
 * 第二次扫不到，因而不需要选主或分片。
 */
@Component
public class ExpireJob {

    private static final Logger log = LoggerFactory.getLogger(ExpireJob.class);

    private final BucketMapper bucketMapper;
    private final AccountRepository accountRepository;
    private final LedgerEngine ledgerEngine;
    private final PointsProperties properties;
    private final LedgerMetrics metrics;
    private final Clock clock;
    private final TransactionTemplate tx;

    public ExpireJob(BucketMapper bucketMapper, AccountRepository accountRepository,
                     LedgerEngine ledgerEngine, PointsProperties properties,
                     LedgerMetrics metrics, Clock clock,
                     PlatformTransactionManager transactionManager) {
        this.bucketMapper = bucketMapper;
        this.accountRepository = accountRepository;
        this.ledgerEngine = ledgerEngine;
        this.properties = properties;
        this.metrics = metrics;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Scheduled(cron = "${points.expire.cron}")
    public void run() {
        if (!properties.getExpire().isEnabled()) {
            return;
        }
        Instant now = clock.instant();
        int batchSize = properties.getExpire().getBatchSize();
        Long cursor = null;
        long accounts = 0;
        long expiredTotal = 0;

        try {
            while (true) {
                List<Long> accountIds =
                        bucketMapper.selectAccountIdsWithDueBuckets(now, cursor, batchSize);
                if (accountIds.isEmpty()) {
                    break;
                }
                for (Long accountId : accountIds) {
                    expiredTotal += settleOne(accountId);
                    accounts++;
                }
                cursor = accountIds.get(accountIds.size() - 1);
            }
            metrics.job("expire", "success");
            metrics.bucketExpired(expiredTotal);
            log.info("过期结算完成：accounts={}, expiredAmount={}", accounts, expiredTotal);
        } catch (RuntimeException e) {
            metrics.job("expire", "failed");
            log.error("过期结算异常中断：accounts={}", accounts, e);
        }
    }

    /** 单账户一个事务：一个账户失败不影响其余账户，且事务不会因批量过大而长时间持锁。 */
    private long settleOne(Long accountId) {
        try {
            Long expired = tx.execute(status -> {
                PointAccount account = accountRepository.lockById(accountId);
                return ledgerEngine.settleExpired(account, true);
            });
            return expired == null ? 0 : expired;
        } catch (RuntimeException e) {
            log.error("账户过期结算失败，跳过：accountId={}", accountId, e);
            metrics.job("expire-account", "failed");
            return 0;
        }
    }
}
