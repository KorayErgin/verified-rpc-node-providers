package com.example.custody.broadcast;

import com.example.custody.broadcast.entity.BroadcastIntent;
import com.example.custody.broadcast.repository.BroadcastIntentRepository;
import com.example.custody.broadcast.service.BroadcastIntentService;
import com.example.custody.broadcast.service.TransactionFingerprintService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class BroadcastIntentServiceTest {
    private static final String RAW_ONE =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_sendRawTransaction\",\"params\":[\"0x01\"]}";
    private static final String RAW_TWO =
            "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"eth_sendRawTransaction\",\"params\":[\"0x02\"]}";
    private final BroadcastIntentRepository repository = mock(BroadcastIntentRepository.class);
    private final TransactionFingerprintService fingerprintService =
            new TransactionFingerprintService(new ObjectMapper());
    private BroadcastIntentService service;

    @BeforeEach
    void setUp() {
        reset(repository);
        service = new BroadcastIntentService(repository, fingerprintService);
        when(repository.save(any(BroadcastIntent.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void requiresSafeIdempotencyKeyBeforePersistingBroadcast() {
        assertThatThrownBy(() -> service.begin(
                "service-a", "ETHEREUM_MAINNET", "short", "{}", null, "request-1"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode().value())
                .isEqualTo(400);
        verify(repository, never()).save(any());
    }

    @Test
    void createsNewPendingIntentForFirstBroadcast() {
        when(repository.findByClientIdAndNetworkCodeAndIdempotencyKey(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1")).thenReturn(Optional.empty());

        var result = service.begin(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1", RAW_ONE,
                "0xhash", "request-1");

        assertThat(result.replayed()).isFalse();
        assertThat(result.intent().getOutcome()).isEqualTo("PENDING");
        assertThat(result.intent().getTxFingerprint()).hasSize(64);
        assertThat(result.intent().getTransactionHash()).isEqualTo("0xhash");
        verify(repository).save(result.intent());
    }

    @Test
    void returnsExistingIntentForSameKeyAndSameTransaction() {
        BroadcastIntent existing = BroadcastIntent.pending(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1",
                fingerprintService.fingerprint(RAW_ONE),
                null, "request-1");
        when(repository.findByClientIdAndNetworkCodeAndIdempotencyKey(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1")).thenReturn(Optional.of(existing));

        var result = service.begin(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1",
                RAW_ONE, null, "request-2");

        assertThat(result.replayed()).isTrue();
        assertThat(result.intent()).isSameAs(existing);
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsSameIdempotencyKeyForDifferentTransaction() {
        BroadcastIntent existing = BroadcastIntent.pending(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1",
                fingerprintService.fingerprint(RAW_ONE),
                null, "request-1");
        when(repository.findByClientIdAndNetworkCodeAndIdempotencyKey(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.begin(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1",
                RAW_TWO, null, "request-2"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode().value())
                .isEqualTo(409);
    }

    @Test
    void persistsFinalBroadcastOutcome() {
        BroadcastIntent intent = BroadcastIntent.pending(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1", "fingerprint", null, "request-1");

        service.outcome(intent, 42L, "UNKNOWN", "UPSTREAM_TIMEOUT",
                "{\"signedTransaction\":\"sensitive\"}");

        assertThat(intent.getProviderId()).isEqualTo(42);
        assertThat(intent.getOutcome()).isEqualTo("UNKNOWN");
        assertThat(intent.getErrorCode()).isEqualTo("UPSTREAM_TIMEOUT");
        assertThat(intent.getResponseBody()).isNull();
        verify(repository).save(intent);
    }
}
