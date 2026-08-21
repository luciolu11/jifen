package com.lys.points.admin.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;

public record ActivityUpsertRequest(
        @NotBlank(message = "活动编码不能为空")
        String code,

        @NotBlank(message = "活动名称不能为空")
        String name,

        String description,

        @NotBlank(message = "活动类型不能为空（SIGN_IN/TASK/EVENT）")
        String type,

        @NotBlank(message = "领取周期不能为空（ONCE/DAILY/UNLIMITED）")
        String rewardCycle,

        @NotNull(message = "奖励积分不能为空")
        @Min(value = 1, message = "奖励积分必须大于 0")
        Long rewardPoints,

        Boolean active,

        Instant startAt,

        Instant endAt
) {
}
