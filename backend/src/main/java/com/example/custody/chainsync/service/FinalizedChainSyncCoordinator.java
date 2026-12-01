package com.example.custody.chainsync.service;

import com.example.custody.chainsync.entity.ChainCheckpointObservation;
import com.example.custody.chainsync.entity.ChainSyncPolicy;
import com.example.custody.chainsync.entity.ChainSyncState;
import com.example.custody.chainsync.repository.ChainCheckpointObservationRepository;
import com.example.custody.chainsync.repository.ChainSyncPolicyRepository;
import com.example.custody.chainsync.repository.ChainSyncStateRepository;
import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.repository.HealthSampleRepository;
import com.example.custody.operations.service.OperationalEventService;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class FinalizedChainSyncCoordinator {
    private static final Duration LEASE_DURATION = Duration.ofSeconds(45);
    private static final long REQUEST_TIMEOUT_MS = 10_000;
    /** Bound consecutive Solana slot skips to limit confirmation-delay under majority. */
    public static final int MAX_CONSECUTIVE_SKIPS = 32;

    private final ChainSyncStore store;
    private final ChainSyncPolicyRepository policies;
    private final ChainSyncStateRepository states;
    private final ChainCheckpointObservationRepository observations;
    private final OperationalEventService operationalEvents;
    private final ProviderService providerService;
    private final HealthSampleRepository healthSamples;
    private final FinalizedCheckpointClient client;
    @Qualifier("utxoSyncExecutor")
    private final ExecutorService executor;
    private final String owner = UUID.randomUUID().toString();
    private final Map<String, Integer> consecutiveSkips = new ConcurrentHashMap<>();

    @Scheduled(fixedDelayString = "${app.chain-sync.coordinator-delay-ms:5000}")
    public void scheduledSync() {
        ChainSyncPolicy.SUPPORTED_NETWORKS.forEach(store::ensureInitialized);
        policies.findAll().stream().filter(ChainSyncPolicy::isEnabled).forEach(policy -> {
            ChainSyncState state = states.findByNetworkCode(policy.getNetworkCode()).orElseThrow();
            if (state.getLastCycleAt() == null
                    || !state.getLastCycleAt().plusMillis(policy.getPollIntervalMs()).isAfter(Instant.now()))
                syncOnce(policy);
        });
    }

    public void syncOnce(ChainSyncPolicy policy) {
        String network = policy.getNetworkCode();
        if (!store.acquireLease(network, owner, LEASE_DURATION)) return;
        try {
            List<Provider> providers = eligibleProviders(policy);
            int required = requiredAgreement(Math.max(1, providers.size()));
            store.recordQuorumContext(network, owner, providers.size(), required);
            // Policy may list 3+ operators; runtime continues on strict majority of currently healthy ones (2/2 when one is down).
            if (providers.size() < 2) throw new SyncFailure("INSUFFICIENT_INDEPENDENT_OPERATORS");

            String runId = UUID.randomUUID().toString();
            List<RpcResult> latestResults = parallel(providers, provider -> fetchLatest(provider, network));
            Quorum latest = quorum(latestResults, required);
            recordObservations(network, runId, "FINALIZED_HEAD", latestResults, latest);
            if (latest == null || latest.fetch().checkpoint().isEmpty())
                throw new SyncFailure("FINALIZED_HEAD_DISAGREEMENT");

            CheckpointCandidate target = latest.fetch().checkpoint().orElseThrow();
            ChainSyncState state = states.findByNetworkCode(network).orElseThrow();
            if (state.getTipHeight() < 0) {
                String bootstrap = policy.getBootstrapCheckpointHash();
                if (bootstrap == null || bootstrap.isBlank())
                    throw new SyncFailure("BOOTSTRAP_CHECKPOINT_HASH_REQUIRED");
                if (!bootstrap.equalsIgnoreCase(target.hash()))
                    throw new SyncFailure("BOOTSTRAP_CHECKPOINT_HASH_MISMATCH");
                store.accept(network, target, latest.count(), owner);
                accepted(network, runId, target.height(), providers.size(), required, latest.count());
            } else {
                if (target.height() < state.getTipHeight())
                    throw new SyncFailure("FINALIZED_HEAD_REGRESSION");
                if (target.height() == state.getTipHeight() && !target.hash().equals(state.getTipHash()))
                    throw new SyncFailure("FINALIZED_CHECKPOINT_CONFLICT");
                long end = Math.min(target.height(), state.getCursorHeight() + policy.getBatchSize());
                for (long height = state.getCursorHeight() + 1; height <= end; height++) {
                    syncHeight(policy, providers, height, required, runId);
                    store.renewLease(network, owner, LEASE_DURATION);
                }
            }
            ChainSyncState completed = states.findByNetworkCode(network).orElseThrow();
            store.updateStatus(network, owner,
                    completed.getCursorHeight() >= target.height() ? "SYNCED" : "SYNCING", null);
        } catch (Exception error) {
            String code = stableError(error);
            store.updateStatus(network, owner, "DEGRADED", code);
            operationalEvents.record("CHAIN_SYNC", "FINALIZED_SYNC_CYCLE_FAILED", "ERROR", "FAILED",
                    network, null, null, null, null, null, code,
                    null, null, null, null);
        }
    }

    private void syncHeight(ChainSyncPolicy policy, List<Provider> providers, long height,
                            int required, String runId) {
        List<RpcResult> results = parallel(providers,
                provider -> fetchAt(provider, policy.getNetworkCode(), height));
        Quorum winner = quorum(results, required);
        recordObservations(policy.getNetworkCode(), runId, "CHECKPOINT", results, winner);
        if (winner == null) throw new SyncFailure("CHECKPOINT_DISAGREEMENT");
        if (winner.fetch().skipped()) {
            if (!policy.getNetworkCode().startsWith("SOLANA_"))
                throw new SyncFailure("FINALIZED_BLOCK_UNAVAILABLE");
            int skips = consecutiveSkips.merge(policy.getNetworkCode(), 1, Integer::sum);
            if (skips > MAX_CONSECUTIVE_SKIPS) {
                operationalEvents.record("CHAIN_SYNC", "SOLANA_SKIP_LIMIT_EXCEEDED", "ERROR", "FAILED",
                        policy.getNetworkCode(), null, null, null, runId, height,
                        "SOLANA_SKIP_LIMIT_EXCEEDED", null, providers.size(), required, null);
                throw new SyncFailure("SOLANA_SKIP_LIMIT_EXCEEDED");
            }
            if (skips >= MAX_CONSECUTIVE_SKIPS / 2)
                operationalEvents.record("CHAIN_SYNC", "SOLANA_SKIP_SPIKE", "WARNING", "SKIP",
                        policy.getNetworkCode(), null, null, null, runId, height,
                        "SOLANA_SKIP_SPIKE", null, providers.size(), required, skips);
            store.skip(policy.getNetworkCode(), height, owner);
            return;
        }
        CheckpointCandidate candidate = winner.fetch().checkpoint().orElseThrow();
        if (candidate.height() != height) throw new SyncFailure("CHECKPOINT_HEIGHT_MISMATCH");
        consecutiveSkips.put(policy.getNetworkCode(), 0);
        store.accept(policy.getNetworkCode(), candidate, winner.count(), owner);
        accepted(policy.getNetworkCode(), runId, height, providers.size(), required, winner.count());
    }

    private RpcResult fetchLatest(Provider provider, String network) {
        return timed(provider, () -> client.fetchLatest(network, provider));
    }

    private RpcResult fetchAt(Provider provider, String network, long height) {
        return timed(provider, () -> client.fetchAt(network, provider, height));
    }

    private RpcResult timed(Provider provider, FetchCall call) {
        long started = System.nanoTime();
        try {
            return RpcResult.success(provider, elapsed(started), call.fetch());
        } catch (FinalizedCheckpointClient.UpstreamFailure error) {
            return RpcResult.failed(provider, elapsed(started), error.getMessage());
        } catch (Exception error) {
            return RpcResult.failed(provider, elapsed(started), "INVALID_UPSTREAM_RESPONSE");
        }
    }

    private List<RpcResult> parallel(List<Provider> providers, Query query) {
        List<CompletableFuture<RpcResult>> futures = providers.stream()
                .map(provider -> CompletableFuture.supplyAsync(() -> query.call(provider), executor)
                        .completeOnTimeout(RpcResult.failed(provider, 0, "UPSTREAM_TIMEOUT"),
                                REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                .toList();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        return futures.stream().map(CompletableFuture::join).toList();
    }

    private Quorum quorum(List<RpcResult> values, int required) {
        Map<String, List<RpcResult>> groups = new LinkedHashMap<>();
        values.stream().filter(RpcResult::successful).forEach(result ->
                groups.computeIfAbsent(result.fetch().quorumKey(), ignored -> new ArrayList<>()).add(result));
        List<RpcResult> winner = groups.values().stream()
                .max(Comparator.comparingInt(List::size)).orElse(List.of());
        return winner.size() < required ? null : new Quorum(winner.get(0).fetch(), winner.size());
    }

    private void recordObservations(String network, String runId, String phase,
                                    List<RpcResult> results, Quorum quorum) {
        String expected = quorum == null ? null : quorum.fetch().quorumKey();
        for (RpcResult result : results) {
            FinalizedCheckpointClient.Fetch fetch = result.fetch();
            CheckpointCandidate candidate = fetch == null ? null : fetch.checkpoint().orElse(null);
            String actual = fetch == null ? null : fetch.quorumKey();
            String verdict = !result.successful() ? "ERROR"
                    : expected == null ? "DISAGREEMENT"
                    : expected.equals(actual) ? "MATCH" : "MISMATCH";
            observations.save(new ChainCheckpointObservation(network,
                    fetch == null || fetch.height() < 0 ? null : fetch.height(),
                    result.provider().getId(), result.provider().getName(), runId, phase,
                    candidate == null ? null : candidate.hash(),
                    candidate == null ? actual : candidate.digest(), expected,
                    verdict, result.errorCode(), result.latencyMs()));
            operationalEvents.record("CHAIN_SYNC", "PROVIDER_FINALIZED_OBSERVATION",
                    "MATCH".equals(verdict) ? "INFO" : "WARNING", verdict, network,
                    result.provider().getId(), result.provider().getName(), null, runId,
                    fetch == null || fetch.height() < 0 ? null : fetch.height(),
                    result.errorCode(), result.latencyMs(), null, null, null);
        }
    }

    private List<Provider> eligibleProviders(ChainSyncPolicy policy) {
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

    public static List<Provider> onePerOperator(List<Provider> providers) {
        return providers.stream().collect(java.util.stream.Collectors.toMap(
                        provider -> provider.getOperatorKey().toLowerCase(Locale.ROOT),
                        provider -> provider,
                        (first, ignored) -> first,
                        LinkedHashMap::new))
                .values().stream().toList();
    }

    private void accepted(String network, String runId, long height,
                          int active, int required, int count) {
        operationalEvents.record("CHAIN_SYNC", "FINALIZED_CHECKPOINT_ACCEPTED", "INFO", "ACCEPTED",
                network, null, null, null, runId, height, null,
                null, active, required, count);
    }

    /** Strict majority: 3 operators → 2/3, 4 → 3/4. At least 2 healthy operators required to advance. */
    public static int requiredAgreement(int activeProviders) {
        if (activeProviders < 1) throw new IllegalArgumentException("At least one provider is required");
        return Math.max(2, activeProviders / 2 + 1);
    }

    private long elapsed(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    private String stableError(Exception error) {
        if (error instanceof SyncFailure || error instanceof IllegalArgumentException
                || error instanceof IllegalStateException) return error.getMessage();
        return "FINALIZED_SYNC_INTERNAL_ERROR";
    }

    @FunctionalInterface
    private interface Query {
        RpcResult call(Provider provider);
    }

    @FunctionalInterface
    private interface FetchCall {
        FinalizedCheckpointClient.Fetch fetch();
    }

    private record RpcResult(Provider provider, long latencyMs,
                             FinalizedCheckpointClient.Fetch fetch, String errorCode, boolean successful) {
        static RpcResult success(Provider provider, long latency, FinalizedCheckpointClient.Fetch fetch) {
            return new RpcResult(provider, latency, fetch, null, true);
        }

        static RpcResult failed(Provider provider, long latency, String error) {
            return new RpcResult(provider, latency, null, error, false);
        }
    }

    private record Quorum(FinalizedCheckpointClient.Fetch fetch, int count) {
    }

    private static class SyncFailure extends RuntimeException {
        SyncFailure(String code) {
            super(code);
        }
    }
}
