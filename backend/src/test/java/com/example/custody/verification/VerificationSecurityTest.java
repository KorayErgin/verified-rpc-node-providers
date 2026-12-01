package com.example.custody.verification;

import com.example.custody.config.SecurityConfig;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcMethodClass;
import com.example.custody.network.RpcRequestDescriptor;
import com.example.custody.verification.controller.VerificationController;
import com.example.custody.verification.dto.VerificationResponse;
import com.example.custody.verification.service.SyncVerificationSupport;
import com.example.custody.verification.service.VerificationAuditService;
import com.example.custody.verification.service.VerificationContext;
import com.example.custody.verification.service.VerificationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(VerificationController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.jwt.secret=unit-test-secret-that-is-at-least-32-bytes-long")
class VerificationSecurityTest {
    @Autowired
    private MockMvc mockMvc;
    @MockBean
    private VerificationService verificationService;
    @MockBean
    private VerificationAuditService auditService;
    @MockBean
    private NetworkRpcAdapterRegistry adapters;
    @MockBean
    private SyncVerificationSupport syncSupport;

    @Test
    void rejectsAdminAndViewerTokensAtSecurityFilter() throws Exception {
        for (String role : List.of("ROLE_ADMIN", "ROLE_VIEWER")) {
            mockMvc.perform(post("/api/v1/verify/ETHEREUM_MAINNET")
                            .with(jwt().authorities(new SimpleGrantedAuthority(role)))
                            .contentType("application/json")
                            .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_chainId\",\"params\":[]}"))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(verificationService, auditService, adapters);
    }

    @Test
    void permitsServiceRoleThenAppliesVerifyScope() throws Exception {
        RpcRequestDescriptor descriptor = new RpcRequestDescriptor(
                List.of("eth_chainId"), RpcMethodClass.READ_STABLE,
                false, false, false, false);
        VerificationContext context = new VerificationContext(Set.of(1L, 2L, 3L), null, true, true);
        when(adapters.classify(eq("ETHEREUM_MAINNET"), anyString())).thenReturn(descriptor);
        when(adapters.canonicalCode("ETHEREUM_MAINNET")).thenReturn("ETHEREUM_MAINNET");
        when(syncSupport.syncNetwork("ETHEREUM_MAINNET")).thenReturn(true);
        when(syncSupport.context("ETHEREUM_MAINNET")).thenReturn(context);
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), anyString(), eq(descriptor),
                anyString(), isNull(), eq(context))).thenAnswer(invocation -> new VerificationResponse(
                invocation.getArgument(3), "ETHEREUM_MAINNET", "eth_chainId", "READ_STABLE",
                "VERIFIED", 2, 2, 2, 2, null, List.of()));

        mockMvc.perform(post("/api/v1/verify/ETHEREUM_MAINNET")
                        .with(jwt().jwt(jwt -> jwt.subject("service-a")
                                        .claim("scopes", List.of("rpc:*:verify")))
                                .authorities(new SimpleGrantedAuthority("ROLE_SERVICE")))
                        .contentType("application/json")
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_chainId\",\"params\":[]}"))
                .andExpect(status().isOk());
        verify(auditService).record(eq("service-a"), any());
    }
}
