package com.example.custody.alert.dto;

import java.time.Instant;

public record AlertResponse(Long id, Long providerId, String sourceType, String providerName, String networkCode,
                            String severity, String status, String message, Instant createdAt, Instant lastSeenAt,
                            Instant resolvedAt) {
}
