package com.example.custody.verification.binding;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Quorum-time commitment over Solana block transactions.
 * {@code signaturesCommitment} freezes ordered signature sets.
 * {@code transactionsCommitment} additionally freezes structured message bodies when
 * sync ingests full transaction details.
 */
@Component
public class SolanaSignaturesCommitment {
    public String fromBlock(JsonNode block) {
        return digest(extractSignatureGroups(block));
    }

    public String transactionsCommitmentFromBlock(JsonNode block) {
        List<String> lines = new ArrayList<>();
        for (JsonNode tx : transactions(block)) {
            List<String> signatures = signaturesOf(tx);
            if (signatures.isEmpty())
                throw new IllegalArgumentException("SOLANA_TX_SIGNATURES_EMPTY");
            JsonNode message = messageOf(tx);
            if (message == null || message.isNull() || !message.isObject())
                throw new IllegalArgumentException("SOLANA_TX_MESSAGE_REQUIRED");
            lines.add(String.join(",", signatures) + "|" + messageFingerprint(message));
        }
        return sha256Hex(String.join("\n", lines) + "\n");
    }

    public String digest(List<List<String>> signatureGroups) {
        StringBuilder payload = new StringBuilder();
        for (List<String> group : signatureGroups) {
            if (group == null || group.isEmpty())
                throw new IllegalArgumentException("SOLANA_TX_SIGNATURES_EMPTY");
            payload.append(String.join(",", group)).append('\n');
        }
        return sha256Hex(payload.toString());
    }

    public List<List<String>> extractSignatureGroups(JsonNode block) {
        List<List<String>> groups = new ArrayList<>();
        for (JsonNode tx : transactions(block)) {
            List<String> signatures = signaturesOf(tx);
            if (signatures.isEmpty())
                throw new IllegalArgumentException("SOLANA_TX_SIGNATURES_EMPTY");
            groups.add(signatures);
        }
        return groups;
    }

    public JsonNode requireTransaction(JsonNode block, String signature) {
        for (JsonNode tx : transactions(block)) {
            for (String candidate : signaturesOf(tx)) {
                if (signature.equals(candidate)) return tx;
            }
        }
        throw new IllegalArgumentException("SOLANA_TX_NOT_IN_BLOCK");
    }

    public void requireMessageMatch(JsonNode getTransactionResult, JsonNode blockTx) {
        JsonNode resultMessage = messageOf(getTransactionResult);
        JsonNode blockMessage = messageOf(blockTx);
        if (resultMessage == null || !resultMessage.isObject()) {
            if (blockMessage != null && blockMessage.isObject())
                throw new IllegalArgumentException("SOLANA_TX_MESSAGE_MISSING");
            return;
        }
        if (blockMessage == null || !blockMessage.isObject())
            throw new IllegalArgumentException("SOLANA_TX_MESSAGE_NOT_IN_BLOCK");
        if (!messageFingerprint(resultMessage).equals(messageFingerprint(blockMessage)))
            throw new IllegalArgumentException("SOLANA_TX_MESSAGE_MISMATCH");
    }

    public String messageFingerprint(JsonNode message) {
        StringBuilder payload = new StringBuilder();
        payload.append("bh=").append(text(message, "recentBlockhash")).append('\n');
        JsonNode accountKeys = message.get("accountKeys");
        if (accountKeys != null && accountKeys.isArray()) {
            for (JsonNode key : accountKeys) {
                if (key != null && key.isTextual())
                    payload.append("ak=").append(key.asText()).append('\n');
                else if (key != null && key.isObject() && key.path("pubkey").isTextual())
                    payload.append("ak=").append(key.path("pubkey").asText()).append('\n');
            }
        }
        JsonNode instructions = message.get("instructions");
        if (instructions != null && instructions.isArray()) {
            for (JsonNode ix : instructions) {
                payload.append("ix=")
                        .append(ix.path("programIdIndex").asText(""))
                        .append('|')
                        .append(joinNumericOrText(ix.get("accounts")))
                        .append('|')
                        .append(ix.path("data").asText(""))
                        .append('\n');
            }
        }
        if (message.has("header") && message.path("header").isObject()) {
            JsonNode header = message.path("header");
            payload.append("hd=")
                    .append(header.path("numRequiredSignatures").asText(""))
                    .append('|')
                    .append(header.path("numReadonlySignedAccounts").asText(""))
                    .append('|')
                    .append(header.path("numReadonlyUnsignedAccounts").asText(""))
                    .append('\n');
        }
        return sha256Hex(payload.toString());
    }

    private List<JsonNode> transactions(JsonNode block) {
        if (block == null || !block.isObject())
            throw new IllegalArgumentException("SOLANA_BLOCK_RESULT_INVALID");
        JsonNode transactions = block.get("transactions");
        if (transactions == null || transactions.isNull())
            throw new IllegalArgumentException("SOLANA_TX_DETAILS_REQUIRED");
        if (!transactions.isArray())
            throw new IllegalArgumentException("SOLANA_TX_DETAILS_INVALID");
        List<JsonNode> out = new ArrayList<>();
        transactions.forEach(out::add);
        return out;
    }

    private JsonNode messageOf(JsonNode tx) {
        if (tx == null || tx.isNull() || tx.isArray() || tx.isTextual()) return null;
        if (tx.path("transaction").path("message").isObject())
            return tx.path("transaction").path("message");
        if (tx.path("message").isObject()) return tx.path("message");
        return null;
    }

    private List<String> signaturesOf(JsonNode tx) {
        List<String> signatures = new ArrayList<>();
        if (tx == null || tx.isNull()) return signatures;
        if (tx.isArray()) {
            tx.forEach(item -> {
                if (item != null && item.isTextual() && !item.asText().isBlank())
                    signatures.add(item.asText());
            });
            return signatures;
        }
        if (tx.isTextual() && !tx.asText().isBlank()) {
            signatures.add(tx.asText());
            return signatures;
        }
        collectTextual(tx.path("transaction").path("signatures"), signatures);
        collectTextual(tx.path("signatures"), signatures);
        return signatures;
    }

    private void collectTextual(JsonNode node, List<String> out) {
        if (node == null || !node.isArray()) return;
        for (JsonNode item : node) {
            if (item != null && item.isTextual() && !item.asText().isBlank())
                out.add(item.asText());
        }
    }

    private String joinNumericOrText(JsonNode node) {
        if (node == null || !node.isArray()) return "";
        List<String> parts = new ArrayList<>();
        node.forEach(item -> {
            if (item == null || item.isNull()) return;
            if (item.isNumber() || item.isTextual()) parts.add(item.asText());
        });
        return String.join(",", parts);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : "";
    }

    private String sha256Hex(String payload) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(StandardCharsets.UTF_8))).toLowerCase(Locale.ROOT);
        } catch (Exception error) {
            throw new IllegalArgumentException("SOLANA_SIGNATURES_COMMITMENT_HASH_ERROR");
        }
    }
}
