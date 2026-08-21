package com.lys.points.admin;

import com.lys.points.account.AccountService;
import com.lys.points.account.PointAccount;
import com.lys.points.account.PointAccountRepository;
import com.lys.points.account.PointTransaction;
import com.lys.points.activity.Activity;
import com.lys.points.activity.ActivityRepository;
import com.lys.points.activity.ActivityType;
import com.lys.points.activity.RewardCycle;
import com.lys.points.activity.dto.ActivityResponse;
import com.lys.points.admin.dto.ActivityUpsertRequest;
import com.lys.points.admin.dto.AdjustPointsRequest;
import com.lys.points.admin.dto.AdminUserResponse;
import com.lys.points.admin.dto.ProductUpsertRequest;
import com.lys.points.common.exception.BusinessException;
import com.lys.points.shop.Product;
import com.lys.points.shop.ProductRepository;
import com.lys.points.shop.dto.ProductResponse;
import com.lys.points.user.User;
import com.lys.points.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminService {

    private final UserRepository userRepository;
    private final PointAccountRepository accountRepository;
    private final AccountService accountService;
    private final ActivityRepository activityRepository;
    private final ProductRepository productRepository;

    // ---------- 用户与积分 ----------

    @Transactional(readOnly = true)
    public List<AdminUserResponse> listUsers() {
        List<User> users = userRepository.findAll();
        Map<Long, PointAccount> accounts = accountRepository.findAll().stream()
                .collect(Collectors.toMap(PointAccount::getUserId, a -> a));
        return users.stream().map(u -> {
            PointAccount acc = accounts.get(u.getId());
            long balance = acc == null ? 0 : acc.getBalance();
            long earned = acc == null ? 0 : acc.getTotalEarned();
            long spent = acc == null ? 0 : acc.getTotalSpent();
            return new AdminUserResponse(u.getId(), u.getUsername(), u.getNickname(),
                    u.getRole().name(), u.isEnabled(), balance, earned, spent, u.getCreatedAt());
        }).toList();
    }

    /**
     * 调整用户积分。注意本方法「不加」类级事务，而是把「建账户」与「调整」拆成两个独立事务，
     * 以便在并发建账户竞态（唯一约束冲突）时，通过一次重读安全恢复。幂等由 requestId 保证。
     */
    public PointTransaction adjustPoints(AdjustPointsRequest request) {
        if (!userRepository.existsById(request.userId())) {
            throw BusinessException.notFound("用户不存在");
        }
        ensureAccount(request.userId());
        String reason = request.reason() == null || request.reason().isBlank()
                ? "管理员调整" : request.reason();
        return accountService.adminAdjust(request.userId(), request.delta(), reason, request.requestId());
    }

    /**
     * 确保账户存在。并发下若创建冲突（唯一约束），说明另一个请求已建好，重读返回即可。
     */
    private void ensureAccount(Long userId) {
        try {
            accountService.createAccountIfAbsent(userId);
        } catch (DataIntegrityViolationException ex) {
            accountService.getAccount(userId);
        }
    }

    @Transactional
    public AdminUserResponse setUserEnabled(Long userId, boolean enabled) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> BusinessException.notFound("用户不存在"));
        user.setEnabled(enabled);
        userRepository.save(user);
        PointAccount acc = accountRepository.findByUserId(userId).orElse(null);
        long balance = acc == null ? 0 : acc.getBalance();
        long earned = acc == null ? 0 : acc.getTotalEarned();
        long spent = acc == null ? 0 : acc.getTotalSpent();
        return new AdminUserResponse(user.getId(), user.getUsername(), user.getNickname(),
                user.getRole().name(), user.isEnabled(), balance, earned, spent, user.getCreatedAt());
    }

    // ---------- 活动管理 ----------

    @Transactional(readOnly = true)
    public List<ActivityResponse> listAllActivities() {
        return activityRepository.findAll().stream()
                .map(a -> ActivityResponse.of(a, null))
                .toList();
    }

    @Transactional
    public ActivityResponse createActivity(ActivityUpsertRequest req) {
        if (activityRepository.existsByCode(req.code())) {
            throw BusinessException.conflict("活动编码已存在: " + req.code());
        }
        Activity activity = Activity.builder()
                .code(req.code())
                .name(req.name())
                .description(req.description())
                .type(parseType(req.type()))
                .rewardCycle(parseCycle(req.rewardCycle()))
                .rewardPoints(req.rewardPoints())
                .active(req.active() == null || req.active())
                .startAt(req.startAt())
                .endAt(req.endAt())
                .build();
        return ActivityResponse.of(activityRepository.save(activity), null);
    }

    @Transactional
    public ActivityResponse updateActivity(Long id, ActivityUpsertRequest req) {
        Activity activity = activityRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("活动不存在"));
        activityRepository.findByCode(req.code()).ifPresent(existing -> {
            if (!existing.getId().equals(id)) {
                throw BusinessException.conflict("活动编码已存在: " + req.code());
            }
        });
        activity.setCode(req.code());
        activity.setName(req.name());
        activity.setDescription(req.description());
        activity.setType(parseType(req.type()));
        activity.setRewardCycle(parseCycle(req.rewardCycle()));
        activity.setRewardPoints(req.rewardPoints());
        if (req.active() != null) {
            activity.setActive(req.active());
        }
        activity.setStartAt(req.startAt());
        activity.setEndAt(req.endAt());
        return ActivityResponse.of(activityRepository.save(activity), null);
    }

    @Transactional
    public void deleteActivity(Long id) {
        if (!activityRepository.existsById(id)) {
            throw BusinessException.notFound("活动不存在");
        }
        activityRepository.deleteById(id);
    }

    // ---------- 商品管理 ----------

    @Transactional(readOnly = true)
    public List<ProductResponse> listAllProducts() {
        return productRepository.findAll().stream()
                .map(ProductResponse::of)
                .toList();
    }

    @Transactional
    public ProductResponse createProduct(ProductUpsertRequest req) {
        Product product = Product.builder()
                .name(req.name())
                .description(req.description())
                .imageUrl(req.imageUrl())
                .price(req.price())
                .stock(req.stock())
                .active(req.active() == null || req.active())
                .build();
        return ProductResponse.of(productRepository.save(product));
    }

    @Transactional
    public ProductResponse updateProduct(Long id, ProductUpsertRequest req) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("商品不存在"));
        product.setName(req.name());
        product.setDescription(req.description());
        product.setImageUrl(req.imageUrl());
        product.setPrice(req.price());
        product.setStock(req.stock());
        if (req.active() != null) {
            product.setActive(req.active());
        }
        return ProductResponse.of(productRepository.save(product));
    }

    @Transactional
    public void deleteProduct(Long id) {
        if (!productRepository.existsById(id)) {
            throw BusinessException.notFound("商品不存在");
        }
        productRepository.deleteById(id);
    }

    private ActivityType parseType(String type) {
        try {
            return ActivityType.valueOf(type.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("非法活动类型: " + type + "（应为 SIGN_IN/TASK/EVENT）");
        }
    }

    private RewardCycle parseCycle(String cycle) {
        try {
            return RewardCycle.valueOf(cycle.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("非法领取周期: " + cycle + "（应为 ONCE/DAILY/UNLIMITED）");
        }
    }
}
