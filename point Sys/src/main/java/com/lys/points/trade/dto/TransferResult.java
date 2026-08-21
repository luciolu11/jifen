package com.lys.points.trade.dto;

public record TransferResult(
        String fromUsername,
        String toUsername,
        long amount,
        long balanceAfter
) {
}
