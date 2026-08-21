package com.lys.points.domain.bucket;

import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.LedgerAssertionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BucketAllocatorTest {

    private static final Instant NOW = Instant.parse("2026-08-21T00:00:00Z");

    private static PointBucket bucket(long id, String expireAt, long available) {
        PointBucket bucket = PointBucket.newBucket(1L, LocalDate.parse("2026-08-01"),
                Instant.parse(expireAt), NOW);
        bucket.setId(id);
        bucket.credit(available);
        return bucket;
    }

    @Test
    @DisplayName("FEFO：最早过期的桶先被消耗")
    void allocatesEarliestExpiringFirst() {
        List<PointBucket> buckets = List.of(
                bucket(1, "2026-12-31T23:59:59Z", 100),
                bucket(2, "2026-09-30T23:59:59Z", 50),
                bucket(3, "2026-10-31T23:59:59Z", 80));

        List<Allocation> result = BucketAllocator.allocateFromAvailable(buckets, 120);

        assertThat(result).containsExactly(
                new Allocation(2, 50),
                new Allocation(3, 70));
    }

    @Test
    @DisplayName("FEFO：到期时刻相同时按创建时间再按 ID，保证顺序完全确定")
    void breaksTiesDeterministically() {
        PointBucket later = bucket(9, "2026-09-30T23:59:59Z", 10);
        later.setCreatedAt(NOW.plusSeconds(10));
        PointBucket earlier = bucket(8, "2026-09-30T23:59:59Z", 10);
        earlier.setCreatedAt(NOW);

        List<Allocation> result = BucketAllocator.allocateFromAvailable(List.of(later, earlier), 15);

        assertThat(result).containsExactly(new Allocation(8, 10), new Allocation(9, 5));
    }

    @Test
    @DisplayName("余额不足时整笔拒绝，不做部分扣减")
    void rejectsWholeRequestWhenInsufficient() {
        List<PointBucket> buckets = List.of(bucket(1, "2026-12-31T23:59:59Z", 30));

        assertThatThrownBy(() -> BucketAllocator.allocateFromAvailable(buckets, 100))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);
                    assertThat(biz.getDetails()).containsEntry("shortage", 70L);
                });
    }

    @Test
    @DisplayName("比例分摊：向下取整后用余数补足，总额精确等于冲正金额")
    void proportionalAllocationIsExact() {
        List<Allocation> original = List.of(
                new Allocation(1, 33),
                new Allocation(2, 33),
                new Allocation(3, 34));

        List<Allocation> result = BucketAllocator.allocateProportional(original, Map.of(), 50);

        assertThat(result.stream().mapToLong(Allocation::amount).sum()).isEqualTo(50);
    }

    @Test
    @DisplayName("比例分摊：单桶已退满时份额顺延给其他桶，不会超过原扣额")
    void proportionalRespectsPerBucketCap() {
        List<Allocation> original = List.of(
                new Allocation(1, 60),
                new Allocation(2, 40));
        // 1 号桶此前已被退回 55，只剩 5 的额度
        Map<Long, Long> alreadyReverted = Map.of(1L, 55L);

        List<Allocation> result = BucketAllocator.allocateProportional(original, alreadyReverted, 45);

        assertThat(result).containsExactlyInAnyOrder(
                new Allocation(1, 5),
                new Allocation(2, 40));
    }

    @Test
    @DisplayName("比例分摊：超过可冲正上限时拒绝并给出上限")
    void proportionalRejectsWhenExceedingCap() {
        List<Allocation> original = List.of(new Allocation(1, 100));
        Map<Long, Long> alreadyReverted = Map.of(1L, 90L);

        assertThatThrownBy(() -> BucketAllocator.allocateProportional(original, alreadyReverted, 20))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getDetails())
                        .containsEntry("reversibleAmount", 10L));
    }

    @Test
    @DisplayName("按序分摊：沿用冻结时的桶顺序，不重新排序")
    void inOrderAllocationKeepsGivenSequence() {
        List<Allocation> capacities = List.of(
                new Allocation(7, 30),
                new Allocation(3, 30));

        List<Allocation> result = BucketAllocator.allocateInOrder(capacities, 40);

        assertThat(result).containsExactly(new Allocation(7, 30), new Allocation(3, 10));
    }

    @Test
    @DisplayName("零和负数金额一律拒绝")
    void rejectsNonPositiveAmount() {
        List<PointBucket> buckets = List.of(bucket(1, "2026-12-31T23:59:59Z", 100));

        assertThatThrownBy(() -> BucketAllocator.allocateFromAvailable(buckets, 0))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> BucketAllocator.allocateFromAvailable(buckets, -5))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("跳过零余额的桶，不产生金额为 0 的分摊记录")
    void skipsEmptyBuckets() {
        PointBucket empty = bucket(1, "2026-09-30T23:59:59Z", 10);
        empty.debit(10);

        List<Allocation> result = BucketAllocator.allocateFromAvailable(
                List.of(empty, bucket(2, "2026-12-31T23:59:59Z", 100)), 50);

        assertThat(result).containsExactly(new Allocation(2, 50));
    }

    @Test
    @DisplayName("空桶列表时按余额不足拒绝，缺口等于需求全额")
    void emptyBucketListIsInsufficient() {
        assertThatThrownBy(() -> BucketAllocator.allocateFromAvailable(List.of(), 100))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getDetails())
                        .containsEntry("shortage", 100L)
                        .containsEntry("availableBalance", 0L));
    }

    @Test
    @DisplayName("需求被前面的桶恰好满足时，后面的桶不再被访问")
    void stopsOnceDemandIsMet() {
        List<Allocation> result = BucketAllocator.allocateFromAvailable(List.of(
                bucket(1, "2026-09-30T23:59:59Z", 100),
                bucket(2, "2026-12-31T23:59:59Z", 100)), 100);

        assertThat(result).containsExactly(new Allocation(1, 100));
    }

    /**
     * 桶在同一个事务里可能刚被创建、还没拿到 ID 和创建时间。
     * 排序器对此要容忍并给出确定的位置（排最后），否则一次 NPE 会让整笔记账失败，
     * 而失败原因跟业务毫无关系。
     */
    @Test
    @DisplayName("FEFO 排序容忍尚未落库的桶：id 与 createdAt 为空时排在最后")
    void comparatorToleratesUnsavedBuckets() {
        PointBucket saved = bucket(1, "2026-09-30T23:59:59Z", 50);
        PointBucket unsaved = PointBucket.newBucket(1L, LocalDate.parse("2026-08-01"),
                Instant.parse("2026-09-30T23:59:59Z"), null);

        List<PointBucket> sorted = new java.util.ArrayList<>(List.of(unsaved, saved));
        sorted.sort(BucketAllocator.fefoComparator());

        assertThat(sorted).containsExactly(saved, unsaved);
    }

    @Test
    @DisplayName("按序分摊：需求为 0 或负数时拒绝")
    void inOrderRejectsNonPositiveNeed() {
        List<Allocation> capacities = List.of(new Allocation(7, 30));

        assertThatThrownBy(() -> BucketAllocator.allocateInOrder(capacities, 0))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.AMOUNT_INVALID);
    }

    @Test
    @DisplayName("按序分摊：恰好用完前几个桶后立即停止")
    void inOrderStopsWhenSatisfied() {
        List<Allocation> result = BucketAllocator.allocateInOrder(List.of(
                new Allocation(7, 30),
                new Allocation(3, 30)), 30);

        assertThat(result).containsExactly(new Allocation(7, 30));
    }

    /**
     * 冻结明细的合计小于要结算的金额，只可能是明细写错或被外部改过。
     * 这不是业务错误而是数据已经不自洽，所以抛断言异常而不是 BizException——
     * 后者会被幂等层固化成「确定性失败」，把一个数据缺陷永久钉在那个幂等键上。
     */
    @Test
    @DisplayName("按序分摊：容量不足说明冻结明细与冻结额不一致，按代码缺陷处理")
    void inOrderShortageIsADefect() {
        List<Allocation> capacities = List.of(new Allocation(7, 30));

        assertThatThrownBy(() -> BucketAllocator.allocateInOrder(capacities, 50))
                .isInstanceOf(LedgerAssertionException.class);
    }

    @Test
    @DisplayName("比例分摊：冲正额为 0 时拒绝")
    void proportionalRejectsZeroAmount() {
        assertThatThrownBy(() -> BucketAllocator.allocateProportional(
                List.of(new Allocation(1, 100)), Map.of(), 0))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.AMOUNT_INVALID);
    }

    @Test
    @DisplayName("比例分摊：原明细合计为 0 属于数据缺陷")
    void proportionalRejectsEmptyOriginal() {
        assertThatThrownBy(() -> BucketAllocator.allocateProportional(List.of(), Map.of(), 10))
                .isInstanceOf(LedgerAssertionException.class);
    }

    @Test
    @DisplayName("比例分摊：某桶累计冲正已超过原扣额时立即暴露，而不是继续算出一个更错的结果")
    void proportionalDetectsOverReversedBucket() {
        assertThatThrownBy(() -> BucketAllocator.allocateProportional(
                List.of(new Allocation(1, 100)), Map.of(1L, 120L), 10))
                .isInstanceOf(LedgerAssertionException.class);
    }

    @Test
    @DisplayName("全额冲正时各桶恰好按原明细退回")
    void fullReversalMatchesOriginalEntries() {
        List<Allocation> original = List.of(new Allocation(1, 120), new Allocation(2, 180));

        List<Allocation> result = BucketAllocator.allocateProportional(original, Map.of(), 300);

        assertThat(result).containsExactly(new Allocation(1, 120), new Allocation(2, 180));
    }

    @Test
    @DisplayName("配平校验：分摊之和与预期不符时抛断言异常")
    void assertBalancedDetectsMismatch() {
        assertThatThrownBy(() -> BucketAllocator.assertBalanced(
                List.of(new Allocation(1, 50)), 100))
                .isInstanceOf(LedgerAssertionException.class);
    }

    @Test
    @DisplayName("分摊金额恒为正数，零值在构造时就被挡住")
    void allocationRejectsNonPositiveAmount() {
        assertThatThrownBy(() -> new Allocation(1, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("usableAt 只挑出仍可用的桶，并按 FEFO 排好序")
    void usableAtFiltersAndSorts() {
        PointBucket expired = bucket(1, "2026-08-01T00:00:00Z", 100);
        PointBucket active = bucket(2, "2026-12-31T23:59:59Z", 100);

        assertThat(BucketAllocator.usableAt(List.of(expired, active), NOW))
                .extracting(PointBucket::getId)
                .containsExactly(2L);
    }
}
