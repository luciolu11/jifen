package com.lys.points.infrastructure.persistence;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;
import com.lys.points.config.PointsProperties;
import com.lys.points.domain.PointsConstants;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.repository.AccountRepository;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import com.lys.points.infrastructure.persistence.mapper.AccountMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public class AccountRepositoryImpl implements AccountRepository {

    private final AccountMapper accountMapper;
    private final LedgerMetrics metrics;
    private final PointsProperties properties;

    public AccountRepositoryImpl(AccountMapper accountMapper, LedgerMetrics metrics,
                                 PointsProperties properties) {
        this.accountMapper = accountMapper;
        this.metrics = metrics;
        this.properties = properties;
    }

    @Override
    public PointAccount lock(String appId, String userId, String pointType, boolean autoCreate) {
        applyLockTimeout();
        String type = pointType == null ? PointsConstants.DEFAULT_POINT_TYPE : pointType;

        PointAccount account = accountMapper.lockByKey(appId, userId, type);
        if (account == null && autoCreate) {
            PointAccount seed = new PointAccount();
            seed.setAppId(appId);
            seed.setUserId(userId);
            seed.setPointType(type);
            // 并发下另一个事务可能同时开户；ON CONFLICT DO NOTHING 让两者都能继续
            accountMapper.insertIgnore(seed, Instant.now());
            account = accountMapper.lockByKey(appId, userId, type);
        }
        if (account == null) {
            throw new BizException(ErrorCode.ACCOUNT_NOT_FOUND);
        }
        return account;
    }

    @Override
    public PointAccount lockById(Long accountId) {
        applyLockTimeout();
        PointAccount account = accountMapper.lockById(accountId);
        if (account == null) {
            throw new BizException(ErrorCode.ACCOUNT_NOT_FOUND);
        }
        return account;
    }

    @Override
    public Optional<PointAccount> find(String appId, String userId, String pointType) {
        return Optional.ofNullable(accountMapper.selectByKey(appId, userId,
                pointType == null ? PointsConstants.DEFAULT_POINT_TYPE : pointType));
    }

    @Override
    public Optional<PointAccount> findById(Long accountId) {
        return Optional.ofNullable(accountMapper.selectById(accountId));
    }

    @Override
    public void save(PointAccount account, Instant now) {
        account.assertInvariant();
        int rows = accountMapper.updateBalance(account, now);
        if (rows != 1) {
            // 悲观锁已保证串行，走到这里说明有代码路径绕过了账户锁，是缺陷而非并发冲突
            metrics.optimisticLockFailure("account");
            throw new LedgerAssertionException(
                    "账户乐观锁校验失败，说明存在绕过账户锁的写路径：accountId=%s, version=%d"
                            .formatted(account.getId(), account.getVersion()));
        }
        account.setVersion(account.getVersion() + 1);
        account.setUpdatedAt(now);
    }

    @Override
    public void touchSettleAt(Long accountId, Instant now) {
        accountMapper.updateLastSettleAt(accountId, now);
    }

    @Override
    public void updateStatus(Long accountId, String status, Instant now) {
        accountMapper.updateStatus(accountId, status, now);
    }

    /**
     * 限制锁等待时长。没有上限时，热点账户上的请求会一直排队，
     * 最终把连接池占满并把故障扩散到所有账户。
     */
    private void applyLockTimeout() {
        accountMapper.setLockTimeout(properties.getLock().getAccountWaitTimeoutMs() + "ms");
    }
}
