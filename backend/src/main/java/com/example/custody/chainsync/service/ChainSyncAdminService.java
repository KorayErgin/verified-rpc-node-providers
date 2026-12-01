package com.example.custody.chainsync.service;

import com.example.custody.chainsync.entity.ChainSyncPolicy;
import com.example.custody.chainsync.entity.ChainSyncState;
import com.example.custody.chainsync.repository.ChainCheckpointObservationRepository;
import com.example.custody.chainsync.repository.ChainSyncPolicyRepository;
import com.example.custody.chainsync.repository.ChainSyncStateRepository;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.repository.ProviderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ChainSyncAdminService {
    private final ChainSyncStore store;
    private final ChainSyncPolicyRepository policies;
    private final ChainSyncStateRepository states;
    private final ChainCheckpointObservationRepository observations;
    private final ProviderRepository providers;

    @Transactional
    public SyncView get(String networkCode) {
        String network = supported(networkCode);
        ChainSyncPolicy policy = store.ensureInitialized(network);
        return view(policy, states.findByNetworkCode(network).orElseThrow());
    }

    @Transactional
    public SyncView update(String networkCode, SyncPolicyRequest request) {
        String network = supported(networkCode);
        if (request == null) throw bad("Request body is required");
        Set<Long> providerIds = request.providerIds() == null
                ? Set.of() : new LinkedHashSet<>(request.providerIds());
        if (providerIds.size() < 3) throw bad("At least three providers must be selected");
        List<Provider> selected = providers.findAllById(providerIds);
        if (selected.size() != providerIds.size()
                || selected.stream().anyMatch(provider -> !network.equals(provider.getNetworkCode())))
            throw bad("Every selected provider must belong to " + network);
        if (selected.stream().anyMatch(provider ->
                provider.getOperatorKey() == null || provider.getOperatorKey().isBlank()))
            throw bad("Every selected provider must have an operatorKey");
        long operatorCount = selected.stream().map(provider -> provider.getOperatorKey().toLowerCase(Locale.ROOT))
                .distinct().count();
        if (operatorCount < 3)
            throw bad("At least three independent provider operators are required");
        if (request.pollIntervalMs() < 1_000 || request.pollIntervalMs() > 3_600_000)
            throw bad("pollIntervalMs must be between 1000 and 3600000");
        if (request.batchSize() < 1 || request.batchSize() > 5_000)
            throw bad("batchSize must be between 1 and 5000");
        if (request.staleAfterMs() < request.pollIntervalMs())
            throw bad("staleAfterMs must be at least pollIntervalMs");
        ChainSyncPolicy policy = store.ensureInitialized(network);
        ChainSyncState current = states.findByNetworkCode(network).orElseThrow();
        String bootstrap = normalizeHash(request.bootstrapCheckpointHash());
        if (bootstrap == null) bootstrap = policy.getBootstrapCheckpointHash();
        if (request.enabled() && current.getTipHeight() < 0
                && (bootstrap == null || bootstrap.isBlank()))
            throw bad("bootstrapCheckpointHash is required before enabling sync on an empty tip");

        policy.setEnabled(request.enabled());
        policy.setRequiredAgreement(FinalizedChainSyncCoordinator.requiredAgreement((int) operatorCount));
        policy.setPollIntervalMs(request.pollIntervalMs());
        policy.setBatchSize(request.batchSize());
        policy.setStaleAfterMs(request.staleAfterMs());
        if (bootstrap != null) policy.setBootstrapCheckpointHash(bootstrap);
        policy.getProviderIds().clear();
        policy.getProviderIds().addAll(providerIds);
        policies.save(policy);
        return view(policy, states.findByNetworkCode(network).orElseThrow());
    }

    private String normalizeHash(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim().toLowerCase(Locale.ROOT);
    }

    @Transactional(readOnly = true)
    public List<ObservationView> observations(String networkCode, int limit) {
        String network = supported(networkCode);
        return observations.findByNetworkCodeOrderByObservedAtDesc(network,
                        PageRequest.of(0, Math.max(1, Math.min(limit, 200))))
                .stream().map(value -> new ObservationView(value.getNetworkCode(),
                        value.getSyncRunId(), value.getCheckpointHeight(), value.getProviderId(),
                        value.getProviderName(), value.getPhase(), value.getObservedHash(),
                        value.getMetadataDigest(), value.getExpectedDigest(), value.getVerdict(),
                        value.getErrorCode(), value.getLatencyMs(), value.getObservedAt())).toList();
    }

    private String supported(String value) {
        String network = value == null ? "" : value.toUpperCase(Locale.ROOT);
        if (!ChainSyncPolicy.SUPPORTED_NETWORKS.contains(network))
            throw bad("Finalized synchronization does not support " + network);
        return network;
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private SyncView view(ChainSyncPolicy policy, ChainSyncState state) {
        int operators = (int) providers.findAllById(policy.getProviderIds()).stream()
                .map(Provider::getOperatorKey).filter(Objects::nonNull)
                .map(value -> value.toLowerCase(Locale.ROOT)).distinct().count();
        return SyncView.from(policy, state, operators);
    }

    public record SyncPolicyRequest(boolean enabled, long pollIntervalMs, int batchSize,
                                    long staleAfterMs, Set<Long> providerIds,
                                    String bootstrapCheckpointHash) {
        public SyncPolicyRequest(boolean enabled, long pollIntervalMs, int batchSize,
                                 long staleAfterMs, Set<Long> providerIds) {
            this(enabled, pollIntervalMs, batchSize, staleAfterMs, providerIds, null);
        }
    }

    public record SyncView(String networkCode, String protocol, boolean enabled,
                           int providerCount, int activeProviderCount, int requiredAgreement,
                           int independentOperatorCount, String securityModel,
                           long pollIntervalMs, int batchSize, long staleAfterMs, Set<Long> providerIds,
                           String bootstrapCheckpointHash,
                           long cursorHeight, long tipHeight, String tipHash, String status,
                           String lastError, Instant lastQuorumAt, Instant lastCycleAt, Instant updatedAt) {
        static SyncView from(ChainSyncPolicy policy, ChainSyncState state, int operators) {
            int active = state.getActiveProviderCount();
            int required = active > 0 ? state.getRequiredAgreement()
                    : operators == 0 ? 0
                    : FinalizedChainSyncCoordinator.requiredAgreement(operators);
            return new SyncView(policy.getNetworkCode(), policy.getProtocol(), policy.isEnabled(),
                    policy.getProviderIds().size(), active, required, operators,
                    "INDEPENDENT_OPERATOR_MAJORITY_QUORUM", policy.getPollIntervalMs(),
                    policy.getBatchSize(), policy.getStaleAfterMs(), Set.copyOf(policy.getProviderIds()),
                    policy.getBootstrapCheckpointHash(),
                    state.getCursorHeight(), state.getTipHeight(), state.getTipHash(), state.getStatus(),
                    state.getLastError(), state.getLastQuorumAt(), state.getLastCycleAt(), policy.getUpdatedAt());
        }
    }

    public record ObservationView(String networkCode, String syncRunId, Long checkpointHeight,
                                  Long providerId, String providerName, String phase,
                                  String observedHash, String metadataDigest, String expectedDigest,
                                  String verdict, String errorCode, long latencyMs, Instant observedAt) {
    }
}
