package com.lys.points.config;

import com.lys.points.domain.bucket.ExpiredBucketPolicy;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;

@ConfigurationProperties(prefix = "points")
public class PointsProperties {

    /** 业务时区，用于计算积分桶的自然日归集。存储仍统一使用 UTC。 */
    private String businessZone = "Asia/Shanghai";

    private Bucket bucket = new Bucket();
    private Earn earn = new Earn();
    private Freeze freeze = new Freeze();
    private Reversal reversal = new Reversal();
    private Expire expire = new Expire();
    private FreezeTimeout freezeTimeout = new FreezeTimeout();
    private Idempotent idempotent = new Idempotent();
    private Recon recon = new Recon();
    private Lock lock = new Lock();
    private Security security = new Security();
    private Admin admin = new Admin();

    public ZoneId businessZoneId() {
        return ZoneId.of(businessZone);
    }

    public static class Bucket {
        private int defaultExpireDays = 365;
        private int activeCountWarnThreshold = 200;

        public int getDefaultExpireDays() {
            return defaultExpireDays;
        }

        public void setDefaultExpireDays(int defaultExpireDays) {
            this.defaultExpireDays = defaultExpireDays;
        }

        public int getActiveCountWarnThreshold() {
            return activeCountWarnThreshold;
        }

        public void setActiveCountWarnThreshold(int activeCountWarnThreshold) {
            this.activeCountWarnThreshold = activeCountWarnThreshold;
        }
    }

    public static class Earn {
        private long maxAmountPerRequest = 1_000_000L;

        public long getMaxAmountPerRequest() {
            return maxAmountPerRequest;
        }

        public void setMaxAmountPerRequest(long maxAmountPerRequest) {
            this.maxAmountPerRequest = maxAmountPerRequest;
        }
    }

    public static class Freeze {
        private int defaultTimeoutMinutes = 30;

        public int getDefaultTimeoutMinutes() {
            return defaultTimeoutMinutes;
        }

        public void setDefaultTimeoutMinutes(int defaultTimeoutMinutes) {
            this.defaultTimeoutMinutes = defaultTimeoutMinutes;
        }
    }

    public static class Reversal {
        private ExpiredBucketPolicy expiredBucketPolicy = ExpiredBucketPolicy.REJECT;

        public ExpiredBucketPolicy getExpiredBucketPolicy() {
            return expiredBucketPolicy;
        }

        public void setExpiredBucketPolicy(ExpiredBucketPolicy expiredBucketPolicy) {
            this.expiredBucketPolicy = expiredBucketPolicy;
        }
    }

    public static class Expire {
        private boolean enabled = true;
        private String cron = "0 0 * * * *";
        private int batchSize = 500;
        private long settleThrottleMs = 1000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getCron() {
            return cron;
        }

        public void setCron(String cron) {
            this.cron = cron;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public long getSettleThrottleMs() {
            return settleThrottleMs;
        }

        public void setSettleThrottleMs(long settleThrottleMs) {
            this.settleThrottleMs = settleThrottleMs;
        }
    }

    public static class FreezeTimeout {
        private boolean enabled = true;
        private String cron = "0 * * * * *";
        private int batchSize = 500;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getCron() {
            return cron;
        }

        public void setCron(String cron) {
            this.cron = cron;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }
    }

    public static class Idempotent {
        private int retentionDays = 30;
        private int processingTimeoutSeconds = 60;
        private int cacheTtlSeconds = 300;
        private String cleanCron = "0 0 3 * * *";

        public int getRetentionDays() {
            return retentionDays;
        }

        public void setRetentionDays(int retentionDays) {
            this.retentionDays = retentionDays;
        }

        public int getProcessingTimeoutSeconds() {
            return processingTimeoutSeconds;
        }

        public void setProcessingTimeoutSeconds(int processingTimeoutSeconds) {
            this.processingTimeoutSeconds = processingTimeoutSeconds;
        }

        public int getCacheTtlSeconds() {
            return cacheTtlSeconds;
        }

        public void setCacheTtlSeconds(int cacheTtlSeconds) {
            this.cacheTtlSeconds = cacheTtlSeconds;
        }

        public String getCleanCron() {
            return cleanCron;
        }

        public void setCleanCron(String cleanCron) {
            this.cleanCron = cleanCron;
        }
    }

    public static class Recon {
        private boolean enabled = true;
        private String cron = "0 0 2 * * *";
        private int batchSize = 1000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getCron() {
            return cron;
        }

        public void setCron(String cron) {
            this.cron = cron;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }
    }

    public static class Lock {
        private long accountWaitTimeoutMs = 3000;

        public long getAccountWaitTimeoutMs() {
            return accountWaitTimeoutMs;
        }

        public void setAccountWaitTimeoutMs(long accountWaitTimeoutMs) {
            this.accountWaitTimeoutMs = accountWaitTimeoutMs;
        }
    }

    public static class Security {
        private long signatureToleranceSeconds = 300;
        private long nonceTtlSeconds = 300;
        private String jwtSecret = "";
        private int jwtTtlMinutes = 120;
        private int loginMaxFailures = 5;
        private int loginLockMinutes = 15;

        public long getSignatureToleranceSeconds() {
            return signatureToleranceSeconds;
        }

        public void setSignatureToleranceSeconds(long signatureToleranceSeconds) {
            this.signatureToleranceSeconds = signatureToleranceSeconds;
        }

        public long getNonceTtlSeconds() {
            return nonceTtlSeconds;
        }

        public void setNonceTtlSeconds(long nonceTtlSeconds) {
            this.nonceTtlSeconds = nonceTtlSeconds;
        }

        public String getJwtSecret() {
            return jwtSecret;
        }

        public void setJwtSecret(String jwtSecret) {
            this.jwtSecret = jwtSecret;
        }

        public int getJwtTtlMinutes() {
            return jwtTtlMinutes;
        }

        public void setJwtTtlMinutes(int jwtTtlMinutes) {
            this.jwtTtlMinutes = jwtTtlMinutes;
        }

        public int getLoginMaxFailures() {
            return loginMaxFailures;
        }

        public void setLoginMaxFailures(int loginMaxFailures) {
            this.loginMaxFailures = loginMaxFailures;
        }

        public int getLoginLockMinutes() {
            return loginLockMinutes;
        }

        public void setLoginLockMinutes(int loginLockMinutes) {
            this.loginLockMinutes = loginLockMinutes;
        }
    }

    public static class Admin {
        private long approvalThreshold = 10_000L;
        private int confirmTokenTtlSeconds = 300;

        public long getApprovalThreshold() {
            return approvalThreshold;
        }

        public void setApprovalThreshold(long approvalThreshold) {
            this.approvalThreshold = approvalThreshold;
        }

        public int getConfirmTokenTtlSeconds() {
            return confirmTokenTtlSeconds;
        }

        public void setConfirmTokenTtlSeconds(int confirmTokenTtlSeconds) {
            this.confirmTokenTtlSeconds = confirmTokenTtlSeconds;
        }
    }

    public String getBusinessZone() {
        return businessZone;
    }

    public void setBusinessZone(String businessZone) {
        this.businessZone = businessZone;
    }

    public Bucket getBucket() {
        return bucket;
    }

    public void setBucket(Bucket bucket) {
        this.bucket = bucket;
    }

    public Earn getEarn() {
        return earn;
    }

    public void setEarn(Earn earn) {
        this.earn = earn;
    }

    public Freeze getFreeze() {
        return freeze;
    }

    public void setFreeze(Freeze freeze) {
        this.freeze = freeze;
    }

    public Reversal getReversal() {
        return reversal;
    }

    public void setReversal(Reversal reversal) {
        this.reversal = reversal;
    }

    public Expire getExpire() {
        return expire;
    }

    public void setExpire(Expire expire) {
        this.expire = expire;
    }

    public FreezeTimeout getFreezeTimeout() {
        return freezeTimeout;
    }

    public void setFreezeTimeout(FreezeTimeout freezeTimeout) {
        this.freezeTimeout = freezeTimeout;
    }

    public Idempotent getIdempotent() {
        return idempotent;
    }

    public void setIdempotent(Idempotent idempotent) {
        this.idempotent = idempotent;
    }

    public Recon getRecon() {
        return recon;
    }

    public void setRecon(Recon recon) {
        this.recon = recon;
    }

    public Lock getLock() {
        return lock;
    }

    public void setLock(Lock lock) {
        this.lock = lock;
    }

    public Security getSecurity() {
        return security;
    }

    public void setSecurity(Security security) {
        this.security = security;
    }

    public Admin getAdmin() {
        return admin;
    }

    public void setAdmin(Admin admin) {
        this.admin = admin;
    }
}
