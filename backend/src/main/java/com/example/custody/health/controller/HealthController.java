package com.example.custody.health.controller;

import com.example.custody.health.dto.HealthHistoryPoint;
import com.example.custody.health.dto.ProviderHealthResponse;
import com.example.custody.health.service.HealthCheckService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/health")
@RequiredArgsConstructor
public class HealthController {
    private final HealthCheckService healthCheckService;

    @GetMapping("/providers")
    public List<ProviderHealthResponse> providers() {
        return healthCheckService.latestByProvider();
    }

    @GetMapping("/history")
    public List<HealthHistoryPoint> history(@RequestParam(defaultValue = "24") int hours) {
        return healthCheckService.history(hours);
    }
}
