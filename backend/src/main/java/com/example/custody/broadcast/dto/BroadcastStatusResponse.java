package com.example.custody.broadcast.dto;

import com.example.custody.broadcast.entity.BroadcastIntent;

import java.time.Instant;

public record BroadcastStatusResponse(
        String clientId,
        String networkCode,
        String idempotencyKey,
        String transactionHash,
        String outcome,
        String errorCode,
        String requestId,
        Instant updatedAt) {

    public static BroadcastStatusResponse from(BroadcastIntent intent) {
        return new BroadcastStatusResponse(intent.getClientId(), intent.getNetworkCode(),
                intent.getIdempotencyKey(), intent.getTransactionHash(), intent.getOutcome(),
                intent.getErrorCode(), intent.getRequestId(), intent.getUpdatedAt());
    }
}
