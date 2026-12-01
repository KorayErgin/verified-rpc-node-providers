package com.example.custody.routing.service;

import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.service.HealthCheckService;
import com.example.custody.network.RpcRequestDescriptor;
import com.example.custody.provider.dto.ProviderResponse;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.routing.dto.RoutingPlan;
import com.example.custody.routing.dto.RoutingPolicyRequest;
import com.example.custody.routing.dto.RoutingPolicyResponse;
import com.example.custody.routing.entity.RoutingPolicy;
import com.example.custody.routing.repository.RoutingPolicyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class RoutingService {
    public static final List<String> STRATEGIES = List.of("PRIORITY");
    private static final long POLICY_CACHE_TTL_NANOS = 5_000_000_000L;
    private final RoutingPolicyRepository policyRepository;
    private final HealthCheckService healthCheckService;
    private final ProviderService providerService;
    private final ProviderCircuitBreaker circuitBreaker;
    private final ConcurrentHashMap<String, CachedPolicy> policyCache = new ConcurrentHashMap<>();

    @Transactional(readOnly = true)
    public List<RoutingPolicyResponse> listPolicies() {
        Map<String, RoutingPolicy> stored = policyRepository.findAll().stream().collect(Collectors.toMap(RoutingPolicy::getNetworkCode, Function.identity()));
        LinkedHashSet<String> networks = providerService.findAll().stream().map(ProviderResponse::networkCode).collect(Collectors.toCollection(LinkedHashSet::new));
        networks.addAll(stored.keySet());
        return networks.stream().map(network -> RoutingPolicyResponse.from(stored.getOrDefault(network, defaultPolicy(network)))).toList();
    }

    @Transactional
    public RoutingPolicyResponse savePolicy(String networkCode, RoutingPolicyRequest request) {
        String strategy = request.strategy() == null ? "PRIORITY" : request.strategy().toUpperCase();
        if (!STRATEGIES.contains(strategy)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported routing strategy");
        }
        if (request.maxLatencyMs() < 100 || request.maxLatencyMs() > 30000 || request.maxBlockLag() < 0 || request.maxBlockLag() > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Routing limits are outside the supported range");
        }
        int minimumHealthyProviders = request.minimumHealthyProviders() == null ? 2 : request.minimumHealthyProviders();
        if (minimumHealthyProviders < 2 || minimumHealthyProviders > 10) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "minimumHealthyProviders must be between 2 and 10");
        }
        RoutingPolicy policy = policyRepository.findByNetworkCode(networkCode).orElseGet(() -> new RoutingPolicy(
                networkCode, strategy, request.maxLatencyMs(), request.maxBlockLag(),
                request.failoverEnabled(), minimumHealthyProviders));
        policy.setStrategy(strategy);
        policy.setMaxLatencyMs(request.maxLatencyMs());
        policy.setMaxBlockLag(request.maxBlockLag());
        policy.setFailoverEnabled(request.failoverEnabled());
        policy.setMinimumHealthyProviders(minimumHealthyProviders);
        RoutingPolicy saved = policyRepository.save(policy);
        policyCache.put(networkCode, new CachedPolicy(saved, System.nanoTime()));
        return RoutingPolicyResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public RoutingPlan plan(String networkCode, List<Provider> configuredCandidates,
                            RpcRequestDescriptor request, int payloadBytes) {
        return buildPlan(networkCode, configuredCandidates, request, payloadBytes, false);
    }

    @Transactional(readOnly = true)
    public RoutingPlan verificationPlan(String networkCode, List<Provider> configuredCandidates,
                                        RpcRequestDescriptor request, int payloadBytes) {
        return buildPlan(networkCode, configuredCandidates, request, payloadBytes, true);
    }

    private RoutingPlan buildPlan(String networkCode, List<Provider> configuredCandidates,
                                  RpcRequestDescriptor request, int payloadBytes, boolean keepAllCandidates) {
        RoutingPolicy policy = policyFor(networkCode);
        if (configuredCandidates.isEmpty())
            return new RoutingPlan(policy.getStrategy(), "No enabled endpoints", policy.isFailoverEnabled(),
                    policy.getMinimumHealthyProviders(), 0, true, List.of());

        List<Provider> capableCandidates = configuredCandidates.stream().filter(provider ->
                (!request.batch() || provider.isBatchCapable())
                        && (!request.requiresArchive() || provider.isArchiveCapable())
                        && (!request.requiresDebug() || provider.isDebugCapable())
                        && (!request.requiresWebSocket() || provider.isWebSocketCapable())
                        && payloadBytes <= provider.getMaxRequestBytes()
                        && circuitBreaker.isAvailable(provider.getId())).toList();
        if (capableCandidates.isEmpty()) {
            return new RoutingPlan(policy.getStrategy(), "No provider satisfies request capabilities",
                    policy.isFailoverEnabled(), policy.getMinimumHealthyProviders(), 0, true, List.of());
        }
        Map<Long, HealthSample> health = capableCandidates.stream().map(provider -> healthCheckService.latestSnapshot(provider.getId())).filter(Objects::nonNull).collect(Collectors.toMap(HealthSample::getProviderId, Function.identity()));
        List<Provider> eligible = new ArrayList<>(capableCandidates.stream().filter(provider -> {
            HealthSample sample = health.get(provider.getId());
            if (sample == null) return false;
            if (sample.getCheckedAt() == null || sample.getCheckedAt().isBefore(Instant.now().minusSeconds(60)))
                return false;
            if (!"HEALTHY".equals(sample.getStatus())) return false;
            if (sample.getLatencyMs() != null && sample.getLatencyMs() > policy.getMaxLatencyMs()) return false;
            if (sample.getHeadAgeSeconds() != null && sample.getHeadAgeSeconds() > 1800) return false;
            return sample.getBlockLag() == null || sample.getBlockLag() <= policy.getMaxBlockLag();
        }).toList());

        if (eligible.size() < policy.getMinimumHealthyProviders()) {
            String reason = "Only " + eligible.size() + " healthy providers; policy requires "
                    + policy.getMinimumHealthyProviders();
            return new RoutingPlan(policy.getStrategy(), reason, policy.isFailoverEnabled(),
                    policy.getMinimumHealthyProviders(), eligible.size(), true, List.of());
        }
        String reason = "Healthy providers selected in configured priority order";
        eligible.sort(Comparator.comparingInt(Provider::getPriority).thenComparing(Provider::getId));
        if (!keepAllCandidates && !policy.isFailoverEnabled() && eligible.size() > 1)
            eligible = new ArrayList<>(eligible.subList(0, 1));
        return new RoutingPlan(policy.getStrategy(), reason, policy.isFailoverEnabled(),
                policy.getMinimumHealthyProviders(), eligible.size(), false, List.copyOf(eligible));
    }

    private Comparator<Provider> comparatorFor(String strategy, Map<Long, HealthSample> health) {
        Comparator<Provider> healthState = Comparator.comparingInt(provider -> statusRank(health.get(provider.getId())));
        return switch (strategy) {
            case "PRIORITY" -> Comparator.comparingInt(Provider::getPriority);
            case "LOWEST_LATENCY" -> healthState.thenComparingLong(provider -> latency(health.get(provider.getId())));
            case "MOST_RELIABLE" ->
                    healthState.thenComparing(Comparator.comparingDouble((Provider provider) -> availability(health.get(provider.getId()))).reversed());
            default ->
                    healthState.thenComparing(Comparator.comparingDouble((Provider provider) -> healthScore(health.get(provider.getId()))).reversed());
        };
    }

    private int statusRank(HealthSample sample) {
        if (sample == null) return 1;
        return switch (sample.getStatus()) {
            case "HEALTHY" -> 0;
            case "DEGRADED" -> 1;
            default -> 2;
        };
    }

    private long latency(HealthSample sample) {
        return sample == null || sample.getLatencyMs() == null ? Long.MAX_VALUE : sample.getLatencyMs();
    }

    private double availability(HealthSample sample) {
        return sample == null ? 0 : sample.getAvailabilityScore();
    }

    private double healthScore(HealthSample sample) {
        return sample == null ? 0 : sample.getHealthScore();
    }

    private RoutingPolicy defaultPolicy(String networkCode) {
        return new RoutingPolicy(networkCode, "PRIORITY", 3000, 3, true, 2);
    }

    public RoutingPolicy policySnapshot(String networkCode) {
        return policyFor(networkCode);
    }

    private RoutingPolicy policyFor(String networkCode) {
        long now = System.nanoTime();
        CachedPolicy cached = policyCache.compute(networkCode, (network, current) -> {
            if (current != null && now - current.cachedAtNanos() < POLICY_CACHE_TTL_NANOS) return current;
            RoutingPolicy policy = policyRepository.findByNetworkCode(network).orElseGet(() -> defaultPolicy(network));
            return new CachedPolicy(policy, now);
        });
        return cached.policy();
    }

    private record CachedPolicy(RoutingPolicy policy, long cachedAtNanos) {
    }
}
