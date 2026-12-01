package com.example.custody.verification.service;

import java.util.Set;

public record VerificationContext(
        Set<Long> allowedProviderIds,
        Integer requiredAgreement,
        boolean onePerOperator,
        boolean liveSyncThreshold) {

    public static VerificationContext defaults() {
        return new VerificationContext(null, null, false, false);
    }
}
