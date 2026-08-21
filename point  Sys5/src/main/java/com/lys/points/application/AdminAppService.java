package com.lys.points.application;

import com.lys.points.application.dto.Requests;
import com.lys.points.application.dto.Responses;
import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.config.PointsProperties;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.bucket.ExpirePolicy;
import com.lys.points.domain.bucket.PointBucket;
import com.lys.points.domain.ledger.LedgerContext;
import com.lys.points.domain.ledger.LedgerEngine;
import com.lys.points.domain.ledger.LedgerResult;
import com.lys.points.domain.repository.AccountRepository;
import com.lys.points.domain.repository.BucketRepository;
import com.lys.points.domain.transaction.TransactionType;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import com.lys.points.infrastructure.persistence.mapper.AdminMapper;
import com.lys.points.infrastructure.persistence.po.AdminRows;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 运营后台的账户操作。
 * <p>
 * 人工调整是本系统唯一能凭运营意志凭空增减积分的入口，因此设计上处处设卡：
 * 强制填写原因与备注、大额需要第二人审批、提交人不能审批自己的单子、全过程写审计日志。
 */
@Service
public class AdminAppService {

    private static final Logger log = LoggerFactory.getLogger(AdminAppService.class);

    private final LedgerEngine ledgerEngine;
    private final AccountRepository accountRepository;
    private final BucketRepository bucketRepository;
    private final AdminMapper adminMapper;
    private final PointsProperties properties;
    private final PasswordEncoder passwordEncoder;
    private final LedgerMetrics metrics;
    private final Clock clock;
    private final TransactionTemplate tx;

    public AdminAppService(LedgerEngine ledgerEngine, AccountRepository accountRepository,
                           BucketRepository bucketRepository, AdminMapper adminMapper,
                           PointsProperties properties, PasswordEncoder passwordEncoder,
                           LedgerMetrics metrics, Clock clock,
                           PlatformTransactionManager transactionManager) {
        this.ledgerEngine = ledgerEngine;
        this.accountRepository = accountRepository;
        this.bucketRepository = bucketRepository;
        this.adminMapper = adminMapper;
        this.properties = properties;
        this.passwordEncoder = passwordEncoder;
        this.metrics = metrics;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public AdminRows.User authenticate(String username, String rawPassword) {
        AdminRows.User user = adminMapper.selectUserByUsername(username);
        // 用户不存在时也做一次密码校验，避免通过响应时间差异枚举出有效用户名
        String hash = user == null ? "$2a$10$invalidinvalidinvalidinvalidinvalidinvalidinvalidinvalidin"
                : user.getPasswordHash();
        boolean matched = passwordEncoder.matches(rawPassword, hash);
        if (user == null || !matched) {
            throw new BizException(ErrorCode.LOGIN_FAILED);
        }
        if (!user.isEnabled()) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        adminMapper.updateLastLogin(user.getId(), clock.instant());
        return user;
    }

    /**
     * 提交人工调整。
     * <p>
     * 超过阈值的调整只落单不记账，等待第二人审批。阈值不是为了防恶意（有权限的人总能分多次操作），
     * 而是为了给误操作留一道确认——多敲一个零的成本，与走一次审批流的成本完全不成比例。
     */
    public Map<String, Object> submitAdjust(Requests.AdminAdjust request, String operator) {
        boolean needsApproval = request.amount() > properties.getAdmin().getApprovalThreshold();

        AdminRows.Adjust adjust = new AdminRows.Adjust();
        adjust.setAppId(request.appId());
        adjust.setUserId(request.userId());
        adjust.setPointType(PointsAppService.pointType(request.pointType()));
        adjust.setDirection(request.direction());
        adjust.setAmount(request.amount());
        adjust.setExpireStrategy(request.expireStrategy() == null ? null : request.expireStrategy().name());
        adjust.setExpireDays(request.expireDays());
        adjust.setExpireAt(request.expireAt());
        adjust.setReason(request.reason());
        adjust.setRemark(request.remark());
        adjust.setSubmittedBy(operator);
        adjust.setStatus(needsApproval ? "PENDING_APPROVAL" : "COMPLETED");

        if (needsApproval) {
            adminMapper.insertAdjust(adjust, clock.instant());
            log.info("人工调整待审批：id={}, operator={}, amount={}",
                    adjust.getId(), operator, request.amount());
            return Map.of("adjustId", adjust.getId(), "status", "PENDING_APPROVAL",
                    "message", "金额超过阈值，已提交审批");
        }

        Responses.Txn txn = applyAdjust(adjust, operator);
        adjust.setTxnNo(txn.txnNo());
        adminMapper.insertAdjust(adjust, clock.instant());
        return Map.of("adjustId", adjust.getId(), "status", "COMPLETED", "txn", txn);
    }

    public Map<String, Object> approveAdjust(Long adjustId, String approver) {
        AdminRows.Adjust adjust = requireAdjust(adjustId);
        if (!"PENDING_APPROVAL".equals(adjust.getStatus())) {
            throw new BizException(ErrorCode.ADJUST_STATUS_INVALID, Map.of("status", adjust.getStatus()));
        }
        // 自审自批等于没有审批
        if (approver.equals(adjust.getSubmittedBy())) {
            throw new BizException(ErrorCode.APPROVAL_NOT_ALLOWED);
        }
        Responses.Txn txn = applyAdjust(adjust, approver);
        adminMapper.updateAdjustStatus(adjustId, "APPROVED", txn.txnNo(), approver, null, clock.instant());
        return Map.of("adjustId", adjustId, "status", "APPROVED", "txn", txn);
    }

    public void rejectAdjust(Long adjustId, String approver, String remark) {
        AdminRows.Adjust adjust = requireAdjust(adjustId);
        if (!"PENDING_APPROVAL".equals(adjust.getStatus())) {
            throw new BizException(ErrorCode.ADJUST_STATUS_INVALID, Map.of("status", adjust.getStatus()));
        }
        adminMapper.updateAdjustStatus(adjustId, "REJECTED", null, approver, remark, clock.instant());
    }

    private Responses.Txn applyAdjust(AdminRows.Adjust adjust, String operator) {
        LedgerResult result = tx.execute(status -> {
            boolean credit = "IN".equals(adjust.getDirection());
            PointAccount account = ledgerEngine.lockAccount(adjust.getAppId(), adjust.getUserId(),
                    adjust.getPointType(), credit);
            LedgerContext context = LedgerContext.ofAdmin(
                    adjust.getReason(), operator, adjust.getRemark());
            if (credit) {
                ExpirePolicy policy = resolvePolicy(adjust);
                return ledgerEngine.credit(account, adjust.getAmount(), policy,
                        TransactionType.ADJUST_IN, context);
            }
            return ledgerEngine.debit(account, adjust.getAmount(), TransactionType.ADJUST_OUT, context);
        });
        metrics.txn("ADJUST_" + adjust.getDirection(), "success");
        return Responses.Txn.from(result);
    }

    private ExpirePolicy resolvePolicy(AdminRows.Adjust adjust) {
        if (adjust.getExpireStrategy() == null) {
            return ExpirePolicy.ofDays(properties.getBucket().getDefaultExpireDays());
        }
        return switch (adjust.getExpireStrategy()) {
            case "FIXED" -> ExpirePolicy.ofFixed(adjust.getExpireAt());
            case "NEVER" -> ExpirePolicy.never();
            default -> ExpirePolicy.ofDays(adjust.getExpireDays() == null
                    ? properties.getBucket().getDefaultExpireDays() : adjust.getExpireDays());
        };
    }

    private AdminRows.Adjust requireAdjust(Long adjustId) {
        AdminRows.Adjust adjust = adminMapper.selectAdjustById(adjustId);
        if (adjust == null) {
            throw new BizException(ErrorCode.ADJUST_NOT_FOUND);
        }
        return adjust;
    }

    public List<AdminRows.Adjust> listAdjusts(String status, int size) {
        return adminMapper.selectAdjusts(status, Math.min(size, 200));
    }

    /**
     * L1 差异的修复工具：按桶的实际金额重算账户余额。
     * <p>
     * 只允许「以桶为准修账户」这一个方向：桶是每笔记账真实落地的地方，而账户余额是冗余的聚合值，
     * 反过来改桶等于用一个可能已经错了的数去覆盖原始记录。
     * <p>
     * 必须先用 dryRun 看清将要发生的改动，这个约束是刻意的——修数据脚本一旦跑错，
     * 造成的损失通常比原始差异大得多。
     */
    public Map<String, Object> repairAccountBalance(Long accountId, boolean dryRun, String operator) {
        return tx.execute(status -> {
            PointAccount account = accountRepository.lockById(accountId);
            Instant now = clock.instant();
            List<PointBucket> buckets = bucketRepository.listByAccount(accountId, true);

            long available = buckets.stream()
                    .filter(b -> b.isUsableAt(now))
                    .mapToLong(PointBucket::getAvailableAmount).sum();
            long frozen = buckets.stream().mapToLong(PointBucket::getFrozenAmount).sum();

            Map<String, Object> report = Map.of(
                    "accountId", accountId,
                    "dryRun", dryRun,
                    "currentAvailable", account.getAvailableBalance(),
                    "currentFrozen", account.getFrozenBalance(),
                    "expectedAvailable", available,
                    "expectedFrozen", frozen,
                    "changed", account.getAvailableBalance() != available
                            || account.getFrozenBalance() != frozen);

            if (!dryRun && Boolean.TRUE.equals(report.get("changed"))) {
                account.setAvailableBalance(available);
                account.setFrozenBalance(frozen);
                account.setTotalBalance(available + frozen);
                accountRepository.save(account, now);
                log.warn("账户余额已按桶合计修复：accountId={}, operator={}, available={}, frozen={}",
                        accountId, operator, available, frozen);
            }
            return report;
        });
    }

    public Responses.Balance accountDetail(String appId, String userId, String pointType) {
        return accountRepository.find(appId, userId, PointsAppService.pointType(pointType))
                .map(Responses.Balance::from)
                .orElseThrow(() -> new BizException(ErrorCode.ACCOUNT_NOT_FOUND));
    }
}
