package com.example.custody.utxosync.entity;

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
@Table(name = "utxo_sync_policy", uniqueConstraints = @UniqueConstraint(columnNames = "network_code"))
public class UtxoSyncPolicy {
    public static final String BITCOIN_MAINNET = "BITCOIN_MAINNET";
    public static final String BITCOIN_TESTNET3 = "BITCOIN_TESTNET3";
    public static final String BITCOIN_TESTNET4 = "BITCOIN_TESTNET4";
    public static final Set<String> SUPPORTED_NETWORKS = Set.of(
            BITCOIN_MAINNET, BITCOIN_TESTNET3, BITCOIN_TESTNET4);
    public static final String GENESIS_HASH =
            "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f";
    public static final String TESTNET3_GENESIS_HASH =
            "000000000933ea01ad0ee984209779baaec3ced90fa3f408719526f8d77f4943";
    public static final String TESTNET4_GENESIS_HASH =
            "00000000da84f2bafbbc53dee25a72ae507ff4914b867c565be350b0da8bf043";
    public static final String GENESIS_CHAIN_WORK = "4295032833";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    private boolean enabled;
    private int requiredAgreement = 2;
    private long pollIntervalMs = 15_000;
    private int batchSize = 25;
    private int reorgLookback = 12;
    private long staleAfterMs = 60_000;
    private long bootstrapHeight;
    @Column(length = 64, nullable = false)
    private String bootstrapHash;
    @Column(length = 80, nullable = false)
    private String bootstrapChainWork;
    private Instant updatedAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "utxo_sync_policy_provider", joinColumns = @JoinColumn(name = "policy_id"))
    @Column(name = "provider_id")
    private Set<Long> providerIds = new LinkedHashSet<>();

    public UtxoSyncPolicy(String networkCode) {
        this.networkCode = networkCode;
        this.bootstrapHash = switch (networkCode) {
            case BITCOIN_TESTNET3 -> TESTNET3_GENESIS_HASH;
            case BITCOIN_TESTNET4 -> TESTNET4_GENESIS_HASH;
            default -> GENESIS_HASH;
        };
        this.bootstrapChainWork = GENESIS_CHAIN_WORK;
        this.updatedAt = Instant.now();
    }

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }
}
