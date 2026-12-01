package com.example.custody.network;

import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.repository.ProviderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class ProviderRateLimitService {
    private static final double UTILIZATION = 0.80;
    private static final double RECOVERY_UTILIZATION = 0.25;
    private static final long DEFAULT_BACKOFF_SECONDS = 60;
    private static final long MAX_BACKOFF_SECONDS = 180;
    private static final long MAX_RETRY_AFTER_SECONDS = 900;
    private static final long RECOVERY_PROBE_SECONDS = 60;
    private static final long RAMP_UP_SECONDS = 60;

    private final ProviderRepository providers;
    private final ConcurrentHashMap<Long, Window> windows = new ConcurrentHashMap<>();

    public void beforeRequest(Provider provider) {
        if (provider.getId() == null) return;
        Window window = windows.computeIfAbsent(provider.getId(), ignored ->
                new Window(provider.getRateLimitedUntil(), provider.getRateLimitStrikes()));
        synchronized (window) {
            Instant now = Instant.now();
            Instant persisted = provider.getRateLimitedUntil();
            Instant cooldown = later(window.cooldownUntil, persisted);
            if (cooldown != null && cooldown.isAfter(now)) {
                if (window.nextProbeAt == null) {
                    long wait = Math.min(RECOVERY_PROBE_SECONDS,
                            Math.max(1, Duration.between(now, cooldown).toSeconds()));
                    window.nextProbeAt = now.plusSeconds(wait);
                    throw new RpcTransportException("UPSTREAM_RATE_LIMITED", null);
                }
                if (window.nextProbeAt.isAfter(now))
                    throw new RpcTransportException("UPSTREAM_RATE_LIMITED", null);
                window.nextProbeAt = now.plusSeconds(RECOVERY_PROBE_SECONDS);
            }
            long second = now.getEpochSecond();
            if (window.epochSecond != second) {
                window.epochSecond = second;
                window.requests = 0;
            }
            double utilization = window.rampUntil != null && window.rampUntil.isAfter(now)
                    ? RECOVERY_UTILIZATION : UTILIZATION;
            int safeRps = Math.max(1, (int) Math.floor(provider.getMaxRps() * utilization));
            if (window.requests >= safeRps)
                throw new RpcTransportException("LOCAL_RATE_LIMITED", null);
            window.requests++;
        }
    }

    @Transactional
    public void upstreamRateLimited(Provider provider, Duration retryAfter) {
        if (provider.getId() == null) return;
        Window window = windows.computeIfAbsent(provider.getId(), ignored -> new Window(null, 0));
        Instant until;
        int strikes;
        synchronized (window) {
            strikes = Math.min(10, Math.max(window.strikes, provider.getRateLimitStrikes()) + 1);
            long exponential = Math.min(MAX_BACKOFF_SECONDS,
                    DEFAULT_BACKOFF_SECONDS * (1L << Math.min(4, strikes - 1)));
            long seconds = retryAfter == null ? exponential
                    : Math.max(exponential, Math.min(MAX_RETRY_AFTER_SECONDS, retryAfter.toSeconds()));
            Instant now = Instant.now();
            until = now.plusSeconds(Math.max(1, seconds));
            window.cooldownUntil = until;
            window.nextProbeAt = retryAfter == null
                    ? now.plusSeconds(RECOVERY_PROBE_SECONDS) : until;
            window.strikes = strikes;
        }
        provider.setRateLimitedUntil(until);
        provider.setRateLimitStrikes(strikes);
        providers.findById(provider.getId()).ifPresent(stored -> {
            stored.setRateLimitedUntil(until);
            stored.setRateLimitStrikes(strikes);
            providers.save(stored);
        });
    }

    @Transactional
    public void success(Provider provider) {
        if (provider.getId() == null) return;
        Window window = windows.get(provider.getId());
        if (window == null) return;
        boolean reset;
        synchronized (window) {
            reset = window.strikes > 0;
            if (reset) {
                window.strikes = 0;
                window.cooldownUntil = null;
                window.nextProbeAt = null;
                window.rampUntil = Instant.now().plusSeconds(RAMP_UP_SECONDS);
            }
        }
        if (reset) {
            provider.setRateLimitedUntil(null);
            provider.setRateLimitStrikes(0);
            providers.findById(provider.getId()).ifPresent(stored -> {
            stored.setRateLimitedUntil(null);
            stored.setRateLimitStrikes(0);
            providers.save(stored);
            });
        }
    }

    private Instant later(Instant first, Instant second) {
        if (first == null) return second;
        if (second == null) return first;
        return first.isAfter(second) ? first : second;
    }

    private static final class Window {
        private long epochSecond;
        private int requests;
        private Instant cooldownUntil;
        private Instant nextProbeAt;
        private Instant rampUntil;
        private int strikes;

        private Window(Instant cooldownUntil, int strikes) {
            this.cooldownUntil = cooldownUntil;
            this.strikes = strikes;
        }
    }
}
