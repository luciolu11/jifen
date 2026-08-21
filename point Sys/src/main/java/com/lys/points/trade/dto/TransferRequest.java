package com.lys.points.trade.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record TransferRequest(
        @NotBlank(message = "收款人用户名不能为空")
        String toUsername,

        @NotNull(message = "转账积分不能为空")
        @Min(value = 1, message = "转账积分必须大于 0")
        Long amount,

        @Size(max = 200, message = "备注过长")
        String note
) {
}
