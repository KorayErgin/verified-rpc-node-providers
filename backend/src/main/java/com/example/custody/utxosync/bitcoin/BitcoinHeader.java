package com.example.custody.utxosync.bitcoin;

import java.math.BigInteger;

public record BitcoinHeader(
        long version,
        String previousHash,
        String merkleRoot,
        long time,
        long bits,
        long nonce,
        String rawHex,
        String hash,
        BigInteger target,
        BigInteger work
) {
    public String bitsHex() {
        return "%08x".formatted(bits);
    }
}
