package com.example.custody.utxosync.entity;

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
@Table(name = "utxo_sync_state", uniqueConstraints = @UniqueConstraint(columnNames = "network_code"))
public class UtxoSyncState {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    private long tipHeight;
    @Column(length = 64, nullable = false)
    private String tipHash;
    @Column(length = 80, nullable = false)
    private String tipChainWork;
    @Column(length = 30, nullable = false)
    private String status;
    @Column(length = 1000)
    private String lastError;
    private Instant lastQuorumAt;
    private Instant lastCycleAt;
    private int activeProviderCount;
    private int requiredAgreement;
    @Column(length = 120)
    private String leaseOwner;
    private Instant leaseUntil;
    @Version
    private long version;

    public UtxoSyncState(String networkCode, long tipHeight, String tipHash, String tipChainWork) {
        this.networkCode = networkCode;
        this.tipHeight = tipHeight;
        this.tipHash = tipHash;
        this.tipChainWork = tipChainWork;
        this.status = "BOOTSTRAPPING";
    }
}
