package com.example.custody.operations;

import com.example.custody.operations.entity.OperationalEvent;
import com.example.custody.operations.repository.OperationalEventRepository;
import com.example.custody.operations.service.OperationalEventService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class OperationalEventServiceTest {
    private final OperationalEventRepository repository = mock(OperationalEventRepository.class);
    private final OperationalEventService service = new OperationalEventService(repository);

    @Test
    void storesOnlyBoundedStructuredMetadata() {
        service.record("CHAIN SYNC", "PROVIDER\nOBSERVATION", "WARNING", "MISMATCH",
                "BITCOIN_MAINNET", 7L, "Node\tA", "request with spaces",
                "run/value", 100L, "UPSTREAM TIMEOUT: secret", 25L, 3, 2, 1);

        ArgumentCaptor<OperationalEvent> captor = ArgumentCaptor.forClass(OperationalEvent.class);
        verify(repository).save(captor.capture());
        OperationalEvent event = captor.getValue();
        assertThat(event.getCategory()).isEqualTo("CHAIN_SYNC");
        assertThat(event.getEventType()).isEqualTo("PROVIDER_OBSERVATION");
        assertThat(event.getProviderName()).isEqualTo("Node A");
        assertThat(event.getRequestId()).isEqualTo("request_with_spaces");
        assertThat(event.getErrorCode()).isEqualTo("UPSTREAM_TIMEOUT:_secret");
        assertThat(event.toString()).doesNotContain("Bearer", "http://", "signedTransaction");
    }
}
