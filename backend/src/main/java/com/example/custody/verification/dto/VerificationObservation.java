package com.example.custody.verification.dto;

public record VerificationObservation(
        Long providerId,
        String outcome,
        Long latencyMs,
        String resultDigest,
        String errorCode) {
}
