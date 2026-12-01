package com.example.custody.verification;

import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcMethodClass;
import com.example.custody.network.RpcRequestDescriptor;
import com.example.custody.verification.controller.VerificationController;
import com.example.custody.verification.dto.VerificationResponse;
import com.example.custody.verification.service.SyncVerificationSupport;
import com.example.custody.verification.service.VerificationAuditService;
import com.example.custody.verification.service.VerificationContext;
import com.example.custody.verification.service.VerificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VerificationControllerTest {
    private final VerificationService verificationService = mock(VerificationService.class);
    private final VerificationAuditService auditService = mock(VerificationAuditService.class);
    private final NetworkRpcAdapterRegistry adapters = mock(NetworkRpcAdapterRegistry.class);
    private final SyncVerificationSupport syncSupport = mock(SyncVerificationSupport.class);
    private VerificationController controller;
    private final VerificationContext syncContext =
            new VerificationContext(Set.of(1L, 2L, 3L), null, true, true);

    @BeforeEach
    void setUp() {
        reset(verificationService, auditService, adapters, syncSupport);
        controller = new VerificationController(verificationService, auditService, adapters, syncSupport);
        when(adapters.canonicalCode("eth")).thenReturn("ETHEREUM_MAINNET");
        when(syncSupport.syncNetwork("ETHEREUM_MAINNET")).thenReturn(true);
        when(syncSupport.context("ETHEREUM_MAINNET")).thenReturn(syncContext);
    }

    @Test
    void acceptsGlobalVerifyScopePreservesSafeCorrelationIdAndAuditsResult() {
        RpcRequestDescriptor descriptor = descriptor(RpcMethodClass.READ_STABLE);
        when(adapters.classify("eth", "{}")).thenReturn(descriptor);
        VerificationResponse verified = response("correlation-1", "VERIFIED");
        when(verificationService.verify("ETHEREUM_MAINNET", "{}", descriptor, "correlation-1", 123L, syncContext))
                .thenReturn(verified);

        var result = controller.verify(
                "eth", "{}", "correlation-1", 123L, token(List.of("rpc:*:verify")));

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getHeaders().getFirst("X-Request-Id")).isEqualTo("correlation-1");
        verify(auditService).record("service-a", verified);
    }

    @Test
    void acceptsCanonicalNetworkSpecificVerifyScope() {
        RpcRequestDescriptor descriptor = descriptor(RpcMethodClass.READ_VOLATILE);
        when(adapters.classify("eth", "{}")).thenReturn(descriptor);
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), eq("{}"), eq(descriptor),
                anyString(), isNull(), eq(syncContext))).thenAnswer(invocation ->
                response(invocation.getArgument(3), "VERIFIED"));

        var result = controller.verify("eth", "{}", null, null,
                token(List.of("rpc:ETHEREUM_MAINNET:verify")));

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getHeaders().getFirst("X-Request-Id")).isNotBlank();
    }

    @Test
    void rejectsMissingOrWrongNetworkVerifyScope() {
        when(adapters.classify("eth", "{}")).thenReturn(descriptor(RpcMethodClass.READ_STABLE));

        assertThatThrownBy(() -> controller.verify("eth", "{}", null, null,
                token(List.of("rpc:BASE_MAINNET:verify"))))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode().value())
                .isEqualTo(403);
        verifyNoInteractions(verificationService, auditService);
    }

    @Test
    void rejectsBroadcastSubscriptionAdminAndUnsupportedMethods() {
        for (RpcMethodClass methodClass : List.of(
                RpcMethodClass.BROADCAST, RpcMethodClass.SUBSCRIPTION,
                RpcMethodClass.NODE_ADMIN, RpcMethodClass.UNSUPPORTED)) {
            reset(verificationService, auditService);
            when(adapters.classify("eth", "{}")).thenReturn(descriptor(methodClass));
            assertThatThrownBy(() -> controller.verify(
                    "eth", "{}", null, null, token(List.of("rpc:*:verify"))))
                    .isInstanceOf(ResponseStatusException.class)
                    .extracting(error -> ((ResponseStatusException) error).getStatusCode().value())
                    .isEqualTo(422);
            verifyNoInteractions(verificationService, auditService);
        }
    }

    @Test
    void mapsDisagreementToConflictAndInsufficientQuorumToUnavailable() {
        RpcRequestDescriptor descriptor = descriptor(RpcMethodClass.EXPENSIVE_READ);
        when(adapters.classify("eth", "{}")).thenReturn(descriptor);
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), eq("{}"), eq(descriptor),
                anyString(), isNull(), eq(syncContext)))
                .thenReturn(response("request-1", "DISAGREEMENT"))
                .thenReturn(response("request-2", "INSUFFICIENT_QUORUM"));
        JwtAuthenticationToken token = token(List.of("rpc:*:verify"));

        assertThat(controller.verify("eth", "{}", "request-1", null, token)
                .getStatusCode().value()).isEqualTo(409);
        assertThat(controller.verify("eth", "{}", "request-2", null, token)
                .getStatusCode().value()).isEqualTo(503);
        verify(auditService, times(2)).record(eq("service-a"), any());
    }

    @Test
    void replacesUnsafeCorrelationId() {
        RpcRequestDescriptor descriptor = descriptor(RpcMethodClass.READ_STABLE);
        when(adapters.classify("eth", "{}")).thenReturn(descriptor);
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), eq("{}"), eq(descriptor),
                anyString(), isNull(), eq(syncContext))).thenAnswer(invocation ->
                response(invocation.getArgument(3), "VERIFIED"));

        var result = controller.verify(
                "eth", "{}", "bad correlation id!", null, token(List.of("rpc:*:verify")));

        assertThat(result.getHeaders().getFirst("X-Request-Id"))
                .isNotEqualTo("bad correlation id!")
                .matches("[0-9a-f-]{36}");
    }

    private RpcRequestDescriptor descriptor(RpcMethodClass methodClass) {
        return new RpcRequestDescriptor(List.of("method"), methodClass,
                false, false, false, false);
    }

    private VerificationResponse response(String requestId, String status) {
        return new VerificationResponse(requestId, "ETHEREUM_MAINNET", "method",
                "READ_STABLE", status, 2, 2, 2,
                "VERIFIED".equals(status) ? 2 : 1, null, List.of());
    }

    private JwtAuthenticationToken token(List<String> scopes) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject("service-a")
                .claim("scopes", scopes)
                .build();
        return new JwtAuthenticationToken(jwt);
    }
}
