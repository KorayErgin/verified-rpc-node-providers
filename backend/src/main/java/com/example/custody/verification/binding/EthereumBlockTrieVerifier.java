package com.example.custody.verification.binding;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

@Component
public class EthereumBlockTrieVerifier {
    public String receiptsRoot(List<JsonNode> receipts) {
        EthereumHexaryTrie trie = new EthereumHexaryTrie();
        for (int i = 0; i < receipts.size(); i++)
            trie.put(rlpIndex(i), encodeReceipt(receipts.get(i)));
        return "0x" + HexFormat.of().formatHex(trie.rootHash());
    }

    public void requireReceiptsRoot(String expectedRoot, List<JsonNode> receipts) {
        String actual = receiptsRoot(receipts);
        if (!normalize(expectedRoot).equals(actual))
            throw new IllegalArgumentException("ETH_RECEIPTS_ROOT_MISMATCH");
    }

    public JsonNode requireReceipt(List<JsonNode> receipts, String txHash) {
        String wanted = normalize(txHash);
        for (JsonNode receipt : receipts) {
            String hash = text(receipt, "transactionHash");
            if (wanted.equals(normalize(hash))) return receipt;
        }
        throw new IllegalArgumentException("ETH_RECEIPT_NOT_IN_BLOCK");
    }

    public void requireReceiptMatches(JsonNode expected, JsonNode actual) {
        if (expected.has("type") || actual.has("type"))
            requireSameQuantity(expected, actual, "type");
        requireSame(expected, actual, "status");
        requireSame(expected, actual, "cumulativeGasUsed");
        requireSame(expected, actual, "logsBloom");
        requireSame(expected, actual, "transactionHash");
        requireSame(expected, actual, "blockHash");
        requireSame(expected, actual, "blockNumber");
        if (expected.path("logs").size() != actual.path("logs").size())
            throw new IllegalArgumentException("ETH_RECEIPT_LOGS_MISMATCH");
        for (int i = 0; i < expected.path("logs").size(); i++) {
            JsonNode a = expected.path("logs").get(i);
            JsonNode b = actual.path("logs").get(i);
            requireSame(a, b, "address");
            requireSame(a, b, "data");
            if (a.path("topics").size() != b.path("topics").size())
                throw new IllegalArgumentException("ETH_RECEIPT_TOPICS_MISMATCH");
            for (int t = 0; t < a.path("topics").size(); t++) {
                if (!normalize(a.path("topics").get(t).asText())
                        .equals(normalize(b.path("topics").get(t).asText())))
                    throw new IllegalArgumentException("ETH_RECEIPT_TOPICS_MISMATCH");
            }
        }
    }

    byte[] encodeReceipt(JsonNode receipt) {
        // Post-Byzantium legacy RLP: [status, cumulativeGasUsed, logsBloom, logs]
        // EIP-2718 typed receipts: type || RLP([...])
        BigInteger status = parseQuantity(text(receipt, "status"));
        BigInteger cumulative = parseQuantity(text(receipt, "cumulativeGasUsed"));
        byte[] bloom = hexBytes(text(receipt, "logsBloom"));
        if (bloom.length != 256) throw new IllegalArgumentException("ETH_LOGS_BLOOM_INVALID");
        List<byte[]> logs = new ArrayList<>();
        for (JsonNode log : receipt.path("logs")) {
            byte[] address = hexBytes(text(log, "address"));
            List<byte[]> topics = new ArrayList<>();
            for (JsonNode topic : log.path("topics")) topics.add(hexBytes(topic.asText()));
            byte[] data = hexBytes(textOr(log, "data", "0x"));
            logs.add(EthereumRlp.concatList(List.of(
                    EthereumRlp.encode(address),
                    EthereumRlp.encodeList(topics),
                    EthereumRlp.encode(data))));
        }
        byte[] payload = EthereumRlp.concatList(List.of(
                EthereumRlp.encode(rawQuantity(status)),
                EthereumRlp.encode(rawQuantity(cumulative)),
                EthereumRlp.encode(bloom),
                EthereumRlp.concatList(logs)));
        int typeByte = receiptType(receipt);
        if (typeByte == 0) return payload;
        byte[] typed = new byte[1 + payload.length];
        typed[0] = (byte) typeByte;
        System.arraycopy(payload, 0, typed, 1, payload.length);
        return typed;
    }

    private int receiptType(JsonNode receipt) {
        String type = textOr(receipt, "type", null);
        if (type == null || type.isBlank()) return 0;
        BigInteger value = parseQuantity(type);
        if (value.signum() < 0 || value.compareTo(BigInteger.valueOf(0x7f)) > 0)
            throw new IllegalArgumentException("ETH_RECEIPT_TYPE_INVALID");
        return value.intValueExact();
    }

    private byte[] rlpIndex(int index) {
        return EthereumRlp.encode(rawQuantity(BigInteger.valueOf(index)));
    }

    private byte[] rawQuantity(BigInteger value) {
        if (value.signum() == 0) return new byte[0];
        byte[] raw = value.toByteArray();
        if (raw[0] == 0) raw = java.util.Arrays.copyOfRange(raw, 1, raw.length);
        return raw;
    }

    private void requireSame(JsonNode left, JsonNode right, String field) {
        String a = textOr(left, field, null);
        String b = textOr(right, field, null);
        if (a == null || b == null || !normalize(a).equals(normalize(b)))
            throw new IllegalArgumentException("ETH_RECEIPT_FIELD_MISMATCH:" + field);
    }

    private void requireSameQuantity(JsonNode left, JsonNode right, String field) {
        String a = textOr(left, field, "0x0");
        String b = textOr(right, field, "0x0");
        if (!parseQuantity(a).equals(parseQuantity(b)))
            throw new IllegalArgumentException("ETH_RECEIPT_FIELD_MISMATCH:" + field);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual())
            throw new IllegalArgumentException("ETH_RECEIPT_FIELD_MISSING:" + field);
        return value.asText();
    }

    private String textOr(JsonNode node, String field, String fallback) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : fallback;
    }

    private byte[] hexBytes(String value) {
        String normalized = strip0x(value);
        if ((normalized.length() & 1) == 1) normalized = "0" + normalized;
        return HexFormat.of().parseHex(normalized);
    }

    private BigInteger parseQuantity(String value) {
        String normalized = strip0x(value);
        if (normalized.isBlank()) return BigInteger.ZERO;
        return new BigInteger(normalized, 16);
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private String strip0x(String value) {
        String normalized = normalize(value);
        return normalized.startsWith("0x") ? normalized.substring(2) : normalized;
    }
}
