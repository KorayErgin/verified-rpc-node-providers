package com.example.custody.analytics.dto;

import java.util.List;

public record AnalyticsSummaryResponse(long requests24h, long successfulRequests, long failedRequests,
                                       long failoverRequests, double successRate, double averageLatencyMs,
                                       List<ProviderUsage> providers) {
    public record ProviderUsage(Long providerId, String providerName, long attempts, long successes,
                                double averageLatencyMs, double healthScore) {
    }
}
