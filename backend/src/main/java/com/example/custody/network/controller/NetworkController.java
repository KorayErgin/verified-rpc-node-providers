package com.example.custody.network.controller;

import com.example.custody.network.NetworkDefinition;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/networks")
@RequiredArgsConstructor
public class NetworkController {
    private final NetworkRpcAdapterRegistry adapters;

    @GetMapping
    public List<NetworkDefinition> list() {
        return adapters.networks();
    }
}
