package com.example.custody.broadcast.service;

import com.example.custody.broadcast.dto.BroadcastStatusResponse;
import com.example.custody.broadcast.entity.BroadcastIntent;
import com.example.custody.broadcast.repository.BroadcastIntentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class BroadcastIntentService {
    private final BroadcastIntentRepository repository;
    private final TransactionFingerprintService fingerprintService;

    @Transactional
    public BeginResult begin(String clientId, String networkCode, String idempotencyKey,
                             String payload, String transactionHash, String requestId) {
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9._:-]{8,120}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "X-Idempotency-Key must be 8-120 safe characters for broadcast requests");
        }
        String fingerprint = fingerprintService.fingerprint(payload);
        BroadcastIntent existing = repository.findByClientIdAndNetworkCodeAndIdempotencyKey(
                clientId, networkCode, idempotencyKey).orElse(null);
        if (existing != null) {
            if (!existing.getTxFingerprint().equals(fingerprint)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency key was already used for a different signed transaction");
            }
            return new BeginResult(existing, true);
        }
        BroadcastIntent created = BroadcastIntent.pending(clientId, networkCode, idempotencyKey,
                fingerprint, transactionHash, requestId);
        return new BeginResult(repository.save(created), false);
    }

    @Transactional
    public BroadcastIntent outcome(BroadcastIntent intent, Long providerId, String outcome,
                                   String errorCode, String responseBody) {
        intent.setProviderId(providerId);
        intent.setOutcome(outcome);
        intent.setErrorCode(errorCode);
        // Never persist upstream RPC bodies: signed transactions and provider metadata may be sensitive.
        intent.setResponseBody(null);
        return repository.save(intent);
    }

    @Transactional(readOnly = true)
    public BroadcastStatusResponse status(String clientId, String networkCode, String idempotencyKey) {
        return repository.findByClientIdAndNetworkCodeAndIdempotencyKey(clientId, networkCode, idempotencyKey)
                .map(BroadcastStatusResponse::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Broadcast intent not found"));
    }

    public record BeginResult(BroadcastIntent intent, boolean replayed) {
    }
}
