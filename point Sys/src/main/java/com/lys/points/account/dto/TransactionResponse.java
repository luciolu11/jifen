package com.lys.points.account.dto;

import com.lys.points.account.PointTransaction;

import java.time.Instant;

public record TransactionResponse(
        Long id,
        String type,
        long amount,
        long balanceAfter,
        String description,
        String refType,
        Long refId,
        Long counterpartyUserId,
        Instant createdAt
) {
    public static TransactionResponse of(PointTransaction t) {
        return new TransactionResponse(
                t.getId(),
                t.getType().name(),
                t.getAmount(),
                t.getBalanceAfter(),
                t.getDescription(),
                t.getRefType(),
                t.getRefId(),
                t.getCounterpartyUserId(),
                t.getCreatedAt()
        );
    }
}
