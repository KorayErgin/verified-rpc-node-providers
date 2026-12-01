package com.example.custody.analytics.service;

import com.example.custody.analytics.dto.AnalyticsSummaryResponse;
import com.example.custody.analytics.dto.RoutingEventResponse;
import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.repository.HealthSampleRepository;
import com.example.custody.routing.entity.RoutingEvent;
import com.example.custody.routing.repository.RoutingEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AnalyticsService {
    private final RoutingEventRepository eventRepository;
    private final HealthSampleRepository healthRepository;

    @Transactional(readOnly = true)
    public AnalyticsSummaryResponse summary() {
        List<RoutingEvent> events = eventRepository.findAllByAttemptedAtAfterOrderByAttemptedAtAsc(Instant.now().minus(24, ChronoUnit.HOURS));
        Map<String, List<RoutingEvent>> requests = events.stream().collect(Collectors.groupingBy(
                RoutingEvent::getRequestId, LinkedHashMap::new, Collectors.toList()));
        long successes = requests.values().stream().filter(attempts -> attempts.stream().anyMatch(event -> "SUCCESS".equals(event.getStatus()))).count();
        long failovers = requests.values().stream().filter(attempts -> attempts.size() > 1).count();
        double successRate = requests.isEmpty() ? 0 : 100.0 * successes / requests.size();
        double latency = events.isEmpty() ? 0 : events.stream().mapToLong(RoutingEvent::getLatencyMs).average().orElse(0);

        Map<Long, List<RoutingEvent>> byProvider = events.stream().collect(Collectors.groupingBy(RoutingEvent::getProviderId));
        List<AnalyticsSummaryResponse.ProviderUsage> providers = byProvider.entrySet().stream().map(entry -> {
            List<RoutingEvent> attempts = entry.getValue();
            RoutingEvent first = attempts.get(0);
            long providerSuccesses = attempts.stream().filter(event -> "SUCCESS".equals(event.getStatus())).count();
            double averageLatency = attempts.stream().mapToLong(RoutingEvent::getLatencyMs).average().orElse(0);
            double health = healthRepository.findTopByProviderIdOrderByCheckedAtDesc(entry.getKey())
                    .map(HealthSample::getHealthScore).orElse(0.0);
            return new AnalyticsSummaryResponse.ProviderUsage(entry.getKey(), first.getProviderName(), attempts.size(), providerSuccesses, averageLatency, health);
        }).sorted(Comparator.comparingLong(AnalyticsSummaryResponse.ProviderUsage::attempts).reversed()).toList();

        return new AnalyticsSummaryResponse(requests.size(), successes, requests.size() - successes, failovers,
                Math.round(successRate * 100.0) / 100.0, Math.round(latency * 100.0) / 100.0, providers);
    }

    @Transactional(readOnly = true)
    public List<RoutingEventResponse> recentEvents() {
        return eventRepository.findTop200ByOrderByAttemptedAtDesc().stream().map(event -> new RoutingEventResponse(
                event.getRequestId(), event.getNetworkCode(), event.getRpcMethod(), event.getRpcClassification(),
                event.getClientId(), event.getProviderName(), event.getStrategy(),
                event.getAttemptNumber(), event.getLatencyMs(), event.getStatus(), event.getSelectionReason(), event.getAttemptedAt())).toList();
    }
}
