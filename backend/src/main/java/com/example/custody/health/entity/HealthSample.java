package com.example.custody.health.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(indexes = {
        @Index(name = "idx_health_provider_checked", columnList = "provider_id,checked_at"),
        @Index(name = "idx_health_network_checked", columnList = "network_code,checked_at")
})
public class HealthSample {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "provider_id", nullable = false)
    private Long providerId;
    @Column(name = "provider_name", nullable = false)
    private String providerName;
    @Column(name = "network_code", nullable = false)
    private String networkCode;
    private String status;
    private Long latencyMs;
    private Long blockHeight;
    private Long finalizedHeight;
    private Long blockLag;
    @Column(length = 160)
    private String chainIdentity;
    @Column(length = 160)
    private String headHash;
    private Long headAgeSeconds;
    private double availabilityScore;
    private double latencyScore;
    private double errorScore;
    private double syncScore;
    private double healthScore;
    @Column(length = 1200)
    private String errorMessage;
    @Column(name = "checked_at", nullable = false)
    private Instant checkedAt;

    public static HealthSample startProbe(Long providerId, String providerName, String networkCode, Instant checkedAt) {
        HealthSample sample = new HealthSample();
        sample.providerId = providerId;
        sample.providerName = providerName;
        sample.networkCode = networkCode;
        sample.checkedAt = checkedAt;
        return sample;
    }
}
