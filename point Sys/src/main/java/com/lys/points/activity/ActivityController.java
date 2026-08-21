package com.lys.points.activity;

import com.lys.points.activity.dto.ActivityResponse;
import com.lys.points.activity.dto.ClaimResult;
import com.lys.points.common.ApiResponse;
import com.lys.points.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/activities")
@RequiredArgsConstructor
public class ActivityController {

    private final ActivityService activityService;

    /** 公开的活动列表（无需登录，不含个人领取状态）。 */
    @GetMapping("/public")
    public ApiResponse<List<ActivityResponse>> publicList() {
        return ApiResponse.ok(activityService.listActivePublic());
    }

    /** 登录用户的活动列表，附带是否可领取。 */
    @GetMapping
    public ApiResponse<List<ActivityResponse>> myList() {
        return ApiResponse.ok(activityService.listActiveForUser(SecurityUtils.currentUserId()));
    }

    /** 参与活动领取积分（签到 / 任务 / 活动奖励）。 */
    @PostMapping("/{code}/claim")
    public ApiResponse<ClaimResult> claim(@PathVariable String code) {
        return ApiResponse.ok("领取成功", activityService.claim(SecurityUtils.currentUserId(), code));
    }
}
