package com.example.custody.auth.service;

import com.example.custody.auth.dto.ServiceTokenRequest;
import com.example.custody.auth.dto.ServiceTokenResponse;
import com.example.custody.auth.entity.ServiceClient;
import com.example.custody.auth.repository.ServiceClientRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ServiceClientAuthService {
    private static final long TOKEN_MINUTES = 15;
    private final ServiceClientRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;

    @Transactional
    public void createBootstrapClient(String clientId, String secret) {
        if (!repository.existsByClientId(clientId)) {
            repository.save(new ServiceClient(clientId, passwordEncoder.encode(secret),
                    "rpc:*:read,rpc:*:broadcast,rpc:*:verify"));
            return;
        }
        repository.findByClientIdAndEnabledTrue(clientId).ifPresent(client -> {
            if (!Arrays.asList(client.getScopes().split(",")).contains("rpc:*:verify")) {
                client.setScopes(client.getScopes() + ",rpc:*:verify");
                repository.save(client);
            }
        });
    }

    @Transactional(readOnly = true)
    public ServiceTokenResponse token(ServiceTokenRequest request) {
        if (request == null || request.clientId() == null || request.clientSecret() == null) throw unauthorized();
        ServiceClient client = repository.findByClientIdAndEnabledTrue(request.clientId()).orElseThrow(this::unauthorized);
        if (!passwordEncoder.matches(request.clientSecret(), client.getSecretHash())) throw unauthorized();
        List<String> scopes = Arrays.stream(client.getScopes().split(",")).map(String::trim)
                .filter(value -> !value.isBlank()).toList();
        Instant issuedAt = Instant.now();
        Instant expiresAt = issuedAt.plus(TOKEN_MINUTES, ChronoUnit.MINUTES);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("unified-custody")
                .subject(client.getClientId())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("roles", List.of("ROLE_SERVICE"))
                .claim("client_type", "service")
                .claim("scopes", scopes)
                .build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new ServiceTokenResponse(token, "Bearer", TOKEN_MINUTES * 60, scopes);
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid service credentials");
    }
}
