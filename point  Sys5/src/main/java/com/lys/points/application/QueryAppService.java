package com.lys.points.application;

import com.lys.points.application.dto.Responses;
import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.bucket.PointBucket;
import com.lys.points.domain.repository.AccountRepository;
import com.lys.points.domain.repository.BucketRepository;
import com.lys.points.domain.repository.TransactionRepository;
import com.lys.points.domain.transaction.PointTransaction;
import com.lys.points.infrastructure.persistence.mapper.TransactionMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;

@Service
public class QueryAppService {

    private static final int MAX_PAGE_SIZE = 100;

    private final AccountRepository accountRepository;
    private final BucketRepository bucketRepository;
    private final TransactionRepository transactionRepository;
    private final TransactionMapper transactionMapper;
    private final Clock clock;

    public QueryAppService(AccountRepository accountRepository, BucketRepository bucketRepository,
                           TransactionRepository transactionRepository,
                           TransactionMapper transactionMapper, Clock clock) {
        this.accountRepository = accountRepository;
        this.bucketRepository = bucketRepository;
        this.transactionRepository = transactionRepository;
        this.transactionMapper = transactionMapper;
        this.clock = clock;
    }

    /**
     * 查询余额。
     * <p>
     * 账户不存在时返回全零而不是 404：上游展示积分时不应该关心「是否已开户」这种实现细节，
     * 让它为此写一段 404 兜底逻辑是把内部模型泄漏给了调用方。
     */
    public Responses.Balance balance(String appId, String userId, String pointType) {
        String type = PointsAppService.pointType(pointType);
        return accountRepository.find(appId, userId, type)
                .map(Responses.Balance::from)
                .orElseGet(() -> new Responses.Balance(userId, type, 0, 0, 0, 0, 0, 0, "NORMAL"));
    }

    public List<Responses.Bucket> buckets(String appId, String userId, String pointType,
                                          boolean includeExpired) {
        PointAccount account = requireAccount(appId, userId, pointType);
        return bucketRepository.listByAccount(account.getId(), includeExpired).stream()
                .map(Responses.Bucket::from)
                .toList();
    }

    /** 即将过期的额度，供上游做过期提醒。 */
    public Responses.ExpiringPoints expiring(String appId, String userId, String pointType, int days) {
        PointAccount account = requireAccount(appId, userId, pointType);
        Instant now = clock.instant();
        Instant until = now.plus(days, ChronoUnit.DAYS);
        List<PointBucket> buckets = bucketRepository.listExpiringSoon(account.getId(), now, until);
        long total = buckets.stream().mapToLong(PointBucket::getAvailableAmount).sum();
        return new Responses.ExpiringPoints(total, buckets.stream().map(Responses.Bucket::from).toList());
    }

    public Responses.Page<Responses.TxnDetail> transactions(String appId, String userId,
                                                            String pointType, List<String> types,
                                                            Instant startTime, Instant endTime,
                                                            String cursor, int size) {
        PointAccount account = requireAccount(appId, userId, pointType);
        int limit = Math.min(size <= 0 ? 20 : size, MAX_PAGE_SIZE);

        Cursor decoded = Cursor.decode(cursor);
        List<PointTransaction> rows = transactionMapper.selectPageByCursor(account.getId(), types,
                startTime, endTime, decoded == null ? null : decoded.createdAt(),
                decoded == null ? null : decoded.id(), limit + 1);

        boolean hasMore = rows.size() > limit;
        List<PointTransaction> page = hasMore ? rows.subList(0, limit) : rows;
        String next = hasMore
                ? new Cursor(page.get(page.size() - 1).getCreatedAt(),
                             page.get(page.size() - 1).getId()).encode()
                : null;
        return new Responses.Page<>(page.stream().map(Responses.TxnDetail::from).toList(), next, hasMore);
    }

    public Responses.TxnDetail transaction(String appId, String txnNo) {
        return Responses.TxnDetail.from(requireTxn(appId, txnNo));
    }

    /**
     * 流水的桶明细。开放给接入方，是为了让「为什么这笔只退回了 60 分」这类问题
     * 在他们自己的客服系统里就能查清，而不必每次都找积分系统排查。
     */
    public List<Responses.Entry> entries(String appId, String txnNo) {
        PointTransaction txn = requireTxn(appId, txnNo);
        return transactionRepository.findEntries(txn.getId()).stream()
                .map(Responses.Entry::from)
                .toList();
    }

    private PointTransaction requireTxn(String appId, String txnNo) {
        return transactionRepository.findByNo(appId, txnNo)
                .orElseThrow(() -> new BizException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private PointAccount requireAccount(String appId, String userId, String pointType) {
        return accountRepository.find(appId, userId, PointsAppService.pointType(pointType))
                .orElseThrow(() -> new BizException(ErrorCode.ACCOUNT_NOT_FOUND));
    }

    /** 游标只是把排序键编码后传回，不含任何敏感信息，也不需要服务端保存状态。 */
    private record Cursor(Instant createdAt, Long id) {

        String encode() {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    (createdAt.toEpochMilli() + ":" + id).getBytes(StandardCharsets.UTF_8));
        }

        static Cursor decode(String value) {
            if (value == null || value.isBlank()) {
                return null;
            }
            try {
                String raw = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
                String[] parts = raw.split(":");
                return new Cursor(Instant.ofEpochMilli(Long.parseLong(parts[0])), Long.parseLong(parts[1]));
            } catch (RuntimeException e) {
                throw new BizException(ErrorCode.INVALID_PARAMETER, "分页游标非法");
            }
        }
    }
}
