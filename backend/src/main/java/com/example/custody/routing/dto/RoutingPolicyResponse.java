package com.example.custody.routing.dto;

import com.example.custody.routing.entity.RoutingPolicy;

import java.time.Instant;

public record RoutingPolicyResponse(String networkCode, String strategy, int maxLatencyMs,
                                    long maxBlockLag, boolean failoverEnabled, int minimumHealthyProviders,
                                    Instant updatedAt) {
    public static RoutingPolicyResponse from(RoutingPolicy policy) {
        return new RoutingPolicyResponse(policy.getNetworkCode(), policy.getStrategy(), policy.getMaxLatencyMs(),
                policy.getMaxBlockLag(), policy.isFailoverEnabled(), policy.getMinimumHealthyProviders(),
                policy.getUpdatedAt());
    }
}
