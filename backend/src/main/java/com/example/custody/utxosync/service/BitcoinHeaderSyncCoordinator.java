package com.example.custody.utxosync.service;

import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.repository.HealthSampleRepository;
import com.example.custody.network.RpcTransportException;
import com.example.custody.network.RpcTransportService;
import com.example.custody.operations.service.OperationalEventService;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.utxosync.entity.UtxoBlockHeader;
import com.example.custody.utxosync.entity.UtxoHeaderObservation;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.entity.UtxoSyncState;
import com.example.custody.utxosync.repository.UtxoBlockHeaderRepository;
import com.example.custody.utxosync.repository.UtxoHeaderObservationRepository;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import com.example.custody.utxosync.repository.UtxoSyncStateRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class BitcoinHeaderSyncCoordinator {
    private static final Duration LEASE_DURATION = Duration.ofSeconds(45);
    private static final long REQUEST_TIMEOUT_MS = 10_000;

    private final UtxoSyncStore store;
    private final UtxoSyncPolicyRepository policies;
    private final UtxoSyncStateRepository states;
    private final UtxoBlockHeaderRepository headers;
    private final UtxoHeaderObservationRepository observations;
    private final OperationalEventService operationalEvents;
    private final ProviderService providerService;
    private final HealthSampleRepository healthSamples;
    private final RpcTransportService transport;
    private final ObjectMapper objectMapper;
    @Qualifier("utxoSyncExecutor")
    private final ExecutorService executor;
    private final String owner = UUID.randomUUID().toString();

    @Scheduled(fixedDelayString = "${app.utxo-sync.coordinator-delay-ms:5000}")
    public void scheduledSync() {
        UtxoSyncPolicy.SUPPORTED_NETWORKS.forEach(store::ensureInitialized);
        policies.findAll().stream()
                .filter(policy -> UtxoSyncPolicy.SUPPORTED_NETWORKS.contains(policy.getNetworkCode()))
                .filter(UtxoSyncPolicy::isEnabled)
                .forEach(policy -> {
                    UtxoSyncState snapshot = states.findByNetworkCode(policy.getNetworkCode()).orElseThrow();
                    if (snapshot.getLastCycleAt() == null
                            || !snapshot.getLastCycleAt().plusMillis(policy.getPollIntervalMs()).isAfter(Instant.now()))
                        syncOnce(policy);
                });
    }

    public void syncOnce(UtxoSyncPolicy policy) {
        String network = policy.getNetworkCode();
        if (!store.acquireLease(network, owner, LEASE_DURATION)) return;
        try {
            List<Provider> providers = eligibleProviders(policy);
            if (providers.isEmpty()) throw new SyncException("INSUFFICIENT_HEALTHY_PROVIDERS");
            int requiredAgreement = requiredAgreement(providers.size());
            store.recordQuorumContext(network, owner, providers.size(), requiredAgreement);
            if (providers.size() < 2) throw new SyncException("INSUFFICIENT_HEALTHY_PROVIDERS");

            UtxoSyncState state = states.findByNetworkCode(network).orElseThrow();
            reconcileTip(policy, state, providers, requiredAgreement);
            state = states.findByNetworkCode(network).orElseThrow();

            List<Long> heights = parallel(providers, provider -> queryLong(provider, "getblockcount", List.of()))
                    .stream().filter(RpcValue::successful).map(result -> (Long) result.value())
                    .sorted(Comparator.reverseOrder()).toList();
            if (heights.size() < requiredAgreement) throw new SyncException("INSUFFICIENT_HEIGHT_QUORUM");
            long target = heights.get(requiredAgreement - 1);
            long end = Math.min(target, state.getTipHeight() + policy.getBatchSize());

            for (long height = state.getTipHeight() + 1; height <= end; height++) {
                syncHeight(policy, providers, height, requiredAgreement);
                store.renewLease(network, owner, LEASE_DURATION);
            }
            UtxoSyncState completed = states.findByNetworkCode(network).orElseThrow();
            store.updateStatus(network, owner, completed.getTipHeight() >= target ? "SYNCED" : "SYNCING", null);
        } catch (Exception error) {
            String errorCode = stableError(error);
            store.updateStatus(network, owner, "DEGRADED", errorCode);
            operationalEvents.record("CHAIN_SYNC", "SYNC_CYCLE_FAILED", "ERROR", "FAILED",
                    network, null, null, null, null, null, errorCode,
                    null, null, null, null);
        }
    }

    private void syncHeight(UtxoSyncPolicy policy, List<Provider> providers, long height, int requiredAgreement) {
        String runId = UUID.randomUUID().toString();
        List<RpcValue> hashResults = parallel(providers,
                provider -> queryText(provider, "getblockhash", List.of(height)));
        Quorum hashQuorum = quorum(hashResults, requiredAgreement);
        hashResults.forEach(result -> recordObservation(policy.getNetworkCode(), height, runId, "BLOCK_HASH",
                result, hashQuorum == null ? null : hashQuorum.value()));
        if (hashQuorum == null) throw new SyncException("BLOCK_HASH_DISAGREEMENT");

        List<Provider> agreeing = hashResults.stream()
                .filter(result -> result.successful() && hashQuorum.value().equals(result.value()))
                .map(RpcValue::provider).toList();
        List<RpcValue> rawResults = parallel(agreeing,
                provider -> queryText(provider, "getblockheader", List.of(hashQuorum.value(), false)));
        Quorum rawQuorum = quorum(rawResults, requiredAgreement);
        String expectedDigest = rawQuorum == null ? null : digest(rawQuorum.value());
        rawResults.forEach(result -> recordObservation(policy.getNetworkCode(), height, runId, "RAW_HEADER",
                result, expectedDigest));
        if (rawQuorum == null) throw new SyncException("RAW_HEADER_DISAGREEMENT");
        store.accept(policy.getNetworkCode(), height, hashQuorum.value(), rawQuorum.value(),
                rawQuorum.count(), owner);
        operationalEvents.record("CHAIN_SYNC", "QUORUM_ACCEPTED", "INFO", "ACCEPTED",
                policy.getNetworkCode(), null, null, null, runId, height, null,
                null, providers.size(), requiredAgreement, rawQuorum.count());
    }

    private void recordObservation(String networkCode, long height, String runId, String phase,
                                   RpcValue result, String expectedValue) {
        String observed = result.successful() ? String.valueOf(result.value()) : null;
        String observedHash = "BLOCK_HASH".equals(phase) ? observed : null;
        String rawDigest = "RAW_HEADER".equals(phase) && observed != null ? digest(observed) : null;
        String comparable = "BLOCK_HASH".equals(phase) ? observedHash : rawDigest;
        String verdict = !result.successful() ? "ERROR"
                : expectedValue == null ? "DISAGREEMENT"
                : expectedValue.equals(comparable) ? "MATCH" : "MISMATCH";
        observations.save(new UtxoHeaderObservation(networkCode, height, result.provider().getId(),
                result.provider().getName(), runId, phase, observedHash, rawDigest, expectedValue, verdict,
                result.successful() ? "OBSERVED" : "FAILED", result.errorCode(), result.latencyMs()));
        operationalEvents.record("CHAIN_SYNC", "PROVIDER_OBSERVATION",
                "MATCH".equals(verdict) ? "INFO" : "WARNING", verdict, networkCode,
                result.provider().getId(), result.provider().getName(), null, runId, height,
                result.errorCode(), result.latencyMs(), null, null, null);
    }

    private void reconcileTip(UtxoSyncPolicy policy, UtxoSyncState state, List<Provider> providers,
                              int requiredAgreement) {
        if (state.getTipHeight() == 0) return;
        Quorum current = quorum(parallel(providers,
                provider -> queryText(provider, "getblockhash", List.of(state.getTipHeight()))),
                requiredAgreement);
        if (current == null) throw new SyncException("TIP_QUORUM_UNAVAILABLE");
        if (state.getTipHash().equals(current.value())) return;

        long floor = Math.max(0, state.getTipHeight() - policy.getReorgLookback());
        for (long height = state.getTipHeight() - 1; height >= floor; height--) {
            long candidateHeight = height;
            Quorum observed = quorum(parallel(providers,
                    provider -> queryText(provider, "getblockhash", List.of(candidateHeight))),
                    requiredAgreement);
            Optional<UtxoBlockHeader> local = headers
                    .findByNetworkCodeAndBlockHeightAndCanonicalTrue(policy.getNetworkCode(), candidateHeight);
            if (observed != null && local.isPresent() && local.get().getBlockHash().equals(observed.value())) {
                store.rollback(policy.getNetworkCode(), candidateHeight, owner);
                return;
            }
        }
        throw new SyncException("REORG_EXCEEDS_LOOKBACK");
    }

    private List<Provider> eligibleProviders(UtxoSyncPolicy policy) {
        Instant freshAfter = Instant.now().minusMillis(policy.getStaleAfterMs());
        List<Provider> healthy = providerService.findEnabledByNetwork(policy.getNetworkCode()).stream()
                .filter(provider -> policy.getProviderIds().contains(provider.getId()))
                .filter(provider -> provider.getOperatorKey() != null && !provider.getOperatorKey().isBlank())
                .filter(provider -> healthSamples.findTopByProviderIdOrderByCheckedAtDesc(provider.getId())
                        .filter(sample -> sample.getCheckedAt().isAfter(freshAfter))
                        .map(HealthSample::getStatus).filter("HEALTHY"::equals).isPresent())
                .sorted(Comparator.comparingInt(Provider::getPriority).thenComparing(Provider::getId))
                .toList();
        return onePerOperator(healthy);
    }

    static List<Provider> onePerOperator(List<Provider> providers) {
        return providers.stream().collect(java.util.stream.Collectors.toMap(
                        provider -> provider.getOperatorKey().toLowerCase(Locale.ROOT),
                        provider -> provider,
                        (first, ignored) -> first,
                        LinkedHashMap::new))
                .values().stream().toList();
    }

    private List<RpcValue> parallel(List<Provider> providers, RpcQuery query) {
        List<CompletableFuture<RpcValue>> futures = providers.stream()
                .map(provider -> CompletableFuture.supplyAsync(() -> query.call(provider), executor)
                        .completeOnTimeout(RpcValue.failed(provider, 0, "UPSTREAM_TIMEOUT"),
                                REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                .toList();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        return futures.stream().map(CompletableFuture::join).toList();
    }

    private RpcValue queryText(Provider provider, String method, List<?> params) {
        return query(provider, method, params, false);
    }

    private RpcValue queryLong(Provider provider, String method, List<?> params) {
        return query(provider, method, params, true);
    }

    private RpcValue query(Provider provider, String method, List<?> params, boolean number) {
        long started = System.nanoTime();
        try {
            String payload = objectMapper.writeValueAsString(Map.of(
                    "jsonrpc", "2.0", "id", 1, "method", method, "params", params));
            JsonNode response = objectMapper.readTree(transport.post(provider, payload));
            if (response.has("error") || response.path("result").isMissingNode() || response.path("result").isNull())
                return RpcValue.failed(provider, elapsed(started), "UPSTREAM_RPC_ERROR");
            Object value = number ? response.path("result").longValue() : response.path("result").asText();
            return RpcValue.success(provider, elapsed(started), value);
        } catch (Exception error) {
            String code = error instanceof RpcTransportException transportError
                    ? transportError.code() : "INVALID_UPSTREAM_RESPONSE";
            return RpcValue.failed(provider, elapsed(started), code);
        }
    }

    private Quorum quorum(List<RpcValue> values, int required) {
        Map<String, List<RpcValue>> groups = new LinkedHashMap<>();
        values.stream().filter(RpcValue::successful).forEach(result ->
                groups.computeIfAbsent(String.valueOf(result.value()), ignored -> new ArrayList<>()).add(result));
        List<RpcValue> winner = groups.values().stream().max(Comparator
                .<List<RpcValue>>comparingInt(List::size)
                .thenComparing(group -> String.valueOf(group.get(0).value()))).orElse(List.of());
        return winner.size() < required ? null : new Quorum(String.valueOf(winner.get(0).value()), winner.size());
    }

    private long elapsed(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    /** Strict majority: 3 providers → 2/3, 4 → 3/4. At least 2 healthy providers required to advance. */
    public static int requiredAgreement(int activeProviders) {
        if (activeProviders < 1) throw new IllegalArgumentException("At least one active provider is required");
        return Math.max(2, activeProviders / 2 + 1);
    }

    private String stableError(Exception error) {
        return error instanceof SyncException ? error.getMessage() : "SYNC_INTERNAL_ERROR";
    }

    private String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    @FunctionalInterface
    private interface RpcQuery {
        RpcValue call(Provider provider);
    }

    private record RpcValue(Provider provider, long latencyMs, Object value, String errorCode,
                            boolean successful) {
        static RpcValue success(Provider provider, long latencyMs, Object value) {
            return new RpcValue(provider, latencyMs, value, null, true);
        }

        static RpcValue failed(Provider provider, long latencyMs, String errorCode) {
            return new RpcValue(provider, latencyMs, null, errorCode, false);
        }
    }

    private record Quorum(String value, int count) {
    }

    private static class SyncException extends RuntimeException {
        SyncException(String code) {
            super(code);
        }
    }
}
