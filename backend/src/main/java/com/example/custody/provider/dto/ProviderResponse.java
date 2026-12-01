package com.example.custody.provider.dto;

import com.example.custody.provider.entity.Provider;

import java.net.URI;
import java.time.Instant;

public record ProviderResponse(
        Long id,
        String name,
        String networkCode,
        String rpcUrl,
        boolean enabled,
        int priority,
        boolean archiveCapable,
        boolean debugCapable,
        boolean batchCapable,
        boolean webSocketCapable,
        int maxRequestBytes,
        String expectedChainIdentity,
        String operatorKey,
        int maxRps,
        Instant rateLimitedUntil) {
    public static ProviderResponse from(Provider provider) {
        return new ProviderResponse(provider.getId(), provider.getName(), provider.getNetworkCode(),
                maskEndpoint(provider.getRpcUrl()), provider.isEnabled(), provider.getPriority(),
                provider.isArchiveCapable(), provider.isDebugCapable(), provider.isBatchCapable(),
                provider.isWebSocketCapable(), provider.getMaxRequestBytes(), provider.getExpectedChainIdentity(),
                provider.getOperatorKey(), provider.getMaxRps(), provider.getRateLimitedUntil());
    }

    private static String maskEndpoint(String raw) {
        try {
            URI uri = URI.create(raw);
            String safe = uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
            if (uri.getRawPath() != null && !uri.getRawPath().isBlank() && !uri.getRawPath().equals("/"))
                safe += "/••••";
            if (uri.getRawQuery() != null) safe += "?••••";
            return safe;
        } catch (Exception ignored) {
            return "••••";
        }
    }
}
