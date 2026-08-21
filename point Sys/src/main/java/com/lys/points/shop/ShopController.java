package com.lys.points.shop;

import com.lys.points.common.ApiResponse;
import com.lys.points.security.SecurityUtils;
import com.lys.points.shop.dto.OrderResponse;
import com.lys.points.shop.dto.ProductResponse;
import com.lys.points.shop.dto.RedeemRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/shop")
@RequiredArgsConstructor
public class ShopController {

    private final ShopService shopService;

    /** 商品列表（公开）。 */
    @GetMapping("/products")
    public ApiResponse<List<ProductResponse>> products() {
        return ApiResponse.ok(shopService.listActiveProducts());
    }

    /** 兑换商品（需登录）。 */
    @PostMapping("/redeem")
    public ApiResponse<OrderResponse> redeem(@Valid @RequestBody RedeemRequest request) {
        return ApiResponse.ok("兑换成功", shopService.redeem(SecurityUtils.currentUserId(), request));
    }

    /** 我的兑换订单。 */
    @GetMapping("/orders")
    public ApiResponse<Page<OrderResponse>> myOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        return ApiResponse.ok(shopService.listMyOrders(
                SecurityUtils.currentUserId(), PageRequest.of(Math.max(page, 0), safeSize)));
    }
}
