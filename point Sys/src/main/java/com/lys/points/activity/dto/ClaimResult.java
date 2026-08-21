package com.lys.points.activity.dto;

public record ClaimResult(
        String activityCode,
        String activityName,
        long awardedPoints,
        long balanceAfter
) {
}
