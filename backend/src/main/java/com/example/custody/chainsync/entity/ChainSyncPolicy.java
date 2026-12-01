package com.example.custody.chainsync.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "chain_sync_policy", uniqueConstraints = @UniqueConstraint(columnNames = "network_code"))
public class ChainSyncPolicy {
    public static final String ETHEREUM_MAINNET = "ETHEREUM_MAINNET";
    public static final String ETHEREUM_SEPOLIA = "ETHEREUM_SEPOLIA";
    public static final String ETHEREUM_HOODI = "ETHEREUM_HOODI";
    public static final String SOLANA_MAINNET = "SOLANA_MAINNET";
    public static final String SOLANA_DEVNET = "SOLANA_DEVNET";
    public static final Set<String> SUPPORTED_NETWORKS = Set.of(
            ETHEREUM_MAINNET, ETHEREUM_SEPOLIA, ETHEREUM_HOODI,
            SOLANA_MAINNET, SOLANA_DEVNET);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    @Column(nullable = false, length = 20)
    private String protocol;
    private boolean enabled;
    private int requiredAgreement = 2;
    private long pollIntervalMs = 15_000;
    private int batchSize = 25;
    private long staleAfterMs = 60_000;
    @Column(length = 100)
    private String bootstrapCheckpointHash;
    private Instant updatedAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "chain_sync_policy_provider", joinColumns = @JoinColumn(name = "policy_id"))
    @Column(name = "provider_id")
    private Set<Long> providerIds = new LinkedHashSet<>();

    public ChainSyncPolicy(String networkCode) {
        this.networkCode = networkCode;
        this.protocol = networkCode.startsWith("ETHEREUM") ? "ETHEREUM" : "SOLANA";
        this.updatedAt = Instant.now();
    }

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }
}
