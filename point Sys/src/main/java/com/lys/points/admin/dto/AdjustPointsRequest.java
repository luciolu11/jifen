package com.lys.points.admin.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record AdjustPointsRequest(
        @NotNull(message = "用户 ID 不能为空")
        Long userId,

        @NotNull(message = "调整数量不能为空")
        Long delta,

        @Size(max = 200, message = "原因过长")
        String reason,

        /** 可选幂等键：同一 requestId 重复提交只生效一次。前端可传 UUID。 */
        @Size(max = 80, message = "requestId 过长")
        String requestId
) {
}
