package com.example.custody.alert.entity;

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
@Table(indexes = @Index(name = "idx_alert_status_created", columnList = "status,created_at"))
public class AlertEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long providerId;
    private String sourceType;
    private Long sourceId;
    private String providerName;
    private String networkCode;
    private String severity;
    private String status;
    @Column(length = 1200)
    private String message;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    private Instant lastSeenAt;
    private Instant resolvedAt;

    public static AlertEvent openForProvider(Long providerId, String providerName, String networkCode, Instant createdAt) {
        AlertEvent event = new AlertEvent();
        event.providerId = providerId;
        event.sourceType = "RPC";
        event.providerName = providerName;
        event.networkCode = networkCode;
        event.createdAt = createdAt;
        event.status = "ACTIVE";
        return event;
    }

    public static AlertEvent openForP2pNode(Long nodeId, String nodeName, String networkCode, Instant createdAt) {
        AlertEvent event = new AlertEvent();
        event.sourceType = "P2P";
        event.sourceId = nodeId;
        event.providerName = nodeName;
        event.networkCode = networkCode;
        event.createdAt = createdAt;
        event.status = "ACTIVE";
        return event;
    }

    public static AlertEvent openForVerification(String networkCode, Instant createdAt) {
        AlertEvent event = new AlertEvent();
        event.sourceType = "VERIFY";
        event.providerName = "Quorum verification";
        event.networkCode = networkCode;
        event.createdAt = createdAt;
        event.status = "ACTIVE";
        return event;
    }
}
