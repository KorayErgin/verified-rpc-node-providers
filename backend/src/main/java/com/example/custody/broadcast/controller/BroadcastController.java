package com.example.custody.broadcast.controller;

import com.example.custody.broadcast.dto.BroadcastStatusResponse;
import com.example.custody.broadcast.service.BroadcastIntentService;
import com.example.custody.broadcast.service.BroadcastReconciliationService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/broadcasts")
@RequiredArgsConstructor
public class BroadcastController {
    private final BroadcastIntentService broadcastIntentService;
    private final BroadcastReconciliationService reconciliationService;

    @GetMapping("/{idempotencyKey}")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','ROLE_SERVICE')")
    public BroadcastStatusResponse status(@PathVariable String idempotencyKey,
                                          @RequestParam String networkCode,
                                          Authentication authentication) {
        return broadcastIntentService.status(clientId(authentication), networkCode.toUpperCase(), idempotencyKey);
    }

    @PostMapping("/{idempotencyKey}/reconcile")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','ROLE_SERVICE')")
    public BroadcastStatusResponse reconcile(@PathVariable String idempotencyKey,
                                             @RequestParam String networkCode,
                                             Authentication authentication) {
        return reconciliationService.reconcile(clientId(authentication), networkCode.toUpperCase(), idempotencyKey);
    }

    private String clientId(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwt
                && "service".equals(jwt.getToken().getClaimAsString("client_type"))) {
            return jwt.getToken().getSubject();
        }
        return "human-admin";
    }
}
