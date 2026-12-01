package com.example.custody.operations.service;

import com.example.custody.operations.entity.OperationalEvent;
import com.example.custody.operations.repository.OperationalEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OperationalEventService {
    private final OperationalEventRepository repository;

    @Value("${app.reporting.retention-days:90}")
    private int retentionDays;

    @Transactional
    public void record(String category, String eventType, String severity, String outcome,
                       String networkCode, Long providerId, String providerName, String requestId,
                       String syncRunId, Long blockHeight, String errorCode, Long latencyMs,
                       Integer activeProviders, Integer requiredAgreement, Integer agreementCount) {
        repository.save(OperationalEvent.create(safeCode(category, 30), safeCode(eventType, 60),
                safeCode(severity, 20), safeCode(outcome, 30), safeCode(networkCode, 80), providerId,
                safeLabel(providerName, 120), safeCode(requestId, 100), safeCode(syncRunId, 36),
                blockHeight, safeCode(errorCode, 80), latencyMs, activeProviders,
                requiredAgreement, agreementCount));
    }

    @Transactional(readOnly = true)
    public List<EventView> recent(String networkCode, int limit) {
        PageRequest page = PageRequest.of(0, Math.max(1, Math.min(limit, 500)));
        List<OperationalEvent> values = networkCode == null || networkCode.isBlank()
                ? repository.findAllByOrderByOccurredAtDesc(page)
                : repository.findByNetworkCodeOrderByOccurredAtDesc(safeCode(networkCode, 80), page);
        return values.stream().map(EventView::from).toList();
    }

    @Scheduled(cron = "${app.reporting.retention-cron:0 30 2 * * *}")
    @Transactional
    public void purgeExpired() {
        repository.deleteByOccurredAtBefore(Instant.now().minus(Math.max(1, retentionDays), ChronoUnit.DAYS));
    }

    private String safeCode(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.replaceAll("[^A-Za-z0-9._:-]", "_");
        return normalized.substring(0, Math.min(normalized.length(), max));
    }

    private String safeLabel(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.replaceAll("[\\r\\n\\t]", " ").replaceAll("[^\\p{L}\\p{N} ._:-]", "_");
        return normalized.substring(0, Math.min(normalized.length(), max));
    }

    public record EventView(String eventId, String category, String eventType, String severity,
                            String outcome, String networkCode, Long providerId, String providerName,
                            String requestId, String syncRunId, Long blockHeight, String errorCode,
                            Long latencyMs, Integer activeProviders, Integer requiredAgreement,
                            Integer agreementCount, Instant occurredAt) {
        static EventView from(OperationalEvent event) {
            return new EventView(event.getEventId(), event.getCategory(), event.getEventType(),
                    event.getSeverity(), event.getOutcome(), event.getNetworkCode(), event.getProviderId(),
                    event.getProviderName(), event.getRequestId(), event.getSyncRunId(), event.getBlockHeight(),
                    event.getErrorCode(), event.getLatencyMs(), event.getActiveProviders(),
                    event.getRequiredAgreement(), event.getAgreementCount(), event.getOccurredAt());
        }
    }
}
