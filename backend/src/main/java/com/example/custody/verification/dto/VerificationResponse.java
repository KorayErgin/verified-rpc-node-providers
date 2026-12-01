package com.example.custody.verification.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

public record VerificationResponse(
        String requestId,
        String networkCode,
        String rpcMethod,
        String rpcClassification,
        String status,
        int requiredQuorum,
        int eligibleProviders,
        int respondedProviders,
        int agreementCount,
        JsonNode result,
        List<VerificationObservation> observations) {
}
