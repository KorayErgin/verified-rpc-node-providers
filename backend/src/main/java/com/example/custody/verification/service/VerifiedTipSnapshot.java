package com.example.custody.verification.service;

import java.time.Instant;

public record VerifiedTipSnapshot(
        String networkCode,
        long tipHeight,
        String tipHash,
        Instant lastQuorumAt,
        long staleAfterMs,
        int activeProviderCount,
        int requiredAgreement,
        boolean operatorAware,
        String finality) {

    public boolean fresh() {
        return tipHeight >= 0
                && tipHash != null
                && !tipHash.isBlank()
                && lastQuorumAt != null
                && !lastQuorumAt.plusMillis(staleAfterMs).isBefore(Instant.now());
    }

    public String tipHeightHex() {
        return "0x" + Long.toHexString(Math.max(tipHeight, 0));
    }
}
