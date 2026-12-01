package com.example.custody.utxosync.controller;

import com.example.custody.verification.service.TransparentVerifiedRpcService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.springframework.http.HttpStatus.FORBIDDEN;

@RestController
@RequiredArgsConstructor
public class VerifiedBitcoinRpcController {
    private final TransparentVerifiedRpcService service;

    @PostMapping(value = "/verified-rpc/{networkCode}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> execute(@PathVariable String networkCode,
                                          @RequestBody String payload,
                                          @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
                                          @RequestHeader(value = "X-Request-Deadline-Ms", required = false) Long deadlineEpochMs,
                                          JwtAuthenticationToken authentication) {
        List<String> tokenScopes = authentication.getToken().getClaimAsStringList("scopes");
        Set<String> scopes = tokenScopes == null ? Set.of() : new HashSet<>(tokenScopes);
        String network = networkCode.toUpperCase(Locale.ROOT);
        if (!scopes.contains("rpc:*:verify") && !scopes.contains("rpc:" + network + ":verify"))
            throw new ResponseStatusException(FORBIDDEN, "Service client is not authorized for verified RPC");

        TransparentVerifiedRpcService.RpcOutput output = service.execute(
                network, payload, authentication.getToken().getSubject(), correlationId, deadlineEpochMs);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Request-Id", output.requestId() == null ? "" : output.requestId())
                .header("X-Verified-Mode", output.mode());
        if (output.verifiedHeight() != null)
            response.header("X-Verified-Height", String.valueOf(output.verifiedHeight()));
        if (output.verifiedHash() != null)
            response.header("X-Verified-Hash", output.verifiedHash());
        if (output.quorum() != null)
            response.header("X-Verified-Quorum", output.quorum());
        if (output.verifiedAt() != null)
            response.header("X-Verified-At", output.verifiedAt().toString());
        if (output.finality() != null)
            response.header("X-Verified-Finality", output.finality());
        return response.body(output.body());
    }
}
