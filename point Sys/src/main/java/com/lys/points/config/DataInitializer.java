package com.lys.points.config;

import com.lys.points.account.AccountService;
import com.lys.points.activity.Activity;
import com.lys.points.activity.ActivityRepository;
import com.lys.points.activity.ActivityType;
import com.lys.points.activity.RewardCycle;
import com.lys.points.shop.Product;
import com.lys.points.shop.ProductRepository;
import com.lys.points.user.Role;
import com.lys.points.user.User;
import com.lys.points.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 首次启动时初始化管理员账号、示例活动与示例商品。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    private final UserRepository userRepository;
    private final AccountService accountService;
    private final ActivityRepository activityRepository;
    private final ProductRepository productRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${app.admin.username}")
    private String adminUsername;

    @Value("${app.admin.password}")
    private String adminPassword;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        seedAdmin();
        seedActivities();
        seedProducts();
    }

    private void seedAdmin() {
        if (userRepository.existsByUsername(adminUsername)) {
            return;
        }
        User admin = User.builder()
                .username(adminUsername)
                .password(passwordEncoder.encode(adminPassword))
                .nickname("系统管理员")
                .role(Role.ADMIN)
                .enabled(true)
                .build();
        admin = userRepository.save(admin);
        accountService.createAccountIfAbsent(admin.getId());
        log.info("已创建默认管理员账号: {} / {}", adminUsername, adminPassword);
    }

    private void seedActivities() {
        if (activityRepository.count() > 0) {
            return;
        }
        List<Activity> activities = List.of(
                Activity.builder()
                        .code("DAILY_SIGN_IN")
                        .name("每日签到")
                        .description("每天签到一次即可获得积分")
                        .type(ActivityType.SIGN_IN)
                        .rewardCycle(RewardCycle.DAILY)
                        .rewardPoints(10)
                        .active(true)
                        .build(),
                Activity.builder()
                        .code("COMPLETE_PROFILE")
                        .name("完善个人资料")
                        .description("首次完善资料奖励，一次性")
                        .type(ActivityType.TASK)
                        .rewardCycle(RewardCycle.ONCE)
                        .rewardPoints(50)
                        .active(true)
                        .build(),
                Activity.builder()
                        .code("SHARE_APP")
                        .name("分享应用")
                        .description("每次分享都可获得积分（不限次数，演示用）")
                        .type(ActivityType.TASK)
                        .rewardCycle(RewardCycle.UNLIMITED)
                        .rewardPoints(5)
                        .active(true)
                        .build(),
                Activity.builder()
                        .code("NEWCOMER_BONUS")
                        .name("新人有礼")
                        .description("新用户专享大礼包，一次性")
                        .type(ActivityType.EVENT)
                        .rewardCycle(RewardCycle.ONCE)
                        .rewardPoints(100)
                        .active(true)
                        .build()
        );
        activityRepository.saveAll(activities);
        log.info("已初始化 {} 个示例活动", activities.size());
    }

    private void seedProducts() {
        if (productRepository.count() > 0) {
            return;
        }
        List<Product> products = List.of(
                Product.builder()
                        .name("定制马克杯")
                        .description("印有 Logo 的陶瓷马克杯")
                        .price(200).stock(50).active(true).build(),
                Product.builder()
                        .name("帆布环保袋")
                        .description("加厚帆布，简约百搭")
                        .price(120).stock(100).active(true).build(),
                Product.builder()
                        .name("蓝牙耳机")
                        .description("入门级真无线蓝牙耳机")
                        .price(1500).stock(20).active(true).build(),
                Product.builder()
                        .name("10 元代金券")
                        .description("平台通用抵扣券")
                        .price(500).stock(999).active(true).build()
        );
        productRepository.saveAll(products);
        log.info("已初始化 {} 个示例商品", products.size());
    }
}
