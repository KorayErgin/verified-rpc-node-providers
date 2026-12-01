package com.example.custody.routing.controller;

import com.example.custody.routing.dto.RoutingPolicyRequest;
import com.example.custody.routing.dto.RoutingPolicyResponse;
import com.example.custody.routing.service.RoutingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/routing/policies")
@RequiredArgsConstructor
public class RoutingPolicyController {
    private final RoutingService routingService;

    @GetMapping
    public List<RoutingPolicyResponse> list() {
        return routingService.listPolicies();
    }

    @PutMapping("/{networkCode}")
    public RoutingPolicyResponse save(@PathVariable String networkCode, @RequestBody RoutingPolicyRequest request) {
        return routingService.savePolicy(networkCode, request);
    }
}
