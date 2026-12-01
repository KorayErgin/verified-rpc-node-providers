package com.example.custody.provider.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Provider {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String name;
    private String networkCode;
    @Column(length = 1000)
    private String rpcUrl;
    private boolean enabled = true;
    @Column(nullable = false, columnDefinition = "integer default 100")
    private int priority = 100;
    private boolean archiveCapable = true;
    private boolean debugCapable;
    private boolean batchCapable = true;
    private boolean webSocketCapable;
    private int maxRequestBytes = 1_048_576;
    @Column(length = 160)
    private String expectedChainIdentity;
    @Column(length = 64)
    private String operatorKey;
    @Column(nullable = false)
    private int maxRps = 75;
    private Instant rateLimitedUntil;
    @Column(nullable = false)
    private int rateLimitStrikes;

    public Provider(String name, String networkCode, String rpcUrl) {
        this.name = name;
        this.networkCode = networkCode;
        this.rpcUrl = rpcUrl;
    }

    public Provider(String name, String networkCode, String rpcUrl, int priority) {
        this(name, networkCode, rpcUrl);
        this.priority = priority;
    }

    public void configureCapabilities(boolean archiveCapable, boolean debugCapable, boolean batchCapable,
                                      boolean webSocketCapable, int maxRequestBytes, String expectedChainIdentity) {
        this.archiveCapable = archiveCapable;
        this.debugCapable = debugCapable;
        this.batchCapable = batchCapable;
        this.webSocketCapable = webSocketCapable;
        this.maxRequestBytes = maxRequestBytes;
        this.expectedChainIdentity = expectedChainIdentity;
    }

    public void setOperatorKey(String operatorKey) {
        this.operatorKey = operatorKey;
    }

}
