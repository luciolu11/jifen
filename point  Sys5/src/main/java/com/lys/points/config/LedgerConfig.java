package com.lys.points.config;

import com.lys.points.common.util.NoGenerator;
import com.lys.points.domain.ledger.LedgerEngine;
import com.lys.points.domain.repository.AccountRepository;
import com.lys.points.domain.repository.BucketRepository;
import com.lys.points.domain.repository.TransactionRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 领域层刻意不带 Spring 注解，装配集中在这里。
 * 代价是多一个配置类，收益是记账逻辑可以脱离容器用纯 JUnit 覆盖，
 * 并且「领域层不依赖框架」这条约束能被 ArchUnit 强制执行。
 */
@Configuration
public class LedgerConfig {

    @Bean
    public LedgerEngine ledgerEngine(AccountRepository accountRepository,
                                     BucketRepository bucketRepository,
                                     TransactionRepository transactionRepository,
                                     Clock clock,
                                     NoGenerator noGenerator,
                                     PointsProperties properties) {
        return new LedgerEngine(accountRepository, bucketRepository, transactionRepository,
                clock, properties.businessZoneId(), noGenerator::nextTxnNo,
                properties.getExpire().getSettleThrottleMs());
    }
}
