package com.example.custody.chainsync.service;

public record CheckpointCandidate(
        long height,
        String hash,
        Long parentHeight,
        String parentHash,
        Long blockTime,
        Long blockHeight,
        String metadataJson,
        String digest
) {
}
