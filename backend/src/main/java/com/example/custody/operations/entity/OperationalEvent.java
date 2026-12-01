package com.example.custody.operations.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "operational_event")
public class OperationalEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 36)
    private String eventId;
    @Column(nullable = false, length = 30)
    private String category;
    @Column(nullable = false, length = 60)
    private String eventType;
    @Column(nullable = false, length = 20)
    private String severity;
    @Column(nullable = false, length = 30)
    private String outcome;
    @Column(length = 80)
    private String networkCode;
    private Long providerId;
    private String providerName;
    @Column(length = 100)
    private String requestId;
    @Column(length = 36)
    private String syncRunId;
    private Long blockHeight;
    @Column(length = 80)
    private String errorCode;
    private Long latencyMs;
    private Integer activeProviders;
    private Integer requiredAgreement;
    private Integer agreementCount;
    private Instant occurredAt;

    public static OperationalEvent create(String category, String eventType, String severity, String outcome,
                                          String networkCode, Long providerId, String providerName,
                                          String requestId, String syncRunId, Long blockHeight, String errorCode,
                                          Long latencyMs, Integer activeProviders, Integer requiredAgreement,
                                          Integer agreementCount) {
        OperationalEvent event = new OperationalEvent();
        event.eventId = UUID.randomUUID().toString();
        event.category = category;
        event.eventType = eventType;
        event.severity = severity;
        event.outcome = outcome;
        event.networkCode = networkCode;
        event.providerId = providerId;
        event.providerName = providerName;
        event.requestId = requestId;
        event.syncRunId = syncRunId;
        event.blockHeight = blockHeight;
        event.errorCode = errorCode;
        event.latencyMs = latencyMs;
        event.activeProviders = activeProviders;
        event.requiredAgreement = requiredAgreement;
        event.agreementCount = agreementCount;
        event.occurredAt = Instant.now();
        return event;
    }
}
