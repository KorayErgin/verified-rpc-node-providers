package com.example.custody.p2p.dto;

public record P2pNodeRequest(String name, String networkCode, String host, int port, int priority, int maxConnections) {
}
