package com.example.custody.provider.service;

import com.example.custody.alert.service.AlertService;
import com.example.custody.chainsync.entity.ChainSyncPolicy;
import com.example.custody.chainsync.repository.ChainSyncPolicyRepository;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.provider.dto.ProviderRequest;
import com.example.custody.provider.dto.ProviderResponse;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.repository.ProviderRepository;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Transactional
@RequiredArgsConstructor
public class ProviderService {
    private static final long ROUTING_CACHE_TTL_NANOS = 5_000_000_000L;
    private final ProviderRepository providerRepository;
    private final AlertService alertService;
    private final NetworkRpcAdapterRegistry networkAdapters;
    private final UtxoSyncPolicyRepository utxoPolicies;
    private final ChainSyncPolicyRepository chainPolicies;
    private final ConcurrentHashMap<String, CachedProviders> enabledByNetwork = new ConcurrentHashMap<>();

    @Transactional(readOnly = true)
    public List<ProviderResponse> findAll() {
        return providerRepository.findAll().stream().map(ProviderResponse::from).toList();
    }

    public ProviderResponse create(ProviderRequest request) {
        if (request == null || isBlank(request.name()) || isBlank(request.networkCode()) || isBlank(request.rpcUrl())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provider name, network, and RPC URL are required");
        }
        if (!networkAdapters.supports(request.networkCode())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported network code. Select one from /api/v1/networks");
        }
        String networkCode = networkAdapters.canonicalCode(request.networkCode());
        String operatorKey = normalizeOperatorKey(request.operatorKey());
        if (requiresOperatorKey(networkCode) && operatorKey == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "operatorKey is required for Bitcoin, Ethereum, and Solana providers");
        validateEndpoint(request.rpcUrl());
        int maxRequestBytes = request.maxRequestBytes() == null ? 1_048_576 : request.maxRequestBytes();
        if (maxRequestBytes < 1_024 || maxRequestBytes > 16_777_216) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "maxRequestBytes must be between 1024 and 16777216");
        }
        int maxRps = validateMaxRps(request.maxRps() == null ? 75 : request.maxRps());
        String expectedIdentity = isBlank(request.expectedChainIdentity())
                ? networkAdapters.canonicalIdentity(networkCode)
                : request.expectedChainIdentity().trim();
        Provider provider = new Provider(request.name().trim(), networkCode, request.rpcUrl().trim(),
                request.priority() < 1 ? 100 : request.priority());
        provider.configureCapabilities(request.archiveCapable(), request.debugCapable(),
                request.batchCapable() == null || request.batchCapable(), request.webSocketCapable(),
                maxRequestBytes, expectedIdentity);
        provider.setOperatorKey(operatorKey);
        provider.setMaxRps(maxRps);
        Provider saved = providerRepository.save(provider);
        enabledByNetwork.remove(saved.getNetworkCode());
        return ProviderResponse.from(saved);
    }

    public ProviderResponse setEnabled(Long id, boolean enabled) {
        Provider provider = findById(id);
        provider.setEnabled(enabled);
        Provider saved = providerRepository.save(provider);
        enabledByNetwork.remove(saved.getNetworkCode());
        if (!enabled) alertService.resolveProvider(id, "Provider disabled by an administrator");
        return ProviderResponse.from(saved);
    }

    public ProviderResponse setPriority(Long id, int priority) {
        if (priority < 1 || priority > 999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Priority must be between 1 and 999");
        }
        Provider provider = findById(id);
        provider.setPriority(priority);
        Provider saved = providerRepository.save(provider);
        enabledByNetwork.remove(saved.getNetworkCode());
        return ProviderResponse.from(saved);
    }

    public ProviderResponse setOperatorKey(Long id, String operatorKey) {
        Provider provider = findById(id);
        String normalized = normalizeOperatorKey(operatorKey);
        if (requiresOperatorKey(provider.getNetworkCode()) && normalized == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "operatorKey is required for Bitcoin, Ethereum, and Solana providers");
        ensureSyncOperatorIndependence(provider, normalized);
        provider.setOperatorKey(normalized);
        Provider saved = providerRepository.save(provider);
        enabledByNetwork.remove(saved.getNetworkCode());
        return ProviderResponse.from(saved);
    }

    public ProviderResponse setMaxRps(Long id, int maxRps) {
        Provider provider = findById(id);
        provider.setMaxRps(validateMaxRps(maxRps));
        Provider saved = providerRepository.save(provider);
        enabledByNetwork.remove(saved.getNetworkCode());
        return ProviderResponse.from(saved);
    }

    public void delete(Long id) {
        if (!providerRepository.existsById(id))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Provider not found");
        providerRepository.findById(id).ifPresent(provider -> enabledByNetwork.remove(provider.getNetworkCode()));
        alertService.resolveProvider(id, "Provider removed by an administrator");
        providerRepository.deleteById(id);
    }

    @Transactional(readOnly = true)
    public List<Provider> findEnabledByNetwork(String networkCode) {
        long now = System.nanoTime();
        CachedProviders cached = enabledByNetwork.compute(networkCode, (network, current) ->
                current != null && now - current.cachedAtNanos() < ROUTING_CACHE_TTL_NANOS
                        ? current
                        : new CachedProviders(providerRepository.findByNetworkCodeAndEnabledTrue(network).stream()
                        .filter(provider -> provider.getRateLimitedUntil() == null
                                || !provider.getRateLimitedUntil().isAfter(java.time.Instant.now()))
                        .toList(), now));
        return cached.providers();
    }

    @Transactional(readOnly = true)
    public List<Provider> findAllEnabledEntities() {
        return providerRepository.findAllByEnabledTrueOrderByPriorityAscIdAsc();
    }

    public void invalidateEnabledCache(String networkCode) {
        if (networkCode == null || networkCode.isBlank()) enabledByNetwork.clear();
        else enabledByNetwork.remove(networkCode);
    }

    public void normalizeLegacyPriorities() {
        List<Provider> legacy = providerRepository.findAllByPriorityLessThan(1);
        legacy.forEach(provider -> provider.setPriority(100));
        if (!legacy.isEmpty()) providerRepository.saveAll(legacy);
        enabledByNetwork.clear();
    }

    private void ensureSyncOperatorIndependence(Provider provider, String newOperatorKey) {
        if (provider.getId() == null || !requiresOperatorKey(provider.getNetworkCode())) return;
        String network = provider.getNetworkCode();
        for (UtxoSyncPolicy policy : utxoPolicies.findAll()) {
            if (!network.equals(policy.getNetworkCode()) || policy.getProviderIds() == null
                    || !policy.getProviderIds().contains(provider.getId()))
                continue;
            requireDistinctOperators(policy.getProviderIds(), provider.getId(), newOperatorKey, network);
        }
        for (ChainSyncPolicy policy : chainPolicies.findAll()) {
            if (!network.equals(policy.getNetworkCode()) || policy.getProviderIds() == null
                    || !policy.getProviderIds().contains(provider.getId()))
                continue;
            requireDistinctOperators(policy.getProviderIds(), provider.getId(), newOperatorKey, network);
        }
    }

    private void requireDistinctOperators(Set<Long> providerIds, Long changingId, String newOperatorKey,
                                          String network) {
        List<Provider> selected = providerRepository.findAllById(providerIds);
        Set<String> keys = new HashSet<>();
        for (Provider candidate : selected) {
            String key = candidate.getId().equals(changingId) ? newOperatorKey : candidate.getOperatorKey();
            if (key == null || key.isBlank())
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "operatorKey change would leave a sync provider without an operatorKey on " + network);
            keys.add(key.toLowerCase(Locale.ROOT));
        }
        if (keys.size() < 3)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "operatorKey change would drop sync below three independent operators on " + network);
    }

    private Provider findById(Long id) {
        return providerRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Provider not found"));
    }

    private boolean requiresOperatorKey(String networkCode) {
        return networkCode != null && (networkCode.startsWith("BITCOIN_")
                || networkCode.startsWith("ETHEREUM_")
                || networkCode.startsWith("SOLANA_"));
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String normalizeOperatorKey(String value) {
        if (isBlank(value)) return null;
        String normalized = value.trim().toLowerCase();
        if (!normalized.matches("[a-z0-9][a-z0-9._-]{1,63}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "operatorKey must contain 2-64 lowercase letters, numbers, dots, dashes, or underscores");
        return normalized;
    }

    private int validateMaxRps(int value) {
        if (value < 1 || value > 10_000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "maxRps must be between 1 and 10000");
        return value;
    }

    private void validateEndpoint(String raw) {
        try {
            URI uri = URI.create(raw.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            if (!List.of("http", "https", "ws", "wss").contains(scheme) || uri.getHost() == null) {
                throw new IllegalArgumentException();
            }
        } catch (Exception error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "RPC URL must be a valid HTTP(S) or WS(S) endpoint");
        }
    }

    private record CachedProviders(List<Provider> providers, long cachedAtNanos) {
    }
}
