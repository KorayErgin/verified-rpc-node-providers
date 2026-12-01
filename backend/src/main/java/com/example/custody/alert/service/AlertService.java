package com.example.custody.alert.service;

import com.example.custody.alert.dto.AlertResponse;
import com.example.custody.alert.entity.AlertEvent;
import com.example.custody.alert.repository.AlertEventRepository;
import com.example.custody.health.entity.HealthSample;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class AlertService {
    private final AlertEventRepository alertRepository;

    @Transactional
    public void resolveProvider(Long providerId, String reason) {
        alertRepository.findFirstByProviderIdAndStatusOrderByCreatedAtDesc(providerId, "ACTIVE").ifPresent(event -> {
            event.setStatus("RESOLVED");
            event.setMessage(reason);
            event.setResolvedAt(Instant.now());
            event.setLastSeenAt(Instant.now());
            alertRepository.save(event);
        });
    }

    @Transactional
    public void syncProviderHealth(HealthSample health) {
        var active = alertRepository.findFirstByProviderIdAndStatusOrderByCreatedAtDesc(health.getProviderId(), "ACTIVE");
        if ("HEALTHY".equals(health.getStatus())) {
            active.ifPresent(event -> {
                event.setStatus("RESOLVED");
                event.setResolvedAt(Instant.now());
                event.setLastSeenAt(health.getCheckedAt());
                alertRepository.save(event);
            });
            return;
        }

        AlertEvent event = active.orElseGet(() -> AlertEvent.openForProvider(
                health.getProviderId(), health.getProviderName(), health.getNetworkCode(), health.getCheckedAt()));
        event.setSeverity("UNHEALTHY".equals(health.getStatus()) ? "CRITICAL" : "WARNING");
        event.setMessage(health.getErrorMessage() != null ? health.getErrorMessage()
                : "Provider health score is " + Math.round(health.getHealthScore()) + "/100");
        event.setLastSeenAt(health.getCheckedAt());
        alertRepository.save(event);
    }

    @Transactional
    public void syncP2pNode(Long nodeId, String nodeName, String networkCode, String nodeStatus, String error, Instant checkedAt) {
        var active = alertRepository.findFirstBySourceTypeAndSourceIdAndStatusOrderByCreatedAtDesc("P2P", nodeId, "ACTIVE");
        if ("HEALTHY".equals(nodeStatus) || "DISABLED".equals(nodeStatus)) {
            active.ifPresent(event -> {
                event.setStatus("RESOLVED");
                event.setMessage("P2P node is " + nodeStatus.toLowerCase(Locale.ROOT));
                event.setResolvedAt(checkedAt);
                event.setLastSeenAt(checkedAt);
                alertRepository.save(event);
            });
            return;
        }
        AlertEvent event = active.orElseGet(() -> AlertEvent.openForP2pNode(nodeId, nodeName, networkCode, checkedAt));
        event.setSeverity("UNHEALTHY".equals(nodeStatus) ? "CRITICAL" : "WARNING");
        event.setMessage(error == null || error.isBlank() ? "P2P node is " + nodeStatus.toLowerCase(Locale.ROOT) : error);
        event.setLastSeenAt(checkedAt);
        alertRepository.save(event);
    }

    @Transactional
    public void syncVerification(String networkCode, String verificationStatus, String requestId,
                                 int agreementCount, int requiredQuorum) {
        var active = alertRepository.findFirstBySourceTypeAndNetworkCodeAndStatusOrderByCreatedAtDesc(
                "VERIFY", networkCode, "ACTIVE");
        if ("VERIFIED".equals(verificationStatus)) {
            active.ifPresent(event -> {
                event.setStatus("RESOLVED");
                event.setMessage("Provider quorum recovered");
                event.setResolvedAt(Instant.now());
                event.setLastSeenAt(Instant.now());
                alertRepository.save(event);
            });
            return;
        }
        AlertEvent event = active.orElseGet(() -> AlertEvent.openForVerification(networkCode, Instant.now()));
        event.setSeverity("DISAGREEMENT".equals(verificationStatus) ? "CRITICAL" : "WARNING");
        event.setMessage("Verification " + verificationStatus.toLowerCase(Locale.ROOT)
                + ": " + agreementCount + "/" + requiredQuorum + " providers agreed; request " + requestId);
        event.setLastSeenAt(Instant.now());
        alertRepository.save(event);
    }

    @Transactional(readOnly = true)
    public List<AlertResponse> list(String status) {
        List<AlertEvent> events = status == null || status.isBlank()
                ? alertRepository.findAllByOrderByCreatedAtDesc()
                : alertRepository.findAllByStatusOrderByCreatedAtDesc(status.toUpperCase(Locale.ROOT));
        return events.stream().map(AlertService::toResponse).toList();
    }

    private static AlertResponse toResponse(AlertEvent event) {
        return new AlertResponse(event.getId(), event.getProviderId(), event.getSourceType(), event.getProviderName(), event.getNetworkCode(),
                event.getSeverity(), event.getStatus(), event.getMessage(), event.getCreatedAt(), event.getLastSeenAt(), event.getResolvedAt());
    }
}
