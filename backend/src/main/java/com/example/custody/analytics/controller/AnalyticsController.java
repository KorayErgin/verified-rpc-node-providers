package com.example.custody.analytics.controller;

import com.example.custody.analytics.dto.AnalyticsSummaryResponse;
import com.example.custody.analytics.dto.RoutingEventResponse;
import com.example.custody.analytics.service.AnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
public class AnalyticsController {
    private final AnalyticsService analyticsService;

    @GetMapping("/summary")
    public AnalyticsSummaryResponse summary() {
        return analyticsService.summary();
    }

    @GetMapping("/events")
    public List<RoutingEventResponse> events() {
        return analyticsService.recentEvents();
    }
}
