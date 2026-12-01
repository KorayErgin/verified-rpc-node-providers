package com.example.custody.health.dto;

import java.time.Instant;

public record ProviderHealthResponse(Long providerId, String providerName, String networkCode,
                                     String status, Long latencyMs, Long blockHeight, Long finalizedHeight, Long blockLag,
                                     String chainIdentity, String headHash, Long headAgeSeconds,
                                     double availabilityScore, double latencyScore, double errorScore, double syncScore,
                                     double healthScore, String errorMessage, Instant checkedAt) {
}
