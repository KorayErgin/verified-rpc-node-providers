package com.example.custody.auth.controller;

import com.example.custody.auth.dto.LoginRequest;
import com.example.custody.auth.dto.LoginResponse;
import com.example.custody.auth.dto.ServiceTokenRequest;
import com.example.custody.auth.dto.ServiceTokenResponse;
import com.example.custody.auth.service.AuthService;
import com.example.custody.auth.service.ServiceClientAuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {
    private final AuthService authService;
    private final ServiceClientAuthService serviceClientAuthService;

    @PostMapping("/login")
    public LoginResponse login(@RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @PostMapping("/service-token")
    public ServiceTokenResponse serviceToken(@RequestBody ServiceTokenRequest request) {
        return serviceClientAuthService.token(request);
    }
}
