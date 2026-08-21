package com.lys.points.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lys.points.application.dto.Responses;
import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.config.PointsProperties;
import com.lys.points.infrastructure.metrics.LedgerMetrics;
import com.lys.points.infrastructure.persistence.mapper.AccountMapper;
import com.lys.points.infrastructure.persistence.mapper.ReconMapper;
import com.lys.points.infrastructure.persistence.mapper.TransactionMapper;
import com.lys.points.infrastructure.persistence.po.ReconRows;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * 三层对账稽核。
 * <p>
 * 之所以要三层而不是只查一个总账，是因为不同层次的差异指向完全不同的缺陷：
 * <ul>
 *   <li>L1（账户 vs 桶）：账户余额与桶合计不符，说明某次记账只更新了一边</li>
 *   <li>L2（账户 vs 流水）：余额与流水净额不符，说明存在不写流水的余额改动</li>
 *   <li>L3（桶内配平）：桶自身四项之和不等于 earned，说明分摊算法有缺陷</li>
 * </ul>
 * 只查总账的话，这三类问题会表现成同一个数字，排查时无从下手。
 */
@Service
public class ReconService {

    private static final Logger log = LoggerFactory.getLogger(ReconService.class);

    private final AccountMapper accountMapper;
    private final ReconMapper reconMapper;
    private final TransactionMapper transactionMapper;
    private final PointsProperties properties;
    private final LedgerMetrics metrics;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ReconService(AccountMapper accountMapper, ReconMapper reconMapper,
                        TransactionMapper transactionMapper, PointsProperties properties,
                        LedgerMetrics metrics, ObjectMapper objectMapper, Clock clock) {
        this.accountMapper = accountMapper;
        this.reconMapper = reconMapper;
        this.transactionMapper = transactionMapper;
        this.properties = properties;
        this.metrics = metrics;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * 执行对账。
     * <p>
     * 多实例并发启动由 {@code (recon_date, recon_type)} 唯一约束挡住，抢不到任务的实例直接返回，
     * 不需要引入分布式锁——数据库已经提供了这个语义，再加一层锁只会多一个可能出故障的组件。
     */
    public Responses.ReconTask run(LocalDate reconDate, String reconType) {
        ReconRows.Task task = new ReconRows.Task();
        task.setReconDate(reconDate);
        task.setReconType(reconType);
        task.setStatus("RUNNING");
        Instant now = clock.instant();

        int inserted = reconMapper.insertTask(task, now);
        if (inserted == 0) {
            ReconRows.Task existing = reconMapper.selectTask(reconDate, reconType);
            log.info("对账任务已存在，跳过：date={}, type={}, status={}",
                    reconDate, reconType, existing.getStatus());
            return toResponse(existing);
        }
        ReconRows.Task created = reconMapper.selectTask(reconDate, reconType);

        long checked = 0;
        long diffCount = 0;
        try {
            Long cursor = null;
            int batchSize = properties.getRecon().getBatchSize();
            while (true) {
                List<Long> accountIds = accountMapper.selectIdRange(cursor, batchSize);
                if (accountIds.isEmpty()) {
                    break;
                }
                diffCount += checkBatch(created, reconDate, accountIds);
                reconMapper.upsertSnapshot(reconDate, accountIds, clock.instant());
                checked += accountIds.size();
                cursor = accountIds.get(accountIds.size() - 1);
            }
            created.setTotalAccounts(accountMapper.countAll());
            created.setCheckedAccounts(checked);
            created.setDiffCount(diffCount);
            created.setStatus(diffCount > 0 ? "DIFF" : "SUCCESS");
            created.setFinishedAt(clock.instant());
            reconMapper.updateTask(created);

            metrics.job("recon", diffCount > 0 ? "diff" : "success");
            log.info("对账完成：date={}, checked={}, diff={}", reconDate, checked, diffCount);
        } catch (RuntimeException e) {
            created.setStatus("FAILED");
            created.setCheckedAccounts(checked);
            created.setDiffCount(diffCount);
            created.setFinishedAt(clock.instant());
            created.setErrorMessage(e.toString());
            reconMapper.updateTask(created);
            metrics.job("recon", "failed");
            log.error("对账失败：date={}", reconDate, e);
        }
        return toResponse(created);
    }

    private long checkBatch(ReconRows.Task task, LocalDate reconDate, List<Long> accountIds) {
        Instant now = clock.instant();
        long diffs = 0;

        for (ReconRows.AccountBucketSum row : reconMapper.checkL1(accountIds, now)) {
            if (row.getAccAvailable() != row.getBucketAvailable()) {
                diffs += record(task, reconDate, "L1_ACCOUNT_AVAILABLE_MISMATCH", row,
                        row.getBucketAvailable(), row.getAccAvailable(), null);
            }
            if (row.getAccFrozen() != row.getBucketFrozen()) {
                diffs += record(task, reconDate, "L1_ACCOUNT_FROZEN_MISMATCH", row,
                        row.getBucketFrozen(), row.getAccFrozen(), null);
            }
            if (row.getAccTotal() != row.getAccAvailable() + row.getAccFrozen()) {
                diffs += record(task, reconDate, "L1_ACCOUNT_TOTAL_MISMATCH", row,
                        row.getAccAvailable() + row.getAccFrozen(), row.getAccTotal(), null);
            }
        }

        for (ReconRows.UnbalancedBucket bucket : reconMapper.checkL3(accountIds)) {
            ReconRows.AccountBucketSum stub = new ReconRows.AccountBucketSum();
            stub.setAccountId(bucket.getAccountId());
            stub.setAppId("-");
            stub.setUserId("-");
            diffs += record(task, reconDate, "L3_BUCKET_UNBALANCED", stub,
                    bucket.getEarned(), bucket.getSumOfParts(), bucket.getBucketId());
        }

        for (ReconRows.AccountBucketSum row : reconMapper.checkNegative(accountIds)) {
            diffs += record(task, reconDate, "NEGATIVE_BALANCE", row, 0, row.getAccAvailable(), null);
        }

        diffs += checkLevel2(task, reconDate, accountIds);
        return diffs;
    }

    /**
     * L2：账户总额应等于流水净额。
     * <p>
     * 用前一日快照做增量，只累加当日流水。全量扫历史流水的成本随时间线性增长，
     * 上线一年后日终对账就跑不完了。没有快照时（首次运行）退化为全量。
     */
    private long checkLevel2(ReconRows.Task task, LocalDate reconDate, List<Long> accountIds) {
        ZoneId zone = properties.businessZoneId();
        Instant dayEnd = reconDate.plusDays(1).atStartOfDay(zone).toInstant();
        LocalDate previous = reconDate.minusDays(1);
        Instant previousEnd = reconDate.atStartOfDay(zone).toInstant();

        long diffs = 0;
        for (Long accountId : accountIds) {
            Long baseline = reconMapper.selectSnapshotTotal(previous, accountId);
            Long net = transactionMapper.sumNetAmountByAccount(accountId,
                    baseline == null ? null : previousEnd, dayEnd);
            long expected = (baseline == null ? 0 : baseline) + (net == null ? 0 : net);

            var account = accountMapper.selectById(accountId);
            if (account == null || account.getTotalBalance() == expected) {
                continue;
            }
            ReconRows.AccountBucketSum row = new ReconRows.AccountBucketSum();
            row.setAccountId(accountId);
            row.setAppId(account.getAppId());
            row.setUserId(account.getUserId());
            diffs += record(task, reconDate, "L2_TXN_SUM_MISMATCH", row,
                    expected, account.getTotalBalance(), null);
        }
        return diffs;
    }

    private long record(ReconRows.Task task, LocalDate reconDate, String diffType,
                        ReconRows.AccountBucketSum row, long expected, long actual, Long bucketId) {
        ReconRows.Diff diff = new ReconRows.Diff();
        diff.setTaskId(task.getId());
        diff.setReconDate(reconDate);
        diff.setDiffType(diffType);
        diff.setAccountId(row.getAccountId());
        diff.setAppId(row.getAppId());
        diff.setUserId(row.getUserId());
        diff.setBucketId(bucketId);
        diff.setExpectedValue(expected);
        diff.setActualValue(actual);
        diff.setDiffValue(actual - expected);
        diff.setContext(toJson(Map.of(
                "accAvailable", row.getAccAvailable(),
                "accFrozen", row.getAccFrozen(),
                "bucketAvailable", row.getBucketAvailable(),
                "bucketFrozen", row.getBucketFrozen())));
        reconMapper.insertDiff(diff, clock.instant());
        metrics.reconDiff(diffType);
        log.error("对账差异：type={}, accountId={}, expected={}, actual={}",
                diffType, row.getAccountId(), expected, actual);
        return 1;
    }

    public List<ReconRows.Diff> diffs(Long taskId, Long accountId, String handleStatus, int size) {
        return reconMapper.selectDiffs(taskId, accountId, handleStatus, Math.min(size, 500));
    }

    public List<ReconRows.Task> recentTasks(int size) {
        return reconMapper.selectRecentTasks(Math.min(size, 100));
    }

    public void handleDiff(Long diffId, String handleStatus, String operator, String remark) {
        if (reconMapper.selectDiffById(diffId) == null) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        reconMapper.updateDiffHandled(diffId, handleStatus, operator, remark, clock.instant());
    }

    public static Responses.ReconTask toResponse(ReconRows.Task task) {
        return new Responses.ReconTask(task.getId(), task.getReconDate(), task.getReconType(),
                task.getStatus(), task.getTotalAccounts(), task.getCheckedAccounts(),
                task.getDiffCount(), task.getStartedAt(), task.getFinishedAt());
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }
}
