package com.example.custody.chainsync.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "chain_checkpoint")
public class ChainCheckpoint {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    private long checkpointHeight;
    @Column(nullable = false, length = 100)
    private String checkpointHash;
    private Long parentHeight;
    @Column(length = 100)
    private String parentHash;
    private Long blockTime;
    private Long blockHeight;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String metadataJson;
    @Column(nullable = false, length = 64)
    private String metadataDigest;
    private int agreementCount;
    private Instant acceptedAt;

    public ChainCheckpoint(String networkCode, long checkpointHeight, String checkpointHash,
                           Long parentHeight, String parentHash, Long blockTime, Long blockHeight,
                           String metadataJson, String metadataDigest, int agreementCount) {
        this.networkCode = networkCode;
        this.checkpointHeight = checkpointHeight;
        this.checkpointHash = checkpointHash;
        this.parentHeight = parentHeight;
        this.parentHash = parentHash;
        this.blockTime = blockTime;
        this.blockHeight = blockHeight;
        this.metadataJson = metadataJson;
        this.metadataDigest = metadataDigest;
        this.agreementCount = agreementCount;
        this.acceptedAt = Instant.now();
    }
}
