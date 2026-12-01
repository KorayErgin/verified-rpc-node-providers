package com.example.custody.chainsync.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "chain_checkpoint_observation")
public class ChainCheckpointObservation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    private Long checkpointHeight;
    private Long providerId;
    private String providerName;
    @Column(length = 36)
    private String syncRunId;
    @Column(nullable = false, length = 30)
    private String phase;
    @Column(length = 100)
    private String observedHash;
    @Column(length = 64)
    private String metadataDigest;
    @Column(length = 64)
    private String expectedDigest;
    @Column(nullable = false, length = 20)
    private String verdict;
    @Column(length = 80)
    private String errorCode;
    private long latencyMs;
    private Instant observedAt;

    public ChainCheckpointObservation(String networkCode, Long checkpointHeight, Long providerId,
                                      String providerName, String syncRunId, String phase,
                                      String observedHash, String metadataDigest, String expectedDigest,
                                      String verdict, String errorCode, long latencyMs) {
        this.networkCode = networkCode;
        this.checkpointHeight = checkpointHeight;
        this.providerId = providerId;
        this.providerName = providerName;
        this.syncRunId = syncRunId;
        this.phase = phase;
        this.observedHash = observedHash;
        this.metadataDigest = metadataDigest;
        this.expectedDigest = expectedDigest;
        this.verdict = verdict;
        this.errorCode = errorCode;
        this.latencyMs = latencyMs;
        this.observedAt = Instant.now();
    }
}
