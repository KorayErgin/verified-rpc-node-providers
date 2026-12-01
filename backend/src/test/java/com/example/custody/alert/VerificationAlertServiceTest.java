package com.example.custody.alert;

import com.example.custody.alert.entity.AlertEvent;
import com.example.custody.alert.repository.AlertEventRepository;
import com.example.custody.alert.service.AlertService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class VerificationAlertServiceTest {
    private final AlertEventRepository repository = mock(AlertEventRepository.class);
    private AlertService service;

    @BeforeEach
    void setUp() {
        reset(repository);
        service = new AlertService(repository);
    }

    @Test
    void opensCriticalAlertForProviderDisagreement() {
        when(repository.findFirstBySourceTypeAndNetworkCodeAndStatusOrderByCreatedAtDesc(
                "VERIFY", "ETHEREUM_MAINNET", "ACTIVE")).thenReturn(Optional.empty());

        service.syncVerification("ETHEREUM_MAINNET", "DISAGREEMENT", "request-1", 1, 2);

        var captor = org.mockito.ArgumentCaptor.forClass(AlertEvent.class);
        verify(repository).save(captor.capture());
        AlertEvent event = captor.getValue();
        assertThat(event.getSourceType()).isEqualTo("VERIFY");
        assertThat(event.getStatus()).isEqualTo("ACTIVE");
        assertThat(event.getSeverity()).isEqualTo("CRITICAL");
        assertThat(event.getMessage()).contains("1/2", "request-1");
    }

    @Test
    void opensWarningAlertForInsufficientQuorum() {
        when(repository.findFirstBySourceTypeAndNetworkCodeAndStatusOrderByCreatedAtDesc(
                "VERIFY", "ETHEREUM_MAINNET", "ACTIVE")).thenReturn(Optional.empty());

        service.syncVerification("ETHEREUM_MAINNET", "INSUFFICIENT_QUORUM", "request-2", 0, 2);

        var captor = org.mockito.ArgumentCaptor.forClass(AlertEvent.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getSeverity()).isEqualTo("WARNING");
        assertThat(captor.getValue().getMessage()).contains("insufficient_quorum");
    }

    @Test
    void updatesExistingVerificationAlertInsteadOfOpeningDuplicate() {
        AlertEvent active = AlertEvent.openForVerification("ETHEREUM_MAINNET", Instant.now().minusSeconds(60));
        when(repository.findFirstBySourceTypeAndNetworkCodeAndStatusOrderByCreatedAtDesc(
                "VERIFY", "ETHEREUM_MAINNET", "ACTIVE")).thenReturn(Optional.of(active));

        service.syncVerification("ETHEREUM_MAINNET", "DISAGREEMENT", "request-3", 1, 3);

        verify(repository).save(active);
        assertThat(active.getMessage()).contains("1/3", "request-3");
        assertThat(active.getLastSeenAt()).isNotNull();
    }

    @Test
    void resolvesActiveVerificationAlertWhenQuorumRecovers() {
        AlertEvent active = AlertEvent.openForVerification("ETHEREUM_MAINNET", Instant.now().minusSeconds(60));
        when(repository.findFirstBySourceTypeAndNetworkCodeAndStatusOrderByCreatedAtDesc(
                "VERIFY", "ETHEREUM_MAINNET", "ACTIVE")).thenReturn(Optional.of(active));

        service.syncVerification("ETHEREUM_MAINNET", "VERIFIED", "request-4", 2, 2);

        verify(repository).save(active);
        assertThat(active.getStatus()).isEqualTo("RESOLVED");
        assertThat(active.getMessage()).isEqualTo("Provider quorum recovered");
        assertThat(active.getResolvedAt()).isNotNull();
    }

    @Test
    void verifiedWithoutActiveAlertDoesNotCreateOne() {
        when(repository.findFirstBySourceTypeAndNetworkCodeAndStatusOrderByCreatedAtDesc(
                "VERIFY", "ETHEREUM_MAINNET", "ACTIVE")).thenReturn(Optional.empty());

        service.syncVerification("ETHEREUM_MAINNET", "VERIFIED", "request-5", 2, 2);

        verify(repository, never()).save(any());
    }
}
