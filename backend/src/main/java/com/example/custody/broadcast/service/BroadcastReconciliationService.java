package com.example.custody.broadcast.service;

import com.example.custody.broadcast.dto.BroadcastStatusResponse;
import com.example.custody.broadcast.entity.BroadcastIntent;
import com.example.custody.broadcast.repository.BroadcastIntentRepository;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcTransportService;
import com.example.custody.provider.repository.ProviderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class BroadcastReconciliationService {
    private final BroadcastIntentRepository broadcastRepository;
    private final ProviderRepository providerRepository;
    private final NetworkRpcAdapterRegistry networkAdapters;
    private final RpcTransportService rpcTransportService;
    private final ObjectMapper objectMapper;

    @Scheduled(fixedDelayString = "${app.broadcast.reconcile-interval-ms:30000}",
            initialDelayString = "${app.broadcast.reconcile-interval-ms:30000}")
    public void reconcileUnknown() {
        broadcastRepository.findTop100ByOutcomeOrderByUpdatedAtAsc("UNKNOWN").forEach(this::tryReconcile);
    }

    @Transactional
    public BroadcastStatusResponse tryReconcile(BroadcastIntent intent) {
        if (!"UNKNOWN".equals(intent.getOutcome()) || intent.getTransactionHash() == null
                || intent.getProviderId() == null) return BroadcastStatusResponse.from(intent);
        String payload = networkAdapters.transactionStatusRequest(intent.getNetworkCode(), intent.getTransactionHash());
        if (payload == null) return BroadcastStatusResponse.from(intent);
        providerRepository.findById(intent.getProviderId()).ifPresent(provider -> {
            try {
                var response = objectMapper.readTree(rpcTransportService.post(provider, payload));
                if (networkAdapters.transactionFound(intent.getNetworkCode(), response)) {
                    intent.setOutcome("ACCEPTED");
                    intent.setErrorCode(null);
                    broadcastRepository.save(intent);
                }
            } catch (Exception ignored) {
                // UNKNOWN is intentionally retained until the chain can prove acceptance.
            }
        });
        return BroadcastStatusResponse.from(intent);
    }

    @Transactional
    public BroadcastStatusResponse reconcile(String clientId, String networkCode, String idempotencyKey) {
        BroadcastIntent intent = broadcastRepository.findByClientIdAndNetworkCodeAndIdempotencyKey(
                clientId, networkCode, idempotencyKey)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Broadcast intent not found"));
        return tryReconcile(intent);
    }
}
