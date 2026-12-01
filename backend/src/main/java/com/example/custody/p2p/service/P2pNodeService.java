package com.example.custody.p2p.service;

import com.example.custody.p2p.dto.P2pNodeRequest;
import com.example.custody.alert.service.AlertService;
import com.example.custody.p2p.dto.P2pNodeResponse;
import com.example.custody.p2p.entity.P2pNode;
import com.example.custody.p2p.repository.P2pNodeRepository;
import com.example.custody.client.UtxoP2pPollingClient;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class P2pNodeService {
    private static final Set<String> UTXO_NETWORKS = Set.of("BITCOIN_MAINNET", "BITCOIN_SIGNET", "DOGECOIN_MAINNET", "LITECOIN_MAINNET");
    private final P2pNodeRepository repository;
    private final AlertService alertService;
    private final P2pConnectionTracker connectionTracker;
    private final UtxoP2pPollingClient p2pPollingClient;
    private final ConcurrentHashMap<Long, Long> failoverCooldowns = new ConcurrentHashMap<>();
    @Value("${app.p2p.failover-cooldown-ms:30000}")
    private long failoverCooldownMs;

    @Transactional(readOnly = true)
    public List<P2pNodeResponse> list() {
        return repository.findAll().stream().sorted(Comparator.comparing(P2pNode::getNetworkCode)
                        .thenComparingInt(P2pNode::getPriority).thenComparing(P2pNode::getId))
                .map(node -> P2pNodeResponse.from(node, connectionTracker.count(node.getId()))).toList();
    }

    @Transactional
    public P2pNodeResponse create(P2pNodeRequest request) {
        validate(request);
        P2pNode node = repository.save(new P2pNode(request.name().trim(), request.networkCode().trim().toUpperCase(Locale.ROOT),
                request.host().trim(), request.port(), request.priority() < 1 ? 100 : request.priority(),
                request.maxConnections() < 1 ? 100 : request.maxConnections()));
        return P2pNodeResponse.from(node, 0);
    }

    @Transactional
    public P2pNodeResponse setEnabled(Long id, boolean enabled) {
        P2pNode node = find(id);
        failoverCooldowns.remove(id);
        node.setEnabled(enabled);
        node.setStatus(enabled ? "UNKNOWN" : "DISABLED");
        node.setLastError(null);
        if (!enabled) {
            alertService.syncP2pNode(node.getId(), node.getName(), node.getNetworkCode(), node.getStatus(), null, Instant.now());
        }
        return P2pNodeResponse.from(repository.save(node), connectionTracker.count(id));
    }

    @Transactional
    public P2pNodeResponse setPriority(Long id, int priority) {
        if (priority < 1 || priority > 999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Priority must be between 1 and 999");
        }
        P2pNode node = find(id);
        node.setPriority(priority);
        return P2pNodeResponse.from(repository.save(node), connectionTracker.count(id));
    }

    @Transactional
    public void delete(Long id) {
        P2pNode node = find(id);
        alertService.syncP2pNode(node.getId(), node.getName(), node.getNetworkCode(), "DISABLED", null, Instant.now());
        repository.delete(node);
    }

    @Transactional(readOnly = true)
    public List<P2pNode> candidatesForConnection(String networkCode) {
        return repository.findByNetworkCodeAndEnabledTrue(networkCode).stream()
                .filter(node -> !"UNHEALTHY".equals(node.getStatus()))
                .filter(node -> !isInFailoverCooldown(node.getId()))
                .filter(node -> connectionTracker.count(node.getId()) < node.getMaxConnections())
                .sorted(Comparator.comparingInt((P2pNode node) -> "HEALTHY".equals(node.getStatus()) ? 0 : 1)
                        .thenComparingDouble(node -> connectionTracker.count(node.getId()) / (double) node.getMaxConnections())
                        .thenComparingInt(P2pNode::getPriority).thenComparing(P2pNode::getId)).toList();
    }

    @Transactional
    public void recordGatewaySession(Long nodeId) {
        repository.findById(nodeId).ifPresent(node -> {
            node.setLastGatewaySessionAt(Instant.now());
            repository.save(node);
        });
    }

    @Transactional
    public void markTransportFailure(Long nodeId, String reason) {
        repository.findById(nodeId).ifPresent(node -> {
            if (!node.isEnabled()) return;
            long cooldownNanos = Math.max(0, failoverCooldownMs) * 1_000_000L;
            failoverCooldowns.put(nodeId, System.nanoTime() + cooldownNanos);
            node.setStatus("UNHEALTHY");
            node.setLastCheckedAt(Instant.now());
            String message = reason == null || reason.isBlank() ? "P2P upstream connection ended" : reason;
            node.setLastError(message.substring(0, Math.min(200, message.length())));
            repository.save(node);
            alertService.syncP2pNode(node.getId(), node.getName(), node.getNetworkCode(), node.getStatus(), node.getLastError(), node.getLastCheckedAt());
        });
    }

    @Scheduled(fixedDelayString = "${app.p2p.health-interval-ms:15000}",
            initialDelayString = "${app.p2p.health-initial-delay-ms:10000}")
    @Transactional
    public void checkEnabledNodes() {
        for (P2pNode node : repository.findAllByEnabledTrueOrderByNetworkCodeAscPriorityAscIdAsc()) {
            long started = System.nanoTime();
            node.setLastCheckedAt(Instant.now());
            try {
                UtxoP2pPollingClient.PeerSnapshot peer = p2pPollingClient.poll(
                        node.getNetworkCode(), node.getHost(), node.getPort());
                node.setLastLatencyMs(peer.latencyMs());
                node.setLastPeerHeight(peer.height());
                node.setPeerProtocolVersion(peer.protocolVersion());
                node.setLastHandshakeAt(peer.checkedAt());
                if (isInFailoverCooldown(node.getId())) {
                    node.setStatus("UNHEALTHY");
                } else {
                    node.setStatus("HEALTHY");
                    node.setLastError(null);
                }
            } catch (Exception error) {
                node.setLastLatencyMs((System.nanoTime() - started) / 1_000_000);
                node.setStatus("UNHEALTHY");
                node.setLastError("P2P_HANDSHAKE_" + error.getClass().getSimpleName().toUpperCase(Locale.ROOT));
            }
            alertService.syncP2pNode(node.getId(), node.getName(), node.getNetworkCode(), node.getStatus(), node.getLastError(), node.getLastCheckedAt());
        }
    }

    private void validate(P2pNodeRequest request) {
        if (request == null || blank(request.name()) || blank(request.networkCode()) || blank(request.host()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Node name, UTXO network, host, and port are required");
        String network = request.networkCode().trim().toUpperCase();
        if (!UTXO_NETWORKS.contains(network))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "P2P gateway currently supports Bitcoin, Dogecoin, and Litecoin");
        if (request.port() < 1 || request.port() > 65535 || request.priority() > 999
                || request.maxConnections() > 100000 || request.maxConnections() < 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Port, priority, or connection limit is outside the supported range");
        String host = request.host().trim();
        if (host.contains("://"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "P2P host must be the address of a Bitcoin Signet node, not an RPC URL. Enter only the node hostname or IP.");
        if (host.length() > 255 || !host.matches("[A-Za-z0-9.:-]+"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Host must be an IP address or DNS hostname without a scheme or path");
    }

    private P2pNode find(Long id) {
        return repository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "P2P node not found"));
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private boolean isInFailoverCooldown(Long nodeId) {
        Long expiresAt = failoverCooldowns.get(nodeId);
        if (expiresAt == null) return false;
        if (System.nanoTime() < expiresAt) return true;
        failoverCooldowns.remove(nodeId, expiresAt);
        return false;
    }
}
