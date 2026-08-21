package com.lys.points.shop.dto;

import com.lys.points.shop.Product;

public record ProductResponse(
        Long id,
        String name,
        String description,
        String imageUrl,
        long price,
        int stock,
        boolean active
) {
    public static ProductResponse of(Product p) {
        return new ProductResponse(p.getId(), p.getName(), p.getDescription(),
                p.getImageUrl(), p.getPrice(), p.getStock(), p.isActive());
    }
}
