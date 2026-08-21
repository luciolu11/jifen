package com.lys.points.interfaces.openapi;

import com.lys.points.application.FreezeAppService;
import com.lys.points.application.dto.Requests;
import com.lys.points.application.dto.Responses;
import com.lys.points.common.ApiResponse;
import com.lys.points.interfaces.security.AppContextHolder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/openapi/v1/freeze")
@Tag(name = "积分冻结接口")
public class FreezeOpenApiController {

    private final FreezeAppService freezeAppService;

    public FreezeOpenApiController(FreezeAppService freezeAppService) {
        this.freezeAppService = freezeAppService;
    }

    @PostMapping
    @Operation(summary = "冻结积分（下单预占）")
    public ApiResponse<Responses.Freeze> freeze(
            @RequestHeader("X-Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody Requests.Freeze request) {
        return ApiResponse.ok(freezeAppService.freeze(AppContextHolder.require(), request, idempotencyKey));
    }

    @PostMapping("/confirm")
    @Operation(summary = "确认扣减（支付成功）")
    public ApiResponse<Responses.FreezeSettled> confirm(
            @RequestHeader("X-Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody Requests.ConfirmFreeze request) {
        return ApiResponse.ok(freezeAppService.confirm(AppContextHolder.require(), request, idempotencyKey));
    }

    @PostMapping("/release")
    @Operation(summary = "释放冻结（下单取消）")
    public ApiResponse<Responses.FreezeSettled> release(
            @RequestHeader("X-Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody Requests.ReleaseFreeze request) {
        return ApiResponse.ok(freezeAppService.release(AppContextHolder.require(), request, idempotencyKey));
    }

    @GetMapping("/{freezeNo}")
    @Operation(summary = "查询冻结单")
    public ApiResponse<Responses.FreezeDetail> query(@PathVariable String freezeNo) {
        return ApiResponse.ok(freezeAppService.query(AppContextHolder.require(), freezeNo));
    }
}
