package com.example.custody.auth.dto;

public record LoginResponse(String accessToken, String username, String role, String expiresAt) {
}
