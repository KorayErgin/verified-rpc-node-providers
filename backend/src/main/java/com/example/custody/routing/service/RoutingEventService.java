package com.example.custody.routing.service;

import com.example.custody.provider.entity.Provider;
import com.example.custody.routing.entity.RoutingEvent;
import com.example.custody.routing.repository.RoutingEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

@Service
@RequiredArgsConstructor
@Slf4j
public class RoutingEventService {
    private static final int MAX_BUFFERED_EVENTS = 10_000;
    private static final int FLUSH_BATCH_SIZE = 500;
    private final RoutingEventRepository eventRepository;
    private final ConcurrentLinkedQueue<RoutingEvent> pendingEvents = new ConcurrentLinkedQueue<>();
    private final AtomicInteger pendingCount = new AtomicInteger();

    public void record(String requestId, String networkCode, String rpcMethod, String rpcClassification,
                       String clientId, Provider provider,
                       String strategy, int attemptNumber, long latencyMs, String status, String reason) {
        RoutingEvent event = RoutingEvent.attempted(requestId, networkCode, rpcMethod, rpcClassification,
                clientId, provider.getId(),
                provider.getName(), strategy, attemptNumber, latencyMs, status, reason, Instant.now());
        pendingEvents.add(event);
        int count = pendingCount.incrementAndGet();
        while (count > MAX_BUFFERED_EVENTS) {
            if (pendingEvents.poll() != null) count = pendingCount.decrementAndGet();
            else break;
        }
    }

    @Scheduled(fixedDelayString = "${app.analytics.flush-interval-ms:1000}", initialDelayString = "${app.analytics.flush-interval-ms:1000}")
    @Transactional
    public void flushPendingEvents() {
        List<RoutingEvent> batch = new ArrayList<>(FLUSH_BATCH_SIZE);
        for (RoutingEvent event : pendingEvents) {
            batch.add(event);
            if (batch.size() == FLUSH_BATCH_SIZE) break;
        }
        if (batch.isEmpty()) return;
        try {
            eventRepository.saveAll(batch);
            eventRepository.flush();
            for (int index = 0; index < batch.size(); index++) {
                pendingEvents.poll();
                pendingCount.decrementAndGet();
            }
        } catch (RuntimeException error) {
            log.warn("Could not flush routing event batch ({} events): {}", batch.size(), error.getClass().getSimpleName());
            throw error;
        }
    }
}
