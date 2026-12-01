package com.example.custody.health.dto;

import java.time.Instant;

public record HealthHistoryPoint(Instant bucketAt, double averageHealthScore, int probes,
                                 int healthy, int degraded, int unhealthy) {
}
