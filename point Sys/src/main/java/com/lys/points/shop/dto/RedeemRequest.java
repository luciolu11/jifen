package com.lys.points.shop.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record RedeemRequest(
        @NotNull(message = "商品 ID 不能为空")
        Long productId,

        @NotNull(message = "兑换数量不能为空")
        @Min(value = 1, message = "兑换数量至少为 1")
        Integer quantity
) {
}
