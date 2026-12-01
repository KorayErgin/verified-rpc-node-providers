package com.example.custody.routing.service;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ProviderCircuitBreaker {
    private static final int FAILURE_THRESHOLD = 3;
    private static final long OPEN_SECONDS = 30;
    private final ConcurrentHashMap<Long, State> states = new ConcurrentHashMap<>();

    public boolean isAvailable(Long providerId) {
        State state = states.get(providerId);
        if (state == null || state.openUntil() == null) return true;
        if (state.openUntil().isBefore(Instant.now())) {
            states.remove(providerId, state);
            return true;
        }
        return false;
    }

    public void success(Long providerId) {
        states.remove(providerId);
    }

    public void failure(Long providerId) {
        states.compute(providerId, (ignored, current) -> {
            int failures = current == null ? 1 : current.failures() + 1;
            Instant openUntil = failures >= FAILURE_THRESHOLD ? Instant.now().plusSeconds(OPEN_SECONDS) : null;
            return new State(failures, openUntil);
        });
    }

    private record State(int failures, Instant openUntil) {
    }
}
