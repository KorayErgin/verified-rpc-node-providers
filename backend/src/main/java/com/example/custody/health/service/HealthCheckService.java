package com.example.custody.health.service;

import com.example.custody.alert.service.AlertService;
import com.example.custody.health.dto.HealthHistoryPoint;
import com.example.custody.health.dto.ProviderHealthResponse;
import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.repository.HealthSampleRepository;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcTransportService;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class HealthCheckService {
    private final ProviderService providerService;
    private final HealthSampleRepository healthRepository;
    private final AlertService alertService;
    private final RpcTransportService rpcTransportService;
    private final ObjectMapper objectMapper;
    private final NetworkRpcAdapterRegistry networkAdapters;
    private final Map<Long, HealthSample> latestSnapshots = new ConcurrentHashMap<>();

    public int checkEnabledProviders() {
        List<HealthSample> checked = new ArrayList<>();
        for (Provider provider : providerService.findAllEnabledEntities()) checked.add(check(provider));

        Map<String, List<Long>> heightsByNetwork = new LinkedHashMap<>();
        for (HealthSample sample : checked) {
            if (sample.getBlockHeight() != null)
                heightsByNetwork.computeIfAbsent(sample.getNetworkCode(), ignored -> new ArrayList<>())
                        .add(sample.getBlockHeight());
        }
        Map<String, Long> networkHeads = new LinkedHashMap<>();
        heightsByNetwork.forEach((network, heights) -> {
            heights.sort(Long::compareTo);
            networkHeads.put(network, heights.get(heights.size() / 2));
        });
        for (HealthSample sample : checked) {
            Long head = networkHeads.get(sample.getNetworkCode());
            long lag = head == null || sample.getBlockHeight() == null ? 0 : Math.max(0, head - sample.getBlockHeight());
            sample.setBlockLag(lag);
            sample.setSyncScore(Math.max(0, 100 - lag * 10.0));
            sample.setHealthScore(score(sample));
            if ("HEALTHY".equals(sample.getStatus()) && (lag > 3 || sample.getLatencyMs() > 1500
                    || sample.getHealthScore() < 75
                    || (sample.getHeadAgeSeconds() != null && sample.getHeadAgeSeconds() > 1800))) {
                sample.setStatus("DEGRADED");
            }
            HealthSample saved = healthRepository.save(sample);
            latestSnapshots.put(saved.getProviderId(), saved);
            alertService.syncProviderHealth(saved);
        }
        return checked.size();
    }

    @Transactional(readOnly = true)
    public List<ProviderHealthResponse> latestByProvider() {
        return providerService.findAllEnabledEntities().stream()
                .map(provider -> healthRepository.findTopByProviderIdOrderByCheckedAtDesc(provider.getId()).orElse(null))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(HealthSample::getProviderName, String.CASE_INSENSITIVE_ORDER))
                .map(HealthCheckService::toResponse).toList();
    }

    public HealthSample latestSnapshot(Long providerId) {
        HealthSample cached = latestSnapshots.get(providerId);
        if (cached != null) return cached;
        HealthSample loaded = healthRepository.findTopByProviderIdOrderByCheckedAtDesc(providerId).orElse(null);
        if (loaded != null) latestSnapshots.put(providerId, loaded);
        return loaded;
    }

    @Transactional(readOnly = true)
    public List<HealthHistoryPoint> history(int hours) {
        int boundedHours = Math.max(1, Math.min(hours, 168));
        Map<Instant, List<HealthSample>> byHour = healthRepository.findAllByCheckedAtAfterOrderByCheckedAtAsc(
                        Instant.now().minus(boundedHours, ChronoUnit.HOURS)).stream()
                .collect(java.util.stream.Collectors.groupingBy(sample -> sample.getCheckedAt().truncatedTo(ChronoUnit.HOURS), TreeMap::new, java.util.stream.Collectors.toList()));
        return byHour.entrySet().stream().map(entry -> {
            List<HealthSample> samples = entry.getValue();
            double average = samples.stream().mapToDouble(HealthSample::getHealthScore).average().orElse(0);
            return new HealthHistoryPoint(entry.getKey(), Math.round(average * 100.0) / 100.0, samples.size(),
                    (int) samples.stream().filter(sample -> "HEALTHY".equals(sample.getStatus())).count(),
                    (int) samples.stream().filter(sample -> "DEGRADED".equals(sample.getStatus())).count(),
                    (int) samples.stream().filter(sample -> "UNHEALTHY".equals(sample.getStatus())).count());
        }).toList();
    }

    @Scheduled(fixedDelayString = "${app.health.cleanup-interval-ms:86400000}", initialDelayString = "${app.health.cleanup-interval-ms:86400000}")
    @Transactional
    public void removeExpiredSamples() {
        healthRepository.deleteAllByCheckedAtBefore(Instant.now().minus(30, ChronoUnit.DAYS));
    }

    private HealthSample check(Provider provider) {
        Instant now = Instant.now();
        long started = System.nanoTime();
        HealthSample sample = HealthSample.startProbe(provider.getId(), provider.getName(), provider.getNetworkCode(), now);
        try {
            String payload = networkAdapters.latestHeightRequest(provider.getNetworkCode());
            String response = rpcTransportService.post(provider, payload);
            JsonNode result = objectMapper.readTree(response);
            if (result.has("error") || !result.has("result"))
                throw new IllegalStateException("RPC response did not contain a valid result");
            sample.setBlockHeight(networkAdapters.extractHeight(provider.getNetworkCode(), result));
            if (networkAdapters.heightRepresentsFinality(provider.getNetworkCode())) {
                sample.setFinalizedHeight(sample.getBlockHeight());
            }
            String identityPayload = networkAdapters.chainIdentityRequest(provider.getNetworkCode());
            if (identityPayload != null) {
                JsonNode identityResponse = objectMapper.readTree(rpcTransportService.post(provider, identityPayload));
                if (identityResponse.has("error")) throw new IllegalStateException("Chain identity probe failed");
                String identity = networkAdapters.extractChainIdentity(provider.getNetworkCode(), identityResponse);
                sample.setChainIdentity(identity);
                if (provider.getExpectedChainIdentity() != null
                        && !provider.getExpectedChainIdentity().equalsIgnoreCase(identity)) {
                    sample.setStatus("MISCONFIGURED");
                    sample.setErrorMessage("Provider chain identity does not match configured network");
                }
            }
            String finalizedPayload = networkAdapters.finalizedHeadRequest(provider.getNetworkCode());
            if (finalizedPayload != null) {
                try {
                    JsonNode finalizedResponse = objectMapper.readTree(
                            rpcTransportService.post(provider, finalizedPayload));
                    if (!finalizedResponse.has("error")) {
                        String headerPayload = networkAdapters.finalizedHeaderRequest(
                                provider.getNetworkCode(), finalizedResponse);
                        JsonNode headerResponse = headerPayload == null ? finalizedResponse : objectMapper.readTree(
                                rpcTransportService.post(provider, headerPayload));
                        sample.setFinalizedHeight(networkAdapters.extractFinalizedHeight(
                                provider.getNetworkCode(), finalizedResponse, headerResponse));
                        sample.setHeadHash(networkAdapters.extractFinalizedHash(
                                provider.getNetworkCode(), finalizedResponse));
                        sample.setHeadAgeSeconds(networkAdapters.extractHeadAgeSeconds(
                                provider.getNetworkCode(), finalizedResponse));
                    }
                } catch (Exception ignored) {
                    // A provider may not expose finalized tags; base health remains usable but finality is unknown.
                }
            }
            sample.setLatencyMs((System.nanoTime() - started) / 1_000_000);
            if (!"MISCONFIGURED".equals(sample.getStatus())) sample.setStatus("HEALTHY");
        } catch (Exception error) {
            sample.setLatencyMs((System.nanoTime() - started) / 1_000_000);
            sample.setStatus("UNHEALTHY");
            sample.setErrorMessage("Health probe failed: " + safeErrorType(error));
        }

        long total = healthRepository.countByProviderId(provider.getId());
        long failed = healthRepository.countByProviderIdAndStatus(provider.getId(), "UNHEALTHY");
        double priorSuccessRate = total == 0 ? 100 : 100.0 * (total - failed) / total;
        double recentAvailability = "HEALTHY".equals(sample.getStatus()) ? 100 : 0;
        sample.setAvailabilityScore(total == 0 ? recentAvailability : 0.6 * recentAvailability + 0.4 * priorSuccessRate);
        sample.setLatencyScore(Math.max(0, 100 - sample.getLatencyMs() / 25.0));
        sample.setErrorScore(priorSuccessRate);
        sample.setSyncScore(100);
        sample.setHealthScore(score(sample));
        if ("HEALTHY".equals(sample.getStatus()) && sample.getLatencyMs() > 1500) sample.setStatus("DEGRADED");
        return sample;
    }

    private double score(HealthSample sample) {
        return Math.round((0.35 * sample.getAvailabilityScore() + 0.30 * sample.getLatencyScore()
                + 0.20 * sample.getErrorScore() + 0.15 * sample.getSyncScore()) * 100.0) / 100.0;
    }

    private String safeErrorType(Exception error) {
        if (error instanceof RestClientException) return "provider unreachable or returned an HTTP error";
        return error.getClass().getSimpleName();
    }

    private static ProviderHealthResponse toResponse(HealthSample sample) {
        return new ProviderHealthResponse(sample.getProviderId(), sample.getProviderName(), sample.getNetworkCode(),
                sample.getStatus(), sample.getLatencyMs(), sample.getBlockHeight(), sample.getFinalizedHeight(),
                sample.getBlockLag(), sample.getChainIdentity(), sample.getHeadHash(), sample.getHeadAgeSeconds(),
                sample.getAvailabilityScore(), sample.getLatencyScore(), sample.getErrorScore(), sample.getSyncScore(),
                sample.getHealthScore(), sample.getErrorMessage(), sample.getCheckedAt());
    }
}
