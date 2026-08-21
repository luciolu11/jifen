package com.lys.points.domain.bucket;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * 桶分摊算法。纯函数，无任何外部依赖，可直接用 JUnit 覆盖全部边界。
 */
public final class BucketAllocator {

    private BucketAllocator() {
    }

    /**
     * FEFO 分摊：按最早过期优先的顺序从各桶取额度。
     *
     * @param buckets  候选桶，内部会重新按 FEFO 排序，不依赖调用方的顺序
     * @param need     需要的总额
     * @param supplier 从桶上取「可支配额度」的方式（扣减/冻结取 available，确认扣减取 frozen）
     * @throws BizException 余额不足时整笔拒绝，不做部分扣减
     */
    public static List<Allocation> allocateFefo(List<PointBucket> buckets, long need,
                                                ToLongFunction<PointBucket> supplier) {
        if (need <= 0) {
            throw new BizException(ErrorCode.AMOUNT_INVALID);
        }
        List<PointBucket> sorted = new ArrayList<>(buckets);
        sorted.sort(PointBucket.FEFO);

        List<Allocation> result = new ArrayList<>();
        long remaining = need;
        for (PointBucket bucket : sorted) {
            if (remaining == 0) {
                break;
            }
            long capacity = supplier.applyAsLong(bucket);
            if (capacity <= 0) {
                continue;
            }
            long take = Math.min(capacity, remaining);
            result.add(new Allocation(bucket.getId(), take));
            remaining -= take;
        }
        if (remaining > 0) {
            long available = need - remaining;
            throw new BizException(ErrorCode.INSUFFICIENT_BALANCE, Map.of(
                    "required", need,
                    "availableBalance", available,
                    "shortage", remaining));
        }
        assertBalanced(result, need);
        return result;
    }

    /** 扣减与冻结走可用额度。 */
    public static List<Allocation> allocateFromAvailable(List<PointBucket> buckets, long need) {
        return allocateFefo(buckets, need, PointBucket::getAvailableAmount);
    }

    /**
     * 按给定顺序从冻结额度中分摊（确认扣减与释放使用）。
     * <p>
     * 刻意不重新做 FEFO 排序：冻结时已经确定了这笔额度来自哪些桶，确认扣减只是把这个占用兑现。
     * 重新排序可能结算到冻结时没占用的桶上，导致冻结明细与结算明细对不上，冲正时无从回退。
     * 而原冻结明细本身就是按 FEFO 生成的，按其顺序结算的实际效果仍是「先结算最早过期的」。
     */
    public static List<Allocation> allocateInOrder(List<Allocation> capacities, long need) {
        if (need <= 0) {
            throw new BizException(ErrorCode.AMOUNT_INVALID);
        }
        List<Allocation> result = new ArrayList<>();
        long remaining = need;
        for (Allocation capacity : capacities) {
            if (remaining == 0) {
                break;
            }
            long take = Math.min(capacity.amount(), remaining);
            if (take > 0) {
                result.add(new Allocation(capacity.bucketId(), take));
                remaining -= take;
            }
        }
        if (remaining > 0) {
            throw new LedgerAssertionException(
                    "按序分摊未能满足需求，说明冻结明细与冻结额不一致：need=%d, shortage=%d".formatted(need, remaining));
        }
        assertBalanced(result, need);
        return result;
    }

    /**
     * 冲正的比例分摊：按原明细占比分配冲正金额，余数按明细顺序补足。
     * <p>
     * 先向下取整再补余数，而不是四舍五入——四舍五入时多个桶的误差可能让分摊总和超过冲正金额，
     * 等于凭空多退。向下取整保证不超，余数再精确补足。
     * <p>
     * 每一轮都检查单桶上限：多次部分冲正时某个桶可能已被退满，此时按比例算出的份额必须截断，
     * 超出部分顺延给其他桶。少了这个检查就会出现「某桶累计退回超过原扣额」，破坏 L3 不变式。
     *
     * @param originalEntries 原流水的桶明细
     * @param alreadyReverted 该原流水此前已冲正的金额，按桶汇总
     * @param reverseAmount   本次冲正金额
     */
    public static List<Allocation> allocateProportional(List<Allocation> originalEntries,
                                                        Map<Long, Long> alreadyReverted,
                                                        long reverseAmount) {
        if (reverseAmount <= 0) {
            throw new BizException(ErrorCode.AMOUNT_INVALID);
        }
        long originalTotal = originalEntries.stream().mapToLong(Allocation::amount).sum();
        if (originalTotal <= 0) {
            throw new LedgerAssertionException("原流水明细金额合计为 0，无法冲正");
        }

        long[] caps = new long[originalEntries.size()];
        long[] shares = new long[originalEntries.size()];
        long allocated = 0;

        for (int i = 0; i < originalEntries.size(); i++) {
            Allocation entry = originalEntries.get(i);
            caps[i] = entry.amount() - alreadyReverted.getOrDefault(entry.bucketId(), 0L);
            if (caps[i] < 0) {
                throw new LedgerAssertionException(
                        "桶累计冲正已超过原扣额：bucketId=%d".formatted(entry.bucketId()));
            }
            long share = Math.min(reverseAmount * entry.amount() / originalTotal, caps[i]);
            shares[i] = share;
            allocated += share;
        }

        long remainder = reverseAmount - allocated;
        for (int i = 0; i < shares.length && remainder > 0; i++) {
            long room = caps[i] - shares[i];
            long add = Math.min(remainder, room);
            if (add > 0) {
                shares[i] += add;
                remainder -= add;
            }
        }

        if (remainder != 0) {
            long reversible = 0;
            for (long cap : caps) {
                reversible += cap;
            }
            throw new BizException(ErrorCode.REVERSAL_AMOUNT_EXCEED, Map.of(
                    "requestedAmount", reverseAmount,
                    "reversibleAmount", reversible));
        }

        List<Allocation> result = new ArrayList<>();
        for (int i = 0; i < shares.length; i++) {
            if (shares[i] > 0) {
                result.add(new Allocation(originalEntries.get(i).bucketId(), shares[i]));
            }
        }
        assertBalanced(result, reverseAmount);
        return result;
    }

    /** 配平校验：一条流水的所有明细金额之和必须精确等于流水金额。 */
    public static void assertBalanced(List<Allocation> allocations, long expected) {
        long sum = allocations.stream().mapToLong(Allocation::amount).sum();
        LedgerAssertionException.check(sum == expected,
                "分摊未配平：expected=%d, actual=%d", expected, sum);
    }

    public static Comparator<PointBucket> fefoComparator() {
        return PointBucket.FEFO;
    }

    /** 从候选桶中挑出在给定时刻仍可用的部分。 */
    public static List<PointBucket> usableAt(List<PointBucket> buckets, Instant now) {
        return buckets.stream().filter(b -> b.isUsableAt(now)).sorted(PointBucket.FEFO).toList();
    }
}
