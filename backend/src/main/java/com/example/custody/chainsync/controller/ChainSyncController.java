package com.example.custody.chainsync.controller;

import com.example.custody.chainsync.service.ChainSyncAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/chain-sync")
@RequiredArgsConstructor
public class ChainSyncController {
    private final ChainSyncAdminService service;

    @GetMapping("/{networkCode}")
    public ChainSyncAdminService.SyncView get(@PathVariable String networkCode) {
        return service.get(networkCode);
    }

    @PutMapping("/{networkCode}")
    public ChainSyncAdminService.SyncView update(@PathVariable String networkCode,
                                                  @RequestBody ChainSyncAdminService.SyncPolicyRequest request) {
        return service.update(networkCode, request);
    }

    @GetMapping("/{networkCode}/observations")
    public List<ChainSyncAdminService.ObservationView> observations(
            @PathVariable String networkCode, @RequestParam(defaultValue = "50") int limit) {
        return service.observations(networkCode, limit);
    }
}
