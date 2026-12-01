package com.example.custody.verification;

import com.example.custody.alert.service.AlertService;
import com.example.custody.verification.dto.VerificationResponse;
import com.example.custody.verification.entity.VerificationEvent;
import com.example.custody.verification.repository.VerificationEventRepository;
import com.example.custody.verification.service.VerificationAuditService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class VerificationAuditServiceTest {
    @Test
    void persistsCompleteVerificationSummaryAndSynchronizesAlert() {
        VerificationEventRepository repository = mock(VerificationEventRepository.class);
        AlertService alertService = mock(AlertService.class);
        VerificationAuditService service = new VerificationAuditService(repository, alertService);
        VerificationResponse response = new VerificationResponse(
                "request-1", "ETHEREUM_MAINNET", "eth_blockNumber", "READ_VOLATILE",
                "DISAGREEMENT", 2, 3, 3, 1, null, List.of());

        service.record("service-a", response);

        var captor = org.mockito.ArgumentCaptor.forClass(VerificationEvent.class);
        verify(repository).save(captor.capture());
        VerificationEvent event = captor.getValue();
        assertThat(event.getRequestId()).isEqualTo("request-1");
        assertThat(event.getClientId()).isEqualTo("service-a");
        assertThat(event.getNetworkCode()).isEqualTo("ETHEREUM_MAINNET");
        assertThat(event.getRpcMethod()).isEqualTo("eth_blockNumber");
        assertThat(event.getStatus()).isEqualTo("DISAGREEMENT");
        assertThat(event.getRequiredQuorum()).isEqualTo(2);
        assertThat(event.getEligibleProviders()).isEqualTo(3);
        assertThat(event.getRespondedProviders()).isEqualTo(3);
        assertThat(event.getAgreementCount()).isEqualTo(1);
        assertThat(event.getCreatedAt()).isNotNull();
        verify(alertService).syncVerification("ETHEREUM_MAINNET", "DISAGREEMENT",
                "request-1", 1, 2);
    }
}
