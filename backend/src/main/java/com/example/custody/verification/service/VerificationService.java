package com.example.custody.verification.service;

import com.example.custody.chainsync.service.FinalizedChainSyncCoordinator;
import com.example.custody.network.*;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.routing.dto.RoutingPlan;
import com.example.custody.routing.entity.RoutingPolicy;
import com.example.custody.routing.service.ProviderCircuitBreaker;
import com.example.custody.routing.service.RoutingService;
import com.example.custody.utxosync.service.BitcoinHeaderSyncCoordinator;
import com.example.custody.verification.dto.VerificationObservation;
import com.example.custody.verification.dto.VerificationResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class VerificationService {
    private final ProviderService providerService;
    private final RoutingService routingService;
    private final NetworkRpcAdapterRegistry networkAdapters;
    private final RpcTransportService rpcTransportService;
    private final ProviderCircuitBreaker circuitBreaker;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor;

    public VerificationResponse verify(String networkCode, String payload, RpcRequestDescriptor descriptor,
                                       String requestId, Long deadlineEpochMs) {
        return verify(networkCode, payload, descriptor, requestId, deadlineEpochMs, VerificationContext.defaults());
    }

    public VerificationResponse verify(String networkCode, String payload, RpcRequestDescriptor descriptor,
                                       String requestId, Long deadlineEpochMs, VerificationContext context) {
        if (!descriptor.methodClass().isReadOnly()) {
            throw new IllegalArgumentException("Only read RPC methods can be verified");
        }
        VerificationContext options = context == null ? VerificationContext.defaults() : context;
        List<Provider> configured = scopeProviders(
                providerService.findEnabledByNetwork(networkCode), options);
        RoutingPlan plan = routingService.verificationPlan(networkCode, configured, descriptor,
                payload.getBytes(StandardCharsets.UTF_8).length);
        RoutingPolicy policy = routingService.policySnapshot(networkCode);
        int required = resolveRequired(options, policy, plan.candidates().size());
        if (required < 1
                || plan.candidates().isEmpty()
                || plan.candidates().size() < required) {
            return response(requestId, networkCode, descriptor, "INSUFFICIENT_QUORUM", required,
                    plan.eligibleProviderCount(), 0, 0, null, List.of());
        }

        long deadline = deadlineEpochMs == null ? System.currentTimeMillis() + 10_000 : deadlineEpochMs;
        long remaining = Math.max(1, deadline - System.currentTimeMillis());
        List<CompletableFuture<ProviderResult>> futures = plan.candidates().stream()
                .map(provider -> CompletableFuture.supplyAsync(
                                () -> query(provider, payload), executor)
                        .completeOnTimeout(ProviderResult.timeout(provider.getId()), remaining, TimeUnit.MILLISECONDS))
                .toList();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        List<ProviderResult> results = futures.stream().map(CompletableFuture::join).toList();
        List<ProviderResult> successful = results.stream().filter(ProviderResult::successful).toList();

        Quorum quorum = networkAdapters.usesHeightQuorum(networkCode, descriptor)
                ? heightQuorum(networkCode, successful, policy.getMaxBlockLag())
                : exactQuorum(successful);
        String status = quorum.count() >= required
                ? "VERIFIED"
                : successful.size() >= required ? "DISAGREEMENT" : "INSUFFICIENT_QUORUM";
        List<VerificationObservation> observations = results.stream().map(ProviderResult::toObservation).toList();
        return response(requestId, networkCode, descriptor, status, required, plan.candidates().size(),
                results.size(), quorum.count(), quorum.result(), observations);
    }

    private List<Provider> scopeProviders(List<Provider> configured, VerificationContext options) {
        List<Provider> scoped = configured;
        if (options.allowedProviderIds() != null) {
            Set<Long> allowed = options.allowedProviderIds();
            scoped = configured.stream().filter(provider -> allowed.contains(provider.getId())).toList();
        }
        if (!options.onePerOperator()) return scoped;
        return scoped.stream().collect(java.util.stream.Collectors.toMap(
                        provider -> {
                            String key = provider.getOperatorKey();
                            if (key == null || key.isBlank()) return "provider:" + provider.getId();
                            return key.toLowerCase(Locale.ROOT);
                        },
                        provider -> provider,
                        (first, ignored) -> first,
                        LinkedHashMap::new))
                .values().stream().toList();
    }

    private int resolveRequired(VerificationContext options, RoutingPolicy policy, int candidateCount) {
        if (options.liveSyncThreshold()) {
            if (candidateCount < 1) return 2;
            return options.onePerOperator()
                    ? FinalizedChainSyncCoordinator.requiredAgreement(candidateCount)
                    : BitcoinHeaderSyncCoordinator.requiredAgreement(candidateCount);
        }
        if (options.requiredAgreement() != null) return options.requiredAgreement();
        return policy.getMinimumHealthyProviders();
    }

    private ProviderResult query(Provider provider, String payload) {
        long started = System.nanoTime();
        try {
            JsonNode response = objectMapper.readTree(rpcTransportService.post(provider, payload));
            long latency = (System.nanoTime() - started) / 1_000_000;
            if (response == null || (!response.isObject() && !response.isArray())) {
                circuitBreaker.failure(provider.getId());
                return ProviderResult.failed(provider.getId(), latency, "INVALID_UPSTREAM_RESPONSE");
            }
            if (containsRpcError(response)) {
                circuitBreaker.success(provider.getId());
                return ProviderResult.failed(provider.getId(), latency, "UPSTREAM_RPC_ERROR");
            }
            circuitBreaker.success(provider.getId());
            JsonNode comparable = response.isArray() ? response : response.path("result");
            return ProviderResult.success(provider.getId(), latency, comparable, digest(canonical(comparable)));
        } catch (Exception error) {
            circuitBreaker.failure(provider.getId());
            String code = error instanceof RpcTransportException transport
                    ? transport.code() : "INVALID_UPSTREAM_RESPONSE";
            return ProviderResult.failed(provider.getId(), (System.nanoTime() - started) / 1_000_000, code);
        }
    }

    private Quorum exactQuorum(List<ProviderResult> successful) {
        Map<String, List<ProviderResult>> groups = new LinkedHashMap<>();
        successful.forEach(result -> groups.computeIfAbsent(result.digest(), ignored -> new ArrayList<>()).add(result));
        List<ProviderResult> winner = groups.values().stream().max(Comparator.comparingInt(List::size))
                .orElse(List.of());
        return winner.isEmpty() ? new Quorum(0, null) : new Quorum(winner.size(), winner.get(0).result());
    }

    private Quorum heightQuorum(String networkCode, List<ProviderResult> successful, long tolerance) {
        List<HeightResult> heights = successful.stream().map(result -> {
            try {
                JsonNode wrapper = objectMapper.createObjectNode().set("result", result.result());
                return new HeightResult(networkAdapters.extractVerificationHeight(networkCode, wrapper), result);
            } catch (Exception ignored) {
                return null;
            }
        }).filter(Objects::nonNull).sorted(Comparator.comparingLong(HeightResult::height)).toList();
        List<HeightResult> winner = List.of();
        for (int left = 0; left < heights.size(); left++) {
            int right = left;
            while (right + 1 < heights.size()
                    && heights.get(right + 1).height() - heights.get(left).height() <= tolerance) right++;
            if (right - left + 1 > winner.size()) winner = heights.subList(left, right + 1);
        }
        if (winner.isEmpty()) return new Quorum(0, null);
        HeightResult median = winner.get(winner.size() / 2);
        return new Quorum(winner.size(), median.providerResult().result());
    }

    private boolean containsRpcError(JsonNode response) {
        if (response.isArray()) {
            for (JsonNode item : response) if (isPresentError(item)) return true;
            return false;
        }
        return isPresentError(response);
    }

    private boolean isPresentError(JsonNode response) {
        if (response == null || !response.isObject()) return false;
        JsonNode error = response.get("error");
        return error != null && !error.isNull();
    }

    private JsonNode canonical(JsonNode value) {
        if (value == null || value.isValueNode()) return value;
        if (value.isArray()) {
            ArrayNode array = objectMapper.createArrayNode();
            value.forEach(item -> array.add(canonical(item)));
            return array;
        }
        ObjectNode object = objectMapper.createObjectNode();
        List<String> fields = new ArrayList<>();
        value.fieldNames().forEachRemaining(fields::add);
        fields.stream().sorted().forEach(field -> object.set(field, canonical(value.get(field))));
        return object;
    }

    private String digest(JsonNode value) throws Exception {
        byte[] bytes = objectMapper.writeValueAsBytes(value);
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private VerificationResponse response(String requestId, String networkCode, RpcRequestDescriptor descriptor,
                                          String status, int required, int eligible, int responded, int agreement,
                                          JsonNode result, List<VerificationObservation> observations) {
        return new VerificationResponse(requestId, networkCode, descriptor.methodLabel(),
                descriptor.methodClass().name(), status, required, eligible, responded,
                agreement, result, observations);
    }

    private record Quorum(int count, JsonNode result) {
    }

    private record HeightResult(long height, ProviderResult providerResult) {
    }

    private record ProviderResult(Long providerId, Long latencyMs, JsonNode result, String digest,
                                  String errorCode, boolean successful) {
        static ProviderResult success(Long providerId, long latency, JsonNode result, String digest) {
            return new ProviderResult(providerId, latency, result, digest, null, true);
        }

        static ProviderResult failed(Long providerId, long latency, String errorCode) {
            return new ProviderResult(providerId, latency, null, null, errorCode, false);
        }

        static ProviderResult timeout(Long providerId) {
            return failed(providerId, 0, "VERIFY_DEADLINE_EXCEEDED");
        }

        VerificationObservation toObservation() {
            return new VerificationObservation(providerId, successful ? "SUCCESS" : "FAILED",
                    latencyMs, digest, errorCode);
        }
    }
}
