package com.example.custody.auth.dto;

import java.util.List;

public record ServiceTokenResponse(String accessToken, String tokenType, long expiresIn, List<String> scopes) {
}
