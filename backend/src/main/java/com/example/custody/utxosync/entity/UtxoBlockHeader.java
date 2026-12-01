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
@Table(name = "utxo_block_header",
        uniqueConstraints = @UniqueConstraint(columnNames = {"network_code", "block_hash"}))
public class UtxoBlockHeader {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    private long blockHeight;
    @Column(length = 64, nullable = false)
    private String blockHash;
    @Column(length = 64, nullable = false)
    private String previousHash;
    @Column(length = 64, nullable = false)
    private String merkleRoot;
    @Column(length = 160, nullable = false)
    private String rawHeader;
    private long headerVersion;
    private long blockTime;
    @Column(length = 8, nullable = false)
    private String bits;
    private long nonce;
    @Column(length = 80, nullable = false)
    private String chainWork;
    private int agreementCount;
    private boolean canonical;
    private Instant acceptedAt;

    public UtxoBlockHeader(String networkCode, long blockHeight, String blockHash, String previousHash,
                           String merkleRoot, String rawHeader, long headerVersion, long blockTime,
                           String bits, long nonce, String chainWork, int agreementCount) {
        this.networkCode = networkCode;
        this.blockHeight = blockHeight;
        this.blockHash = blockHash;
        this.previousHash = previousHash;
        this.merkleRoot = merkleRoot;
        this.rawHeader = rawHeader;
        this.headerVersion = headerVersion;
        this.blockTime = blockTime;
        this.bits = bits;
        this.nonce = nonce;
        this.chainWork = chainWork;
        this.agreementCount = agreementCount;
        this.canonical = true;
        this.acceptedAt = Instant.now();
    }
}
