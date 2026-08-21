package com.lys.points.activity;

import com.lys.points.account.AccountService;
import com.lys.points.account.PointTransaction;
import com.lys.points.account.TransactionType;
import com.lys.points.activity.dto.ActivityResponse;
import com.lys.points.activity.dto.ClaimResult;
import com.lys.points.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ActivityService {

    private final ActivityRepository activityRepository;
    private final UserActivityLogRepository logRepository;
    private final AccountService accountService;

    @Transactional(readOnly = true)
    public List<ActivityResponse> listActiveForUser(Long userId) {
        return activityRepository.findByActiveTrueOrderByIdAsc().stream()
                .map(a -> ActivityResponse.of(a, isClaimable(userId, a)))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ActivityResponse> listActivePublic() {
        return activityRepository.findByActiveTrueOrderByIdAsc().stream()
                .map(a -> ActivityResponse.of(a, null))
                .toList();
    }

    /**
     * 用户参与活动领取积分。通过唯一约束 + 事务保证领取周期不被突破（防并发重复领取）。
     */
    @Transactional
    public ClaimResult claim(Long userId, String activityCode) {
        Activity activity = activityRepository.findByCode(activityCode)
                .orElseThrow(() -> BusinessException.notFound("活动不存在: " + activityCode));

        validateActiveWindow(activity);

        String bucket = resolveBucket(activity.getRewardCycle());

        if (activity.getRewardCycle() != RewardCycle.UNLIMITED
                && logRepository.existsByUserIdAndActivityIdAndDayBucket(userId, activity.getId(), bucket)) {
            throw BusinessException.conflict(cycleMessage(activity.getRewardCycle()));
        }

        UserActivityLog log = UserActivityLog.builder()
                .userId(userId)
                .activityId(activity.getId())
                .dayBucket(bucket)
                .rewardPoints(activity.getRewardPoints())
                .build();
        try {
            logRepository.saveAndFlush(log);
        } catch (DataIntegrityViolationException ex) {
            throw BusinessException.conflict(cycleMessage(activity.getRewardCycle()));
        }

        PointTransaction tx = accountService.earn(
                userId,
                activity.getRewardPoints(),
                TransactionType.EARN_ACTIVITY,
                "活动奖励: " + activity.getName(),
                "ACTIVITY",
                activity.getId()
        );

        return new ClaimResult(activity.getCode(), activity.getName(),
                activity.getRewardPoints(), tx.getBalanceAfter());
    }

    private Boolean isClaimable(Long userId, Activity activity) {
        if (!withinWindow(activity)) {
            return false;
        }
        if (activity.getRewardCycle() == RewardCycle.UNLIMITED) {
            return true;
        }
        String bucket = resolveBucket(activity.getRewardCycle());
        return !logRepository.existsByUserIdAndActivityIdAndDayBucket(userId, activity.getId(), bucket);
    }

    private void validateActiveWindow(Activity activity) {
        if (!activity.isActive()) {
            throw new BusinessException("活动未开放");
        }
        if (!withinWindow(activity)) {
            throw new BusinessException("活动不在有效时间内");
        }
    }

    private boolean withinWindow(Activity activity) {
        Instant now = Instant.now();
        if (activity.getStartAt() != null && now.isBefore(activity.getStartAt())) {
            return false;
        }
        return activity.getEndAt() == null || !now.isAfter(activity.getEndAt());
    }

    private String resolveBucket(RewardCycle cycle) {
        return switch (cycle) {
            case ONCE -> "ONCE";
            case DAILY -> LocalDate.now(ZoneOffset.UTC).toString();
            case UNLIMITED -> "U-" + System.nanoTime();
        };
    }

    private String cycleMessage(RewardCycle cycle) {
        return switch (cycle) {
            case ONCE -> "该活动每人仅可领取一次";
            case DAILY -> "今日已领取，请明天再来";
            case UNLIMITED -> "领取失败，请重试";
        };
    }
}
