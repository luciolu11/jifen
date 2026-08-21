package com.lys.points.shop;

import com.lys.points.account.AccountService;
import com.lys.points.account.TransactionType;
import com.lys.points.common.exception.BusinessException;
import com.lys.points.shop.dto.OrderResponse;
import com.lys.points.shop.dto.ProductResponse;
import com.lys.points.shop.dto.RedeemRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ShopService {

    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final AccountService accountService;

    @Transactional(readOnly = true)
    public List<ProductResponse> listActiveProducts() {
        return productRepository.findByActiveTrueOrderByIdAsc().stream()
                .map(ProductResponse::of)
                .toList();
    }

    @Transactional(readOnly = true)
    public Page<OrderResponse> listMyOrders(Long userId, Pageable pageable) {
        return orderRepository.findByUserIdOrderByCreatedAtDesc(userId, pageable)
                .map(OrderResponse::of);
    }

    /**
     * 兑换商品：锁定商品行校验并扣减库存，再扣减用户积分，最后生成订单。
     * 全流程处于同一事务，保证库存、积分、订单一致。
     */
    @Transactional
    public OrderResponse redeem(Long userId, RedeemRequest request) {
        Product product = productRepository.findByIdForUpdate(request.productId())
                .orElseThrow(() -> BusinessException.notFound("商品不存在"));

        if (!product.isActive()) {
            throw new BusinessException("商品已下架");
        }
        int quantity = request.quantity();
        if (product.getStock() < quantity) {
            throw new BusinessException("库存不足，剩余 " + product.getStock());
        }

        long total = Math.multiplyExact(product.getPrice(), (long) quantity);

        product.setStock(product.getStock() - quantity);
        productRepository.save(product);

        accountService.spend(userId, total, TransactionType.SHOP_REDEEM,
                "兑换商品: " + product.getName() + " x" + quantity, "PRODUCT", product.getId());

        Order order = Order.builder()
                .userId(userId)
                .productId(product.getId())
                .productName(product.getName())
                .unitPrice(product.getPrice())
                .quantity(quantity)
                .totalPoints(total)
                .build();
        order = orderRepository.save(order);

        return OrderResponse.of(order);
    }
}
