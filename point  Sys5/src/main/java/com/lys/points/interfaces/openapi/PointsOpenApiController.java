package com.lys.points.interfaces.openapi;

import com.lys.points.application.PointsAppService;
import com.lys.points.application.QueryAppService;
import com.lys.points.application.ReversalAppService;
import com.lys.points.application.dto.Requests;
import com.lys.points.application.dto.Responses;
import com.lys.points.common.ApiResponse;
import com.lys.points.interfaces.security.AppContextHolder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/openapi/v1/points")
@Tag(name = "积分开放接口")
public class PointsOpenApiController {

    private final PointsAppService pointsAppService;
    private final ReversalAppService reversalAppService;
    private final QueryAppService queryAppService;

    public PointsOpenApiController(PointsAppService pointsAppService,
                                   ReversalAppService reversalAppService,
                                   QueryAppService queryAppService) {
        this.pointsAppService = pointsAppService;
        this.reversalAppService = reversalAppService;
        this.queryAppService = queryAppService;
    }

    @PostMapping("/earn")
    @Operation(summary = "发放积分")
    public ApiResponse<Responses.Txn> earn(
            @RequestHeader("X-Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody Requests.Earn request) {
        // appId 取自签名而非请求参数，避免持有 A 的密钥去操作 B 的账户
        return ApiResponse.ok(pointsAppService.earn(AppContextHolder.require(), request, idempotencyKey));
    }

    @PostMapping("/consume")
    @Operation(summary = "扣减积分")
    public ApiResponse<Responses.Txn> consume(
            @RequestHeader("X-Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody Requests.Consume request) {
        return ApiResponse.ok(pointsAppService.consume(AppContextHolder.require(), request, idempotencyKey));
    }

    @PostMapping("/reversal")
    @Operation(summary = "冲正（全额或部分）")
    public ApiResponse<Responses.Txn> reverse(
            @RequestHeader("X-Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody Requests.Reversal request) {
        return ApiResponse.ok(reversalAppService.reverse(AppContextHolder.require(), request, idempotencyKey));
    }

    @GetMapping("/balance")
    @Operation(summary = "查询余额")
    public ApiResponse<Responses.Balance> balance(@RequestParam String userId,
                                                  @RequestParam(required = false) String pointType) {
        return ApiResponse.ok(queryAppService.balance(AppContextHolder.require(), userId, pointType));
    }

    @GetMapping("/buckets")
    @Operation(summary = "查询积分桶明细")
    public ApiResponse<List<Responses.Bucket>> buckets(
            @RequestParam String userId,
            @RequestParam(required = false) String pointType,
            @RequestParam(defaultValue = "false") boolean includeExpired) {
        return ApiResponse.ok(queryAppService.buckets(
                AppContextHolder.require(), userId, pointType, includeExpired));
    }

    @GetMapping("/expiring")
    @Operation(summary = "查询即将过期的积分")
    public ApiResponse<Responses.ExpiringPoints> expiring(
            @RequestParam String userId,
            @RequestParam(required = false) String pointType,
            @RequestParam(defaultValue = "30") int days) {
        return ApiResponse.ok(queryAppService.expiring(
                AppContextHolder.require(), userId, pointType, days));
    }

    @GetMapping("/transactions")
    @Operation(summary = "查询流水（游标分页）")
    public ApiResponse<Responses.Page<Responses.TxnDetail>> transactions(
            @RequestParam String userId,
            @RequestParam(required = false) String pointType,
            @RequestParam(required = false) List<String> txnTypes,
            @RequestParam(required = false) Instant startTime,
            @RequestParam(required = false) Instant endTime,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(queryAppService.transactions(AppContextHolder.require(), userId,
                pointType, txnTypes, startTime, endTime, cursor, size));
    }

    @GetMapping("/transactions/{txnNo}")
    @Operation(summary = "查询单笔流水")
    public ApiResponse<Responses.TxnDetail> transaction(
            @org.springframework.web.bind.annotation.PathVariable String txnNo) {
        return ApiResponse.ok(queryAppService.transaction(AppContextHolder.require(), txnNo));
    }

    @GetMapping("/transactions/{txnNo}/entries")
    @Operation(summary = "查询流水的积分桶明细")
    public ApiResponse<List<Responses.Entry>> entries(
            @org.springframework.web.bind.annotation.PathVariable String txnNo) {
        return ApiResponse.ok(queryAppService.entries(AppContextHolder.require(), txnNo));
    }
}
