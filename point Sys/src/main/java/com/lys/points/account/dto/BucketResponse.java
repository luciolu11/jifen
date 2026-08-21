package com.lys.points.account.dto;

import com.lys.points.account.PointBucket;

import java.time.Instant;
import java.time.LocalDate;

public record BucketResponse(
        Long id,
        LocalDate bucketDate,
        long earnedAmount,
        long remainingAmount,
        Instant expireAt
) {
    public static BucketResponse of(PointBucket b) {
        return new BucketResponse(b.getId(), b.getBucketDate(),
                b.getEarnedAmount(), b.getRemainingAmount(), b.getExpireAt());
    }
}
