package com.example.custody.routing.entity;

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
@Table(indexes = @Index(name = "idx_route_time", columnList = "attempted_at"))
public class RoutingEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 100)
    private String requestId;
    private String networkCode;
    private String rpcMethod;
    private String rpcClassification;
    private String clientId;
    private Long providerId;
    private String providerName;
    private String strategy;
    private int attemptNumber;
    private Long latencyMs;
    private String status;
    @Column(length = 500)
    private String selectionReason;
    @Column(name = "attempted_at", nullable = false)
    private Instant attemptedAt;

    public static RoutingEvent attempted(String requestId, String networkCode, String rpcMethod,
                                         String rpcClassification, String clientId, Long providerId,
                                         String providerName, String strategy, int attemptNumber, long latencyMs, String status,
                                         String selectionReason, Instant attemptedAt) {
        RoutingEvent event = new RoutingEvent();
        event.requestId = requestId;
        event.networkCode = networkCode;
        event.rpcMethod = rpcMethod;
        event.rpcClassification = rpcClassification;
        event.clientId = clientId;
        event.providerId = providerId;
        event.providerName = providerName;
        event.strategy = strategy;
        event.attemptNumber = attemptNumber;
        event.latencyMs = latencyMs;
        event.status = status;
        event.selectionReason = selectionReason;
        event.attemptedAt = attemptedAt;
        return event;
    }
}
