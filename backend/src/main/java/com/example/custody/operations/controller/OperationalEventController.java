package com.example.custody.operations.controller;

import com.example.custody.operations.service.OperationalEventService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/operations/events")
@RequiredArgsConstructor
public class OperationalEventController {
    private final OperationalEventService service;

    @GetMapping
    public List<OperationalEventService.EventView> recent(
            @RequestParam(required = false) String networkCode,
            @RequestParam(defaultValue = "100") int limit) {
        return service.recent(networkCode, limit);
    }
}
