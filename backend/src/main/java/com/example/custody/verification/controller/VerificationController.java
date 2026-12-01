package com.example.custody.verification.controller;

import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcMethodClass;
import com.example.custody.network.RpcRequestDescriptor;
import com.example.custody.verification.dto.VerificationResponse;
import com.example.custody.verification.service.SyncVerificationSupport;
import com.example.custody.verification.service.VerificationAuditService;
import com.example.custody.verification.service.VerificationContext;
import com.example.custody.verification.service.VerificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/verify")
@RequiredArgsConstructor
public class VerificationController {
    private final VerificationService verificationService;
    private final VerificationAuditService verificationAuditService;
    private final NetworkRpcAdapterRegistry networkAdapters;
    private final SyncVerificationSupport syncSupport;

    @PostMapping("/{networkCode}")
    public ResponseEntity<VerificationResponse> verify(
            @PathVariable String networkCode,
            @RequestBody String payload,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
            @RequestHeader(value = "X-Request-Deadline-Ms", required = false) Long deadlineEpochMs,
            JwtAuthenticationToken authentication) {
        RpcRequestDescriptor descriptor = networkAdapters.classify(networkCode, payload);
        if (!Set.of(RpcMethodClass.READ_STABLE, RpcMethodClass.READ_VOLATILE,
                RpcMethodClass.EXPENSIVE_READ).contains(descriptor.methodClass())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Only read RPC methods can be verified");
        }
        List<String> tokenScopes = authentication.getToken().getClaimAsStringList("scopes");
        Set<String> scopes = tokenScopes == null ? Set.of() : new HashSet<>(tokenScopes);
        String canonicalNetwork = networkAdapters.canonicalCode(networkCode);
        if (!scopes.contains("rpc:*:verify") && !scopes.contains("rpc:" + canonicalNetwork + ":verify")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Service client is not authorized to verify this network");
        }
        VerificationContext context = syncSupport.context(canonicalNetwork);
        if (context == null && syncSupport.syncNetwork(canonicalNetwork)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Verified synchronization is disabled for this network");
        }
        String requestId = validCorrelationId(correlationId) ? correlationId : UUID.randomUUID().toString();
        VerificationResponse response = verificationService.verify(
                canonicalNetwork, payload, descriptor, requestId, deadlineEpochMs,
                context == null ? VerificationContext.defaults() : context);
        verificationAuditService.record(authentication.getToken().getSubject(), response);
        HttpStatus status = switch (response.status()) {
            case "VERIFIED" -> HttpStatus.OK;
            case "DISAGREEMENT" -> HttpStatus.CONFLICT;
            default -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return ResponseEntity.status(status).header("X-Request-Id", requestId).body(response);
    }

    private boolean validCorrelationId(String value) {
        return value != null && value.matches("[A-Za-z0-9._:-]{1,100}");
    }
}
