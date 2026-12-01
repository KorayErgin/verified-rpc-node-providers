package com.example.custody.broadcast.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

@Service
@RequiredArgsConstructor
public class TransactionFingerprintService {
    private final ObjectMapper objectMapper;

    public String fingerprint(String payload) {
        try {
            JsonNode root = objectMapper.readTree(payload);
            JsonNode params = root.path("params");
            String signedTransaction = extractSignedTransaction(params);
            if (signedTransaction == null || signedTransaction.isBlank()) {
                throw new IllegalArgumentException("Broadcast request does not contain a signed transaction");
            }
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(signedTransaction.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (Exception error) {
            throw new IllegalArgumentException("Could not fingerprint signed transaction", error);
        }
    }

    private String extractSignedTransaction(JsonNode params) {
        if (params.isArray() && !params.isEmpty()) {
            JsonNode first = params.get(0);
            if (first.isTextual()) return first.asText();
            if (first.isObject()) {
                for (String field : new String[]{"tx_blob", "transaction", "cbor", "bytes"}) {
                    if (first.path(field).isTextual()) return first.path(field).asText();
                }
                return first.toString();
            }
        }
        if (params.isObject()) {
            for (String field : new String[]{"tx_blob", "transaction", "cbor", "bytes"}) {
                if (params.path(field).isTextual()) return params.path(field).asText();
            }
        }
        return null;
    }
}
