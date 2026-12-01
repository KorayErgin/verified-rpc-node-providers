package com.example.custody.routing.dto;

public record RoutingPolicyRequest(String strategy, int maxLatencyMs, long maxBlockLag,
                                   boolean failoverEnabled, Integer minimumHealthyProviders) {
}
