package com.lys.points.account;

import com.lys.points.account.dto.AccountResponse;
import com.lys.points.account.dto.BucketResponse;
import com.lys.points.account.dto.TransactionResponse;
import com.lys.points.common.ApiResponse;
import com.lys.points.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/account")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;

    @GetMapping
    public ApiResponse<AccountResponse> myAccount() {
        return ApiResponse.ok(AccountResponse.of(accountService.getAccount(SecurityUtils.currentUserId())));
    }

    @GetMapping("/transactions")
    public ApiResponse<Page<TransactionResponse>> myTransactions(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        Page<TransactionResponse> result = accountService
                .listTransactions(SecurityUtils.currentUserId(), PageRequest.of(Math.max(page, 0), safeSize))
                .map(TransactionResponse::of);
        return ApiResponse.ok(result);
    }

    /** 我的积分桶（按获取日归集，含剩余与过期时间）。查询前先结算到期桶，保证数据准确。 */
    @GetMapping("/buckets")
    public ApiResponse<List<BucketResponse>> myBuckets() {
        Long userId = SecurityUtils.currentUserId();
        accountService.expireUser(userId);
        List<BucketResponse> buckets = accountService.getActiveBuckets(userId).stream()
                .map(BucketResponse::of)
                .toList();
        return ApiResponse.ok(buckets);
    }
}
