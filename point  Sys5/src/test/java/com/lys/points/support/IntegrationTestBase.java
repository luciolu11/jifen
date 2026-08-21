package com.lys.points.support;

import com.lys.points.application.dto.Requests;
import com.lys.points.application.dto.Responses;
import com.lys.points.application.FreezeAppService;
import com.lys.points.application.PointsAppService;
import com.lys.points.application.QueryAppService;
import com.lys.points.application.ReversalAppService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Instant;
import java.util.UUID;

/**
 * 集成测试基座：真实 PostgreSQL + 可控时钟。
 * <p>
 * 不用 H2 的原因是本系统的正确性直接依赖 PG 特性——{@code FOR UPDATE} 的锁语义、
 * {@code SKIP LOCKED}、部分索引、声明式分区、{@code ON CONFLICT DO UPDATE}、
 * {@code FILTER (WHERE)} 聚合，这些 H2 要么不支持要么行为不同。用 H2 跑绿只会带来虚假的安心。
 * <p>
 * 容器用静态字段 + 手动 start，让所有子类共享同一个实例；JVM 退出时 Ryuk 负责回收。
 */
@Tag("requires-docker")
@SpringBootTest
@ActiveProfiles("test")
@Import(TestClockConfig.class)
public abstract class IntegrationTestBase {

    @SuppressWarnings("resource")
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("points")
            .withUsername("points")
            .withPassword("points");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    protected PointsAppService pointsAppService;
    @Autowired
    protected FreezeAppService freezeAppService;
    @Autowired
    protected ReversalAppService reversalAppService;
    @Autowired
    protected QueryAppService queryAppService;
    @Autowired
    protected MutableClock clock;
    @Autowired
    protected JdbcTemplate jdbc;

    protected static final String APP = "demo";
    protected String userId;

    /**
     * 每个用例换一个 userId 而不是清库。
     * <p>
     * 清库要按外键顺序 truncate 十几张表，还得处理分区，写起来啰嗦且容易漏；
     * 换用户则天然隔离，顺带让「多账户共存」成为每个用例的背景条件。
     */
    @BeforeEach
    void freshUser() {
        userId = "u-" + UUID.randomUUID().toString().substring(0, 12);
        clock.reset(Instant.parse("2026-08-21T02:00:00Z"));
    }

    protected Responses.Txn earn(long amount, int expireDays) {
        return pointsAppService.earn(APP, new Requests.Earn(userId, null, amount,
                com.lys.points.domain.bucket.ExpireStrategy.DAYS, expireDays, null,
                "TEST", null, null), key());
    }

    protected Responses.Txn consume(long amount, String bizNo) {
        return pointsAppService.consume(APP, new Requests.Consume(userId, null, amount,
                "ORDER", bizNo, null), key());
    }

    protected Responses.Balance balance() {
        return queryAppService.balance(APP, userId, null);
    }

    protected static String key() {
        return UUID.randomUUID().toString();
    }
}
