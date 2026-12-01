package com.example.custody.broadcast.entity;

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
@Table(uniqueConstraints = @UniqueConstraint(columnNames = {"client_id", "network_code", "idempotency_key"}),
        indexes = @Index(name = "idx_broadcast_outcome_updated", columnList = "outcome,updated_at"))
public class BroadcastIntent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "client_id", nullable = false, length = 120)
    private String clientId;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    @Column(name = "idempotency_key", nullable = false, length = 120)
    private String idempotencyKey;
    @Column(name = "tx_fingerprint", nullable = false, length = 64)
    private String txFingerprint;
    @Column(name = "transaction_hash", length = 160)
    private String transactionHash;
    private Long providerId;
    @Column(nullable = false, length = 20)
    private String outcome;
    @Column(length = 80)
    private String errorCode;
    @Column(length = 4000)
    private String responseBody;
    @Column(nullable = false, length = 100)
    private String requestId;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static BroadcastIntent pending(String clientId, String networkCode, String idempotencyKey,
                                          String fingerprint, String transactionHash, String requestId) {
        BroadcastIntent intent = new BroadcastIntent();
        intent.clientId = clientId;
        intent.networkCode = networkCode;
        intent.idempotencyKey = idempotencyKey;
        intent.txFingerprint = fingerprint;
        intent.transactionHash = transactionHash;
        intent.outcome = "PENDING";
        intent.requestId = requestId;
        intent.createdAt = Instant.now();
        intent.updatedAt = intent.createdAt;
        return intent;
    }

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }
}
