package com.example.custody.provider.dto;

public record ProviderRequest(
        String name,
        String networkCode,
        String rpcUrl,
        int priority,
        boolean archiveCapable,
        boolean debugCapable,
        Boolean batchCapable,
        boolean webSocketCapable,
        Integer maxRequestBytes,
        String expectedChainIdentity,
        String operatorKey,
        Integer maxRps) {

    public ProviderRequest(String name, String networkCode, String rpcUrl, int priority) {
        this(name, networkCode, rpcUrl, priority, true, false, true,
                rpcUrl != null && (rpcUrl.startsWith("ws://") || rpcUrl.startsWith("wss://")),
                1_048_576, null, null, 75);
    }

    public ProviderRequest(String name, String networkCode, String rpcUrl, int priority, String operatorKey) {
        this(name, networkCode, rpcUrl, priority, true, false, true,
                rpcUrl != null && (rpcUrl.startsWith("ws://") || rpcUrl.startsWith("wss://")),
                1_048_576, null, operatorKey, 75);
    }
}
