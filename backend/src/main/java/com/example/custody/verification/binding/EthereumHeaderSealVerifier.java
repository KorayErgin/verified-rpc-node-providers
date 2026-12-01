package com.example.custody.verification.binding;

import com.fasterxml.jackson.databind.JsonNode;
import org.bouncycastle.jcajce.provider.digest.Keccak;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

@Component
public class EthereumHeaderSealVerifier {
    public static final String EMPTY_UNCLE_HASH =
            "0x1dcc4de8dec75d7aab85b567b6ccd41ad312451b948a7413f0a142fd40d49347";
    public static final String EMPTY_TRIE_ROOT =
            "0x56e81f171bcc55a6ff8345e692c0f86e5b48e01b996cadc001622fb5e363b421";
    public static final String EMPTY_BLOOM = "0x" + "0".repeat(512);

    public String computeHash(JsonNode block) {
        byte[] rlp = encodeHeader(block);
        return "0x" + HexFormat.of().formatHex(keccak(rlp));
    }

    public void verify(JsonNode block) {
        String claimed = text(block, "hash").toLowerCase(Locale.ROOT);
        String actual = computeHash(block);
        if (!claimed.equals(actual))
            throw new IllegalArgumentException("ETH_HEADER_SEAL_MISMATCH");
    }

    public byte[] encodeHeader(JsonNode block) {
        List<byte[]> fields = new ArrayList<>();
        fields.add(bytes32(block, "parentHash"));
        fields.add(bytes32OrDefault(block, "sha3Uncles", EMPTY_UNCLE_HASH));
        fields.add(address(block, "miner"));
        fields.add(bytes32(block, "stateRoot"));
        fields.add(bytes32(block, "transactionsRoot"));
        fields.add(bytes32(block, "receiptsRoot"));
        fields.add(bloom(block));
        fields.add(quantityBytes(block, "difficulty"));
        fields.add(quantityBytes(block, "number"));
        fields.add(quantityBytes(block, "gasLimit"));
        fields.add(quantityBytes(block, "gasUsed"));
        fields.add(quantityBytes(block, "timestamp"));
        fields.add(hexBytes(textOrDefault(block, "extraData", "0x")));
        fields.add(bytes32OrDefault(block, "mixHash", "0x" + "0".repeat(64)));
        fields.add(nonce(block));
        if (block.hasNonNull("baseFeePerGas"))
            fields.add(quantityBytes(block, "baseFeePerGas"));
        if (block.hasNonNull("withdrawalsRoot"))
            fields.add(bytes32(block, "withdrawalsRoot"));
        if (block.hasNonNull("blobGasUsed"))
            fields.add(quantityBytes(block, "blobGasUsed"));
        if (block.hasNonNull("excessBlobGas"))
            fields.add(quantityBytes(block, "excessBlobGas"));
        if (block.hasNonNull("parentBeaconBlockRoot"))
            fields.add(bytes32(block, "parentBeaconBlockRoot"));
        if (block.hasNonNull("requestsHash"))
            fields.add(bytes32(block, "requestsHash"));
        return EthereumRlp.encodeList(fields);
    }

    private byte[] bloom(JsonNode block) {
        String value = textOrDefault(block, "logsBloom", EMPTY_BLOOM);
        byte[] bloom = hexBytes(value);
        if (bloom.length != 256) throw new IllegalArgumentException("ETH_LOGS_BLOOM_INVALID");
        return bloom;
    }

    private byte[] nonce(JsonNode block) {
        String value = textOrDefault(block, "nonce", "0x0000000000000000");
        String normalized = strip0x(value);
        if (normalized.length() > 16) throw new IllegalArgumentException("ETH_NONCE_INVALID");
        if (normalized.length() < 16) normalized = "0".repeat(16 - normalized.length()) + normalized;
        return HexFormat.of().parseHex(normalized);
    }

    private byte[] address(JsonNode block, String field) {
        String value = textOrDefault(block, field, "0x" + "0".repeat(40));
        byte[] address = hexBytes(value);
        if (address.length != 20) throw new IllegalArgumentException("ETH_MINER_INVALID");
        return address;
    }

    private byte[] bytes32(JsonNode block, String field) {
        byte[] value = hexBytes(text(block, field));
        if (value.length != 32) throw new IllegalArgumentException("ETH_BYTES32_INVALID");
        return value;
    }

    private byte[] bytes32OrDefault(JsonNode block, String field, String fallback) {
        String value = block.hasNonNull(field) ? text(block, field) : fallback;
        byte[] bytes = hexBytes(value);
        if (bytes.length != 32) throw new IllegalArgumentException("ETH_BYTES32_INVALID");
        return bytes;
    }

    private byte[] quantityBytes(JsonNode block, String field) {
        BigInteger quantity = parseQuantity(text(block, field));
        if (quantity.signum() == 0) return new byte[0];
        byte[] raw = quantity.toByteArray();
        if (raw[0] == 0) raw = java.util.Arrays.copyOfRange(raw, 1, raw.length);
        return raw;
    }

    private byte[] hexBytes(String value) {
        String normalized = strip0x(value);
        if ((normalized.length() & 1) == 1) normalized = "0" + normalized;
        return HexFormat.of().parseHex(normalized);
    }

    private String strip0x(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith("0x") ? normalized.substring(2) : normalized;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual())
            throw new IllegalArgumentException("ETH_HEADER_FIELD_MISSING:" + field);
        return value.asText();
    }

    private String textOrDefault(JsonNode node, String field, String fallback) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : fallback;
    }

    private BigInteger parseQuantity(String value) {
        String normalized = strip0x(value);
        if (normalized.isBlank()) return BigInteger.ZERO;
        return new BigInteger(normalized, 16);
    }

    private byte[] keccak(byte[] input) {
        return new Keccak.Digest256().digest(input);
    }
}
