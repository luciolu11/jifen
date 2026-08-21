package com.lys.points.admin.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record ProductUpsertRequest(
        @NotBlank(message = "商品名称不能为空")
        String name,

        String description,

        String imageUrl,

        @NotNull(message = "价格不能为空")
        @Min(value = 1, message = "价格必须大于 0")
        Long price,

        @NotNull(message = "库存不能为空")
        @Min(value = 0, message = "库存不能为负")
        Integer stock,

        Boolean active
) {
}
