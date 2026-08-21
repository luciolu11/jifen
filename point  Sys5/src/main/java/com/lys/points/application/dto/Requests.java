package com.lys.points.application.dto;

import com.lys.points.domain.bucket.ExpireStrategy;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/**
 * OpenAPI 请求体。
 * <p>
 * 刻意不包含 appId：接入方身份一律取自签名，而不是请求参数。
 * 否则持有 A 的密钥就能通过改参数操作 B 的账户，等于没有隔离。
 */
public final class Requests {

    private Requests() {
    }

    public record Earn(
            @NotBlank @Size(max = 64) String userId,
            @Size(max = 32) String pointType,
            @NotNull @Min(1) Long amount,
            ExpireStrategy expireStrategy,
            @Min(1) @Max(3650) Integer expireDays,
            Instant expireAt,
            @Size(max = 32) String bizType,
            @Size(max = 64) String bizNo,
            @Size(max = 255) String remark
    ) {
    }

    public record Consume(
            @NotBlank @Size(max = 64) String userId,
            @Size(max = 32) String pointType,
            @NotNull @Min(1) Long amount,
            @Size(max = 32) String bizType,
            @Size(max = 64) String bizNo,
            @Size(max = 255) String remark
    ) {
    }

    public record Freeze(
            @NotBlank @Size(max = 64) String userId,
            @Size(max = 32) String pointType,
            @NotNull @Min(1) Long amount,
            @NotBlank @Size(max = 32) String bizType,
            @NotBlank @Size(max = 64) String bizNo,
            @Min(0) @Max(10080) Integer timeoutMinutes,
            @Size(max = 255) String remark
    ) {
    }

    public record ConfirmFreeze(
            @NotBlank @Size(max = 32) String freezeNo,
            @NotNull @Min(0) Long confirmAmount,
            @Size(max = 255) String remark
    ) {
    }

    public record ReleaseFreeze(
            @NotBlank @Size(max = 32) String freezeNo,
            @Size(max = 255) String remark
    ) {
    }

    public record Reversal(
            @NotBlank @Size(max = 32) String originalTxnNo,
            @Min(1) Long amount,
            @NotBlank @Size(max = 32) String reason,
            @Size(max = 255) String remark
    ) {
    }

    public record BatchEarnItem(
            @NotBlank @Size(max = 64) String userId,
            @NotNull @Min(1) Long amount,
            @NotBlank @Size(max = 64) String subKey
    ) {
    }

    public record AdminAdjust(
            @NotBlank @Size(max = 32) String appId,
            @NotBlank @Size(max = 64) String userId,
            @Size(max = 32) String pointType,
            @NotBlank String direction,
            @NotNull @Min(1) Long amount,
            ExpireStrategy expireStrategy,
            @Min(1) @Max(3650) Integer expireDays,
            Instant expireAt,
            @NotBlank String reason,
            @NotBlank @Size(max = 500) String remark,
            String confirmToken
    ) {
    }

    public record AdminLogin(
            @NotBlank String username,
            @NotBlank String password
    ) {
    }

    public record HandleDiff(
            @NotBlank String handleStatus,
            @Size(max = 500) String remark
    ) {
    }
}
