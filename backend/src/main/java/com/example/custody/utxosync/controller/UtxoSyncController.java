package com.example.custody.utxosync.controller;

import com.example.custody.utxosync.service.UtxoSyncAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/utxo-sync")
@RequiredArgsConstructor
public class UtxoSyncController {
    private final UtxoSyncAdminService service;

    @GetMapping("/{networkCode}")
    public UtxoSyncAdminService.SyncView get(@PathVariable String networkCode) {
        return service.get(networkCode);
    }

    @PutMapping("/{networkCode}")
    public UtxoSyncAdminService.SyncView update(@PathVariable String networkCode,
            @RequestBody UtxoSyncAdminService.SyncPolicyRequest request) {
        return service.update(networkCode, request);
    }

    @GetMapping("/{networkCode}/observations")
    public List<UtxoSyncAdminService.ObservationView> observations(
            @PathVariable String networkCode,
            @RequestParam(defaultValue = "50") int limit) {
        return service.observations(networkCode, limit);
    }
}
