package com.example.custody.routing.entity;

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
@Table(uniqueConstraints = @UniqueConstraint(columnNames = "network_code"))
public class RoutingPolicy {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    @Column(nullable = false, length = 30)
    private String strategy;
    private int maxLatencyMs = 3000;
    private long maxBlockLag = 3;
    private boolean failoverEnabled = true;
    private int minimumHealthyProviders = 2;
    private Instant updatedAt;

    public RoutingPolicy(String networkCode, String strategy, int maxLatencyMs, long maxBlockLag,
                         boolean failoverEnabled, int minimumHealthyProviders) {
        this.networkCode = networkCode;
        this.strategy = strategy;
        this.maxLatencyMs = maxLatencyMs;
        this.maxBlockLag = maxBlockLag;
        this.failoverEnabled = failoverEnabled;
        this.minimumHealthyProviders = minimumHealthyProviders;
    }

    @PrePersist
    @PreUpdate
    void updateTimestamp() {
        updatedAt = Instant.now();
    }
}
