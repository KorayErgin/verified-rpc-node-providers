package com.example.custody.p2p.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "p2p_node", indexes = @Index(name = "idx_p2p_network_enabled", columnList = "network_code,enabled"))
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class P2pNode {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 120)
    private String name;
    @Column(name = "network_code", nullable = false, length = 80)
    private String networkCode;
    @Column(nullable = false)
    private String host;
    @Column(nullable = false)
    private int port;
    @Column(nullable = false)
    private int priority = 100;
    @Column(nullable = false)
    private int maxConnections = 100;
    @Column(nullable = false)
    private boolean enabled = true;
    @Column(nullable = false, length = 20)
    private String status = "UNKNOWN";
    private Long lastLatencyMs;
    private Long lastPeerHeight;
    private Integer peerProtocolVersion;
    private Instant lastCheckedAt;
    private Instant lastHandshakeAt;
    private Instant lastGatewaySessionAt;
    @Column(length = 200)
    private String lastError;

    public P2pNode(String name, String networkCode, String host, int port, int priority, int maxConnections) {
        this.name = name;
        this.networkCode = networkCode;
        this.host = host;
        this.port = port;
        this.priority = priority;
        this.maxConnections = maxConnections;
    }
}
