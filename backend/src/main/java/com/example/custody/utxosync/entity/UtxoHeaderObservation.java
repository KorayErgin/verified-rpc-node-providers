package com.example.custody.utxosync.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "utxo_header_observation")
public class UtxoHeaderObservation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    private long blockHeight;
    private Long providerId;
    @Column(length = 36)
    private String syncRunId;
    private String providerName;
    @Column(length = 20)
    private String phase;
    @Column(length = 64)
    private String observedHash;
    @Column(length = 64)
    private String rawHeaderDigest;
    @Column(length = 160)
    private String expectedValue;
    @Column(length = 20)
    private String verdict;
    @Column(length = 30, nullable = false)
    private String status;
    @Column(length = 80)
    private String errorCode;
    private long latencyMs;
    private Instant observedAt;

    public UtxoHeaderObservation(String networkCode, long blockHeight, Long providerId, String providerName,
                                 String syncRunId, String phase, String observedHash, String rawHeaderDigest,
                                 String expectedValue, String verdict, String status, String errorCode,
                                 long latencyMs) {
        this.networkCode = networkCode;
        this.blockHeight = blockHeight;
        this.providerId = providerId;
        this.providerName = providerName;
        this.syncRunId = syncRunId;
        this.phase = phase;
        this.observedHash = observedHash;
        this.rawHeaderDigest = rawHeaderDigest;
        this.expectedValue = expectedValue;
        this.verdict = verdict;
        this.status = status;
        this.errorCode = errorCode;
        this.latencyMs = latencyMs;
        this.observedAt = Instant.now();
    }
}
