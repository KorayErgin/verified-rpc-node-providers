package com.example.custody.provider.controller;

import com.example.custody.provider.dto.EnabledRequest;
import com.example.custody.provider.dto.OperatorKeyRequest;
import com.example.custody.provider.dto.MaxRpsRequest;
import com.example.custody.provider.dto.PriorityRequest;
import com.example.custody.provider.dto.ProviderRequest;
import com.example.custody.provider.dto.ProviderResponse;
import com.example.custody.provider.service.ProviderService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/providers")
@RequiredArgsConstructor
public class ProviderController {
    private final ProviderService providerService;

    @GetMapping
    public List<ProviderResponse> listProviders() {
        return providerService.findAll();
    }

    @PostMapping
    public ProviderResponse createProvider(@RequestBody ProviderRequest request) {
        return providerService.create(request);
    }

    @PatchMapping("/{id}/enabled")
    public ProviderResponse setEnabled(@PathVariable Long id, @RequestBody EnabledRequest request) {
        return providerService.setEnabled(id, request.enabled());
    }

    @PatchMapping("/{id}/priority")
    public ProviderResponse setPriority(@PathVariable Long id, @RequestBody PriorityRequest request) {
        return providerService.setPriority(id, request.priority());
    }

    @PatchMapping("/{id}/operator-key")
    public ProviderResponse setOperatorKey(@PathVariable Long id, @RequestBody OperatorKeyRequest request) {
        return providerService.setOperatorKey(id, request.operatorKey());
    }

    @PatchMapping("/{id}/max-rps")
    public ProviderResponse setMaxRps(@PathVariable Long id, @RequestBody MaxRpsRequest request) {
        return providerService.setMaxRps(id, request.maxRps());
    }

    @DeleteMapping("/{id}")
    public void deleteProvider(@PathVariable Long id) {
        providerService.delete(id);
    }
}
