package com.example.custody.verification.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(indexes = @Index(name = "idx_verify_network_created", columnList = "network_code,created_at"))
public class VerificationEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "request_id", nullable = false, length = 100)
    private String requestId;
    @Column(name = "client_id", nullable = false, length = 120)
    private String clientId;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    @Column(name = "rpc_method", nullable = false, length = 255)
    private String rpcMethod;
    @Column(nullable = false, length = 30)
    private String status;
    private int requiredQuorum;
    private int eligibleProviders;
    private int respondedProviders;
    private int agreementCount;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public VerificationEvent(String requestId, String clientId, String networkCode, String rpcMethod,
                             String status, int requiredQuorum, int eligibleProviders,
                             int respondedProviders, int agreementCount) {
        this.requestId = requestId;
        this.clientId = clientId;
        this.networkCode = networkCode;
        this.rpcMethod = rpcMethod;
        this.status = status;
        this.requiredQuorum = requiredQuorum;
        this.eligibleProviders = eligibleProviders;
        this.respondedProviders = respondedProviders;
        this.agreementCount = agreementCount;
        this.createdAt = Instant.now();
    }
}
