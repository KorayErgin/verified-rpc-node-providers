package com.example.custody.chainsync.entity;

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
@Table(name = "chain_sync_state", uniqueConstraints = @UniqueConstraint(columnNames = "network_code"))
public class ChainSyncState {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    private long cursorHeight = -1;
    private long tipHeight = -1;
    @Column(length = 100)
    private String tipHash;
    @Column(nullable = false, length = 30)
    private String status = "BOOTSTRAPPING";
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

    public ChainSyncState(String networkCode) {
        this.networkCode = networkCode;
    }
}
