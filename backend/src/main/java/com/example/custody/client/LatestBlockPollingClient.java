package com.example.custody.client;

import com.example.custody.health.service.HealthCheckService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Periodically requests the latest chain height from every enabled RPC provider. */
@Component
@RequiredArgsConstructor
@Slf4j
public class LatestBlockPollingClient {
    private final HealthCheckService healthCheckService;

    @Scheduled(fixedDelayString = "${app.client.poll-interval-ms:15000}",
            initialDelayString = "${app.client.initial-delay-ms:8000}")
    public void pollEnabledProviders() {
        try {
            int checked = healthCheckService.checkEnabledProviders();
            log.info("Latest block polling completed: {} enabled RPC providers checked", checked);
        } catch (Exception error) {
            log.error("Periodic latest block polling failed: {}", error.getClass().getSimpleName());
        }
    }
}
