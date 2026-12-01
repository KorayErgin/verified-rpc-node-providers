package com.example.custody.p2p.controller;

import com.example.custody.p2p.dto.P2pEnabledRequest;
import com.example.custody.p2p.dto.P2pNodeRequest;
import com.example.custody.p2p.dto.P2pNodeResponse;
import com.example.custody.p2p.dto.P2pPriorityRequest;
import com.example.custody.p2p.service.P2pNodeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/p2p/nodes")
@RequiredArgsConstructor
public class P2pNodeController {
    private final P2pNodeService p2pNodeService;

    @GetMapping
    public List<P2pNodeResponse> list() {
        return p2pNodeService.list();
    }

    @PostMapping
    public P2pNodeResponse create(@RequestBody P2pNodeRequest request) {
        return p2pNodeService.create(request);
    }

    @PatchMapping("/{id}/enabled")
    public P2pNodeResponse enabled(@PathVariable Long id, @RequestBody P2pEnabledRequest request) {
        return p2pNodeService.setEnabled(id, request.enabled());
    }

    @PatchMapping("/{id}/priority")
    public P2pNodeResponse priority(@PathVariable Long id, @RequestBody P2pPriorityRequest request) {
        return p2pNodeService.setPriority(id, request.priority());
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        p2pNodeService.delete(id);
    }
}
