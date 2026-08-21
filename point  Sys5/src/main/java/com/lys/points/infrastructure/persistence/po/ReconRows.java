package com.lys.points.infrastructure.persistence.po;

import java.time.Instant;
import java.time.LocalDate;

/** 对账相关的持久化对象集合。 */
public final class ReconRows {

    private ReconRows() {
    }

    public static class Task {
        private Long id;
        private LocalDate reconDate;
        private String reconType;
        private String status;
        private long totalAccounts;
        private long checkedAccounts;
        private long diffCount;
        private Instant startedAt;
        private Instant finishedAt;
        private String errorMessage;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public LocalDate getReconDate() {
            return reconDate;
        }

        public void setReconDate(LocalDate reconDate) {
            this.reconDate = reconDate;
        }

        public String getReconType() {
            return reconType;
        }

        public void setReconType(String reconType) {
            this.reconType = reconType;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        public long getTotalAccounts() {
            return totalAccounts;
        }

        public void setTotalAccounts(long totalAccounts) {
            this.totalAccounts = totalAccounts;
        }

        public long getCheckedAccounts() {
            return checkedAccounts;
        }

        public void setCheckedAccounts(long checkedAccounts) {
            this.checkedAccounts = checkedAccounts;
        }

        public long getDiffCount() {
            return diffCount;
        }

        public void setDiffCount(long diffCount) {
            this.diffCount = diffCount;
        }

        public Instant getStartedAt() {
            return startedAt;
        }

        public void setStartedAt(Instant startedAt) {
            this.startedAt = startedAt;
        }

        public Instant getFinishedAt() {
            return finishedAt;
        }

        public void setFinishedAt(Instant finishedAt) {
            this.finishedAt = finishedAt;
        }

        public String getErrorMessage() {
            return errorMessage;
        }

        public void setErrorMessage(String errorMessage) {
            this.errorMessage = errorMessage;
        }
    }

    public static class Diff {
        private Long id;
        private Long taskId;
        private LocalDate reconDate;
        private String diffType;
        private Long accountId;
        private String appId;
        private String userId;
        private Long bucketId;
        private long expectedValue;
        private long actualValue;
        private long diffValue;
        private String context;
        private String handleStatus;
        private String handledBy;
        private Instant handledAt;
        private String handleRemark;
        private Instant createdAt;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public Long getTaskId() {
            return taskId;
        }

        public void setTaskId(Long taskId) {
            this.taskId = taskId;
        }

        public LocalDate getReconDate() {
            return reconDate;
        }

        public void setReconDate(LocalDate reconDate) {
            this.reconDate = reconDate;
        }

        public String getDiffType() {
            return diffType;
        }

        public void setDiffType(String diffType) {
            this.diffType = diffType;
        }

        public Long getAccountId() {
            return accountId;
        }

        public void setAccountId(Long accountId) {
            this.accountId = accountId;
        }

        public String getAppId() {
            return appId;
        }

        public void setAppId(String appId) {
            this.appId = appId;
        }

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public Long getBucketId() {
            return bucketId;
        }

        public void setBucketId(Long bucketId) {
            this.bucketId = bucketId;
        }

        public long getExpectedValue() {
            return expectedValue;
        }

        public void setExpectedValue(long expectedValue) {
            this.expectedValue = expectedValue;
        }

        public long getActualValue() {
            return actualValue;
        }

        public void setActualValue(long actualValue) {
            this.actualValue = actualValue;
        }

        public long getDiffValue() {
            return diffValue;
        }

        public void setDiffValue(long diffValue) {
            this.diffValue = diffValue;
        }

        public String getContext() {
            return context;
        }

        public void setContext(String context) {
            this.context = context;
        }

        public String getHandleStatus() {
            return handleStatus;
        }

        public void setHandleStatus(String handleStatus) {
            this.handleStatus = handleStatus;
        }

        public String getHandledBy() {
            return handledBy;
        }

        public void setHandledBy(String handledBy) {
            this.handledBy = handledBy;
        }

        public Instant getHandledAt() {
            return handledAt;
        }

        public void setHandledAt(Instant handledAt) {
            this.handledAt = handledAt;
        }

        public String getHandleRemark() {
            return handleRemark;
        }

        public void setHandleRemark(String handleRemark) {
            this.handleRemark = handleRemark;
        }

        public Instant getCreatedAt() {
            return createdAt;
        }

        public void setCreatedAt(Instant createdAt) {
            this.createdAt = createdAt;
        }
    }

    /** L1 校验的聚合结果：账户余额与桶合计的对照。 */
    public static class AccountBucketSum {
        private Long accountId;
        private String appId;
        private String userId;
        private long accAvailable;
        private long accFrozen;
        private long accTotal;
        private long bucketAvailable;
        private long bucketFrozen;

        public Long getAccountId() {
            return accountId;
        }

        public void setAccountId(Long accountId) {
            this.accountId = accountId;
        }

        public String getAppId() {
            return appId;
        }

        public void setAppId(String appId) {
            this.appId = appId;
        }

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public long getAccAvailable() {
            return accAvailable;
        }

        public void setAccAvailable(long accAvailable) {
            this.accAvailable = accAvailable;
        }

        public long getAccFrozen() {
            return accFrozen;
        }

        public void setAccFrozen(long accFrozen) {
            this.accFrozen = accFrozen;
        }

        public long getAccTotal() {
            return accTotal;
        }

        public void setAccTotal(long accTotal) {
            this.accTotal = accTotal;
        }

        public long getBucketAvailable() {
            return bucketAvailable;
        }

        public void setBucketAvailable(long bucketAvailable) {
            this.bucketAvailable = bucketAvailable;
        }

        public long getBucketFrozen() {
            return bucketFrozen;
        }

        public void setBucketFrozen(long bucketFrozen) {
            this.bucketFrozen = bucketFrozen;
        }
    }

    /** L3 校验：不配平的桶。 */
    public static class UnbalancedBucket {
        private Long bucketId;
        private Long accountId;
        private long earned;
        private long sumOfParts;

        public Long getBucketId() {
            return bucketId;
        }

        public void setBucketId(Long bucketId) {
            this.bucketId = bucketId;
        }

        public Long getAccountId() {
            return accountId;
        }

        public void setAccountId(Long accountId) {
            this.accountId = accountId;
        }

        public long getEarned() {
            return earned;
        }

        public void setEarned(long earned) {
            this.earned = earned;
        }

        public long getSumOfParts() {
            return sumOfParts;
        }

        public void setSumOfParts(long sumOfParts) {
            this.sumOfParts = sumOfParts;
        }
    }
}
