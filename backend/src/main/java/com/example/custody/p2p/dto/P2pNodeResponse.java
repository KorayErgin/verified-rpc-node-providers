package com.example.custody.p2p.dto;

import com.example.custody.p2p.entity.P2pNode;

import java.time.Instant;

public record P2pNodeResponse(Long id, String name, String networkCode, String host, int port,
                              int priority, int maxConnections, boolean enabled, String status,
                              Long lastLatencyMs, Long lastPeerHeight, Integer peerProtocolVersion,
                              Instant lastCheckedAt, Instant lastHandshakeAt, Instant lastGatewaySessionAt, String lastError,
                              int activeConnections) {
    public static P2pNodeResponse from(P2pNode node, int activeConnections) {
        return new P2pNodeResponse(node.getId(), node.getName(), node.getNetworkCode(), node.getHost(), node.getPort(),
                node.getPriority(), node.getMaxConnections(), node.isEnabled(), node.getStatus(), node.getLastLatencyMs(),
                node.getLastPeerHeight(), node.getPeerProtocolVersion(), node.getLastCheckedAt(), node.getLastHandshakeAt(),
                node.getLastGatewaySessionAt(), node.getLastError(), activeConnections);
    }
}
