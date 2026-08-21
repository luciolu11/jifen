package com.lys.points.infrastructure.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class LedgerMetrics {

    private final MeterRegistry registry;
    private final ConcurrentMap<String, Counter> counters = new ConcurrentHashMap<>();

    public LedgerMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void txn(String type, String result) {
        counter("points_txn_total", "type", type, "result", result).increment();
    }

    public void amount(String type, long amount) {
        counter("points_txn_amount_total", "type", type).increment(amount);
    }

    /** 悲观锁已保证串行，这个计数一旦非零就说明有代码路径绕过了账户锁。 */
    public void optimisticLockFailure(String entity) {
        counter("points_optimistic_lock_failure_total", "entity", entity).increment();
    }

    public void accountLockTimeout() {
        counter("points_account_lock_timeout_total").increment();
    }

    public void idempotentHit(String scene, String outcome) {
        counter("points_idempotent_hit_total", "scene", scene, "outcome", outcome).increment();
    }

    public void bucketExpired(long amount) {
        counter("points_bucket_expired_amount_total").increment(amount);
    }

    public void reversal(String outcome) {
        counter("points_reversal_total", "outcome", outcome).increment();
    }

    public void reconDiff(String diffType) {
        counter("points_recon_diff_total", "type", diffType).increment();
    }

    public void job(String job, String result) {
        counter("points_job_total", "job", job, "result", result).increment();
    }

    public void invariantViolation(String where) {
        counter("points_invariant_violation_total", "where", where).increment();
    }

    private Counter counter(String name, String... tags) {
        String key = name + String.join("|", tags);
        return counters.computeIfAbsent(key, k -> Counter.builder(name).tags(tags).register(registry));
    }
}
