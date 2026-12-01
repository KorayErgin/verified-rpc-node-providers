package com.example.custody.gateway.controller;

import com.example.custody.gateway.service.RpcGatewayService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@RestController
@RequiredArgsConstructor
public class RpcController {
    private final RpcGatewayService rpcGatewayService;

    @PostMapping("/rpc/{networkCode}")
    public ResponseEntity<String> forward(@PathVariable String networkCode,
                                          @RequestBody String payload,
                                          @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
                                          @RequestHeader(value = "X-Request-Deadline-Ms", required = false) Long deadlineEpochMs,
                                          @RequestHeader(value = "X-Idempotency-Key", required = false) String idempotencyKey,
                                          @RequestHeader(value = "X-Transaction-Hash", required = false) String transactionHash,
                                          Authentication authentication) {
        boolean administrator = authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"));
        String clientId = null;
        Set<String> scopes = Set.of();
        if (authentication instanceof JwtAuthenticationToken jwt
                && "service".equals(jwt.getToken().getClaimAsString("client_type"))) {
            clientId = jwt.getToken().getSubject();
            List<String> tokenScopes = jwt.getToken().getClaimAsStringList("scopes");
            scopes = tokenScopes == null ? Set.of() : new HashSet<>(tokenScopes);
        }
        return rpcGatewayService.forward(networkCode, payload, administrator, clientId, scopes,
                correlationId, deadlineEpochMs, idempotencyKey, transactionHash);
    }
}
