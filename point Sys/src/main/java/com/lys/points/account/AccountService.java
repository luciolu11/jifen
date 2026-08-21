package com.lys.points.account;

import com.lys.points.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 积分账户核心服务：所有余额变动都必须经过这里，保证账户余额、每日余额桶与流水账本三者一致。
 */
@Service
@RequiredArgsConstructor
public class AccountService {

    private final PointAccountRepository accountRepository;
    private final PointTransactionRepository transactionRepository;
    private final BucketService bucketService;

    /**
     * 幂等地创建账户。并发下若两个请求同时为同一新用户建账户，
     * 唯一约束 userId 会让其中一个 saveAndFlush 失败并回滚本事务，
     * 调用方（非事务的编排方法）随后重读即可拿到已提交的账户。
     */
    @Transactional
    public PointAccount createAccountIfAbsent(Long userId) {
        Optional<PointAccount> existing = accountRepository.findByUserId(userId);
        if (existing.isPresent()) {
            return existing.get();
        }
        PointAccount account = PointAccount.builder()
                .userId(userId)
                .balance(0)
                .totalEarned(0)
                .totalSpent(0)
                .updatedAt(Instant.now())
                .build();
        return accountRepository.saveAndFlush(account);
    }

    @Transactional(readOnly = true)
    public PointAccount getAccount(Long userId) {
        return accountRepository.findByUserId(userId)
                .orElseThrow(() -> BusinessException.notFound("积分账户不存在"));
    }

    /**
     * 加悲观写锁读取账户。用于转账等需要按固定顺序预先加锁、避免死锁的场景。
     */
    @Transactional
    public PointAccount getAccountForUpdate(Long userId) {
        return accountRepository.findByUserIdForUpdate(userId)
                .orElseThrow(() -> BusinessException.notFound("积分账户不存在"));
    }

    /**
     * 增加积分（收入）。amount 必须为正数。
     */
    @Transactional
    public PointTransaction earn(Long userId, long amount, TransactionType type,
                                 String description, String refType, Long refId) {
        if (amount <= 0) {
            throw new BusinessException("获取积分必须为正数");
        }
        return applyDelta(userId, amount, type, description, refType, refId, null);
    }

    /**
     * 扣减积分（支出）。amount 必须为正数，内部转为负向变动，并校验余额。
     */
    @Transactional
    public PointTransaction spend(Long userId, long amount, TransactionType type,
                                  String description, String refType, Long refId) {
        if (amount <= 0) {
            throw new BusinessException("消耗积分必须为正数");
        }
        return applyDelta(userId, -amount, type, description, refType, refId, null);
    }

    /**
     * 管理员调整积分，delta 可正可负。
     */
    @Transactional
    public PointTransaction adminAdjust(Long userId, long delta, String description) {
        return adminAdjust(userId, delta, description, null);
    }

    /**
     * 管理员调整积分（带幂等键）。同一 idempotencyKey 重复提交只生效一次。
     * 正数进「今日桶」，负数按 FIFO 扣桶；余额不足直接拒绝。
     */
    @Transactional
    public PointTransaction adminAdjust(Long userId, long delta, String description, String idempotencyKey) {
        if (delta == 0) {
            throw new BusinessException("调整数量不能为 0");
        }
        return applyDelta(userId, delta, TransactionType.ADMIN_ADJUST, description,
                "ADMIN", null, null, idempotencyKey);
    }

    /**
     * 通用余额变动。使用悲观锁串行化同一账户的并发操作，并同步维护每日余额桶：
     * <ul>
     *   <li>先结算该用户所有到期桶（生成 EXPIRE 流水、扣减余额）；</li>
     *   <li>收入（delta&gt;0）归集到「今日」桶；</li>
     *   <li>支出（delta&lt;0）按最早过期优先（FIFO）扣桶。</li>
     * </ul>
     */
    @Transactional
    public PointTransaction applyDelta(Long userId, long delta, TransactionType type,
                                       String description, String refType, Long refId,
                                       Long counterpartyUserId) {
        return applyDelta(userId, delta, type, description, refType, refId, counterpartyUserId, null);
    }

    /**
     * 通用余额变动（带幂等键）。并发安全依赖两层机制：
     * <ol>
     *   <li><b>账户悲观行锁</b>：{@code findByUserIdForUpdate} 将同一用户的所有余额变动串行化，
     *       因此在锁内检查幂等键即可保证「同一用户的重复请求」只应用一次；</li>
     *   <li><b>幂等键唯一约束</b>：作为跨用户误用同键等极端情况的数据库兜底。</li>
     * </ol>
     */
    @Transactional
    public PointTransaction applyDelta(Long userId, long delta, TransactionType type,
                                       String description, String refType, Long refId,
                                       Long counterpartyUserId, String idempotencyKey) {
        PointAccount account = accountRepository.findByUserIdForUpdate(userId)
                .orElseThrow(() -> BusinessException.notFound("积分账户不存在"));

        // 在账户锁内做幂等检查：重复请求会被前一次的写入拦截，直接返回既有流水，不重复加减
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<PointTransaction> existing = transactionRepository.findByIdempotencyKey(idempotencyKey);
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        settleExpiry(account);

        long newBalance = account.getBalance() + delta;
        if (newBalance < 0) {
            throw new BusinessException("积分余额不足，当前余额 " + account.getBalance()
                    + "，需要 " + Math.abs(delta));
        }

        if (delta > 0) {
            bucketService.creditToDailyBucket(userId, delta);
        } else if (delta < 0) {
            bucketService.consumeFifo(userId, -delta);
        }

        account.setBalance(newBalance);
        if (delta > 0) {
            account.setTotalEarned(account.getTotalEarned() + delta);
        } else {
            account.setTotalSpent(account.getTotalSpent() + Math.abs(delta));
        }
        accountRepository.save(account);

        PointTransaction tx = PointTransaction.builder()
                .userId(userId)
                .type(type)
                .amount(delta)
                .balanceAfter(newBalance)
                .description(description)
                .refType(refType)
                .refId(refId)
                .counterpartyUserId(counterpartyUserId)
                .idempotencyKey(idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey)
                .build();
        return transactionRepository.save(tx);
    }

    /**
     * 结算指定用户（已加锁账户）的到期桶：作废到期剩余积分、扣减余额并写入 EXPIRE 流水。
     */
    private void settleExpiry(PointAccount account) {
        long expired = bucketService.expireDueBuckets(account.getUserId(), Instant.now());
        if (expired <= 0) {
            return;
        }
        long newBalance = account.getBalance() - expired;
        account.setBalance(newBalance);
        accountRepository.save(account);

        PointTransaction tx = PointTransaction.builder()
                .userId(account.getUserId())
                .type(TransactionType.EXPIRE)
                .amount(-expired)
                .balanceAfter(newBalance)
                .description("积分到期作废")
                .refType("BUCKET")
                .build();
        transactionRepository.save(tx);
    }

    /**
     * 主动结算某用户的到期桶（定时任务 / 查询前调用）。
     */
    @Transactional
    public long expireUser(Long userId) {
        PointAccount account = accountRepository.findByUserIdForUpdate(userId).orElse(null);
        if (account == null) {
            return 0;
        }
        long before = account.getBalance();
        settleExpiry(account);
        return before - account.getBalance();
    }

    @Transactional(readOnly = true)
    public List<PointBucket> getActiveBuckets(Long userId) {
        return bucketService.getActiveBuckets(userId);
    }

    /**
     * 结算所有存在到期桶的用户，返回处理的用户数。供定时任务调用。
     */
    @Transactional
    public int expireAllDue() {
        List<Long> userIds = bucketService.findUsersWithDueBuckets(Instant.now());
        userIds.forEach(this::expireUser);
        return userIds.size();
    }

    @Transactional(readOnly = true)
    public Page<PointTransaction> listTransactions(Long userId, Pageable pageable) {
        return transactionRepository.findByUserIdOrderByCreatedAtDesc(userId, pageable);
    }
}
