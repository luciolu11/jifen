package com.lys.points.activity.dto;

import com.lys.points.activity.Activity;

import java.time.Instant;

public record ActivityResponse(
        Long id,
        String code,
        String name,
        String description,
        String type,
        String rewardCycle,
        long rewardPoints,
        boolean active,
        Instant startAt,
        Instant endAt,
        Boolean claimable
) {
    public static ActivityResponse of(Activity a, Boolean claimable) {
        return new ActivityResponse(
                a.getId(),
                a.getCode(),
                a.getName(),
                a.getDescription(),
                a.getType().name(),
                a.getRewardCycle().name(),
                a.getRewardPoints(),
                a.isActive(),
                a.getStartAt(),
                a.getEndAt(),
                claimable
        );
    }
}
