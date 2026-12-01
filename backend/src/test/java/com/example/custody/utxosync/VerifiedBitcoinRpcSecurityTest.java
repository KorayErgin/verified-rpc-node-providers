package com.example.custody.utxosync;

import com.example.custody.config.SecurityConfig;
import com.example.custody.utxosync.controller.VerifiedBitcoinRpcController;
import com.example.custody.verification.service.TransparentVerifiedRpcService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(VerifiedBitcoinRpcController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.jwt.secret=unit-test-secret-that-is-at-least-32-bytes-long")
class VerifiedBitcoinRpcSecurityTest {
    @Autowired MockMvc mockMvc;
    @MockBean TransparentVerifiedRpcService service;

    @Test
    void allowsOnlyServiceRoleWithVerifyScope() throws Exception {
        String request = "{\"id\":1,\"method\":\"getblockcount\",\"params\":[]}";
        when(service.execute(anyString(), anyString(), any(), any(), any()))
                .thenReturn(new TransparentVerifiedRpcService.RpcOutput(
                        "{\"id\":1,\"result\":100,\"error\":null}", "canonical-store",
                        "req-1", 100L, "hash", "2/3", null, null, null, null));

        mockMvc.perform(post("/verified-rpc/BITCOIN_MAINNET")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .contentType("application/json").content(request))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/verified-rpc/BITCOIN_MAINNET")
                        .with(jwt().jwt(token -> token.claim("scopes", List.of("rpc:*:read")))
                                .authorities(new SimpleGrantedAuthority("ROLE_SERVICE")))
                        .contentType("application/json").content(request))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/verified-rpc/BITCOIN_MAINNET")
                        .with(jwt().jwt(token -> token.claim("scopes", List.of("rpc:*:verify")))
                                .authorities(new SimpleGrantedAuthority("ROLE_SERVICE")))
                        .contentType("application/json").content(request))
                .andExpect(status().isOk());
    }
}
