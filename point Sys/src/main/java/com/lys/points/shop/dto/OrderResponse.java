package com.lys.points.shop.dto;

import com.lys.points.shop.Order;

import java.time.Instant;

public record OrderResponse(
        Long id,
        Long productId,
        String productName,
        long unitPrice,
        int quantity,
        long totalPoints,
        Instant createdAt
) {
    public static OrderResponse of(Order o) {
        return new OrderResponse(o.getId(), o.getProductId(), o.getProductName(),
                o.getUnitPrice(), o.getQuantity(), o.getTotalPoints(), o.getCreatedAt());
    }
}
