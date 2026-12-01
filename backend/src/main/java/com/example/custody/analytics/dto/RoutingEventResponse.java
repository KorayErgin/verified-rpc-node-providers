package com.example.custody.analytics.dto;

import java.time.Instant;

public record RoutingEventResponse(String requestId, String networkCode, String rpcMethod,
                                   String rpcClassification, String clientId,
                                   String providerName, String strategy, int attemptNumber, Long latencyMs,
                                   String status, String selectionReason, Instant attemptedAt) {
}
