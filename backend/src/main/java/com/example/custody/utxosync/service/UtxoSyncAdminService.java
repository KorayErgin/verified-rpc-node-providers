package com.example.custody.utxosync.service;

import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.repository.ProviderRepository;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.entity.UtxoSyncState;
import com.example.custody.utxosync.repository.UtxoHeaderObservationRepository;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import com.example.custody.utxosync.repository.UtxoSyncStateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class UtxoSyncAdminService {
    private final UtxoSyncStore store;
    private final UtxoSyncPolicyRepository policies;
    private final UtxoSyncStateRepository states;
    private final UtxoHeaderObservationRepository observations;
    private final ProviderRepository providers;

    @Transactional
    public SyncView get() {
        return get(UtxoSyncPolicy.BITCOIN_MAINNET);
    }

    @Transactional
    public SyncView get(String networkCode) {
        String network = supported(networkCode);
        UtxoSyncPolicy policy = store.ensureInitialized(network);
        UtxoSyncState state = states.findByNetworkCode(policy.getNetworkCode()).orElseThrow();
        return SyncView.from(policy, state);
    }

    @Transactional
    public SyncView update(SyncPolicyRequest request) {
        return update(UtxoSyncPolicy.BITCOIN_MAINNET, request);
    }

    @Transactional
    public SyncView update(String networkCode, SyncPolicyRequest request) {
        String network = supported(networkCode);
        if (request == null) throw bad("Request body is required");
        UtxoSyncPolicy policy = store.ensureInitialized(network);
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
        long operatorCount = selected.stream()
                .map(provider -> provider.getOperatorKey().toLowerCase(Locale.ROOT))
                .distinct().count();
        if (operatorCount < 3)
            throw bad("At least three independent provider operators are required");
        if (request.pollIntervalMs() < 1_000 || request.pollIntervalMs() > 3_600_000)
            throw bad("pollIntervalMs must be between 1000 and 3600000");
        if (request.batchSize() < 1 || request.batchSize() > 2016)
            throw bad("batchSize must be between 1 and 2016");
        if (request.reorgLookback() < 1 || request.reorgLookback() > 144)
            throw bad("reorgLookback must be between 1 and 144");
        if (request.staleAfterMs() < request.pollIntervalMs())
            throw bad("staleAfterMs must be at least pollIntervalMs");

        policy.setEnabled(request.enabled());
        policy.setRequiredAgreement(BitcoinHeaderSyncCoordinator.requiredAgreement((int) operatorCount));
        policy.setPollIntervalMs(request.pollIntervalMs());
        policy.setBatchSize(request.batchSize());
        policy.setReorgLookback(request.reorgLookback());
        policy.setStaleAfterMs(request.staleAfterMs());
        policy.getProviderIds().clear();
        policy.getProviderIds().addAll(providerIds);
        policies.save(policy);
        return SyncView.from(policy, states.findByNetworkCode(policy.getNetworkCode()).orElseThrow());
    }

    @Transactional(readOnly = true)
    public List<ObservationView> observations(int limit) {
        return observations(UtxoSyncPolicy.BITCOIN_MAINNET, limit);
    }

    @Transactional(readOnly = true)
    public List<ObservationView> observations(String networkCode, int limit) {
        String network = supported(networkCode);
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return observations.findByNetworkCodeOrderByObservedAtDesc(
                        network, PageRequest.of(0, safeLimit))
                .stream().map(value -> new ObservationView(value.getNetworkCode(), value.getSyncRunId(), value.getBlockHeight(),
                        value.getProviderId(), value.getProviderName(), value.getPhase(), value.getObservedHash(),
                        value.getRawHeaderDigest(), value.getExpectedValue(), value.getVerdict(),
                        value.getErrorCode(), value.getLatencyMs(), value.getObservedAt())).toList();
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private String supported(String networkCode) {
        String normalized = networkCode == null ? "" : networkCode.toUpperCase(Locale.ROOT);
        if (!UtxoSyncPolicy.SUPPORTED_NETWORKS.contains(normalized))
            throw bad("Verified Bitcoin synchronization does not support " + normalized);
        return normalized;
    }

    public record SyncPolicyRequest(boolean enabled, long pollIntervalMs,
                                    int batchSize, int reorgLookback, long staleAfterMs,
                                    Set<Long> providerIds) {
    }

    public record SyncView(String networkCode, boolean enabled, int providerCount, int activeProviderCount,
                           int requiredAgreement,
                           long pollIntervalMs, int batchSize, int reorgLookback, long staleAfterMs,
                           Set<Long> providerIds, long tipHeight, String tipHash, String chainWork,
                           String status, String lastError, Instant lastQuorumAt, Instant lastCycleAt,
                           Instant updatedAt) {
        static SyncView from(UtxoSyncPolicy policy, UtxoSyncState state) {
            int active = state.getActiveProviderCount();
            // Prefer live state quorum; otherwise use policy value (already operator-count based).
            int required = active > 0 ? state.getRequiredAgreement() : policy.getRequiredAgreement();
            return new SyncView(policy.getNetworkCode(), policy.isEnabled(), policy.getProviderIds().size(),
                    active, required, policy.getPollIntervalMs(), policy.getBatchSize(),
                    policy.getReorgLookback(), policy.getStaleAfterMs(), Set.copyOf(policy.getProviderIds()),
                    state.getTipHeight(), state.getTipHash(), state.getTipChainWork(), state.getStatus(),
                    state.getLastError(), state.getLastQuorumAt(), state.getLastCycleAt(), policy.getUpdatedAt());
        }
    }

    public record ObservationView(String networkCode, String syncRunId, long blockHeight, Long providerId, String providerName,
                                  String phase, String observedHash, String rawHeaderDigest,
                                  String expectedValue, String verdict, String errorCode,
                                  long latencyMs, Instant observedAt) {
    }
}
