package com.lys.points.domain.repository;

import com.lys.points.domain.account.PointAccount;

import java.time.Instant;
import java.util.Optional;

/**
 * 领域层用接口声明自己需要的持久化能力，实现放在基础设施层。
 * 这样领域层（包括 LedgerEngine）不依赖 MyBatis 与 Spring，可以用纯 JUnit 覆盖记账逻辑。
 */
public interface AccountRepository {

    /**
     * 取得账户行的排他锁，不存在时按需自动开户。
     * 所有写操作的第一步，也是并发正确性的基石。
     */
    PointAccount lock(String appId, String userId, String pointType, boolean autoCreate);

    PointAccount lockById(Long accountId);

    Optional<PointAccount> find(String appId, String userId, String pointType);

    Optional<PointAccount> findById(Long accountId);

    /** 带乐观锁校验的保存；版本不匹配说明有代码路径绕过了账户锁，会直接抛断言异常。 */
    void save(PointAccount account, Instant now);

    void touchSettleAt(Long accountId, Instant now);

    void updateStatus(Long accountId, String status, Instant now);
}
