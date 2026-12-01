package com.example.custody.p2p.service;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class P2pConnectionTracker {
    private final ConcurrentHashMap<Long, AtomicInteger> active = new ConcurrentHashMap<>();

    public int count(Long nodeId) {
        return Math.max(0, active.getOrDefault(nodeId, new AtomicInteger()).get());
    }

    public void opened(Long nodeId) {
        active.computeIfAbsent(nodeId, ignored -> new AtomicInteger()).incrementAndGet();
    }

    public void closed(Long nodeId) {
        active.computeIfPresent(nodeId, (ignored, count) -> count.decrementAndGet() <= 0 ? null : count);
    }
}
