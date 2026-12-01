package com.example.custody.chainsync.service;

import com.example.custody.network.RpcTransportException;
import com.example.custody.network.RpcTransportService;
import com.example.custody.provider.entity.Provider;
import com.example.custody.verification.binding.EthereumHeaderSealVerifier;
import com.example.custody.verification.binding.SolanaSignaturesCommitment;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class FinalizedCheckpointClient {
    private final RpcTransportService transport;
    private final ObjectMapper mapper;
    private final EthereumHeaderSealVerifier ethereumHeaderSeal;
    private final SolanaSignaturesCommitment solanaSignatures;

    public Fetch fetchLatest(String network, Provider provider) {
        if (network.startsWith("ETHEREUM_"))
            return ethereum(provider, "finalized");
        long slot = rpc(provider, "getSlot", List.of(Map.of("commitment", "finalized")))
                .longValue();
        Fetch result = solana(provider, slot);
        if (result.skipped()) throw new UpstreamFailure("FINALIZED_BLOCK_UNAVAILABLE");
        return result;
    }

    public Fetch fetchAt(String network, Provider provider, long height) {
        if (network.startsWith("ETHEREUM_"))
            return ethereum(provider, "0x" + Long.toHexString(height));
        return solana(provider, height);
    }

    private Fetch ethereum(Provider provider, String tag) {
        JsonNode block = rpc(provider, "eth_getBlockByNumber", List.of(tag, false));
        if (block.isNull()) return Fetch.skipped(-1);
        try {
            ethereumHeaderSeal.verify(block);
        } catch (IllegalArgumentException error) {
            throw new UpstreamFailure(error.getMessage() == null
                    ? "ETH_HEADER_SEAL_MISMATCH" : error.getMessage());
        }
        String number = requiredText(block, "number").toLowerCase(Locale.ROOT);
        long height = hexLong(number);
        String hash = bytes32(block, "hash");
        String parentHash = bytes32(block, "parentHash");
        long timestamp = hexLong(requiredText(block, "timestamp"));

        ObjectNode normalized = mapper.createObjectNode();
        copyText(normalized, block, "parentHash");
        copyText(normalized, block, "sha3Uncles");
        copyText(normalized, block, "miner");
        copyText(normalized, block, "stateRoot");
        copyText(normalized, block, "transactionsRoot");
        copyText(normalized, block, "receiptsRoot");
        copyText(normalized, block, "logsBloom");
        copyText(normalized, block, "difficulty");
        normalized.put("number", number);
        copyText(normalized, block, "gasLimit");
        copyText(normalized, block, "gasUsed");
        normalized.put("timestamp", "0x" + Long.toHexString(timestamp));
        copyText(normalized, block, "extraData");
        copyText(normalized, block, "mixHash");
        copyText(normalized, block, "nonce");
        copyOptionalText(normalized, block, "baseFeePerGas");
        copyOptionalText(normalized, block, "withdrawalsRoot");
        copyOptionalText(normalized, block, "blobGasUsed");
        copyOptionalText(normalized, block, "excessBlobGas");
        copyOptionalText(normalized, block, "parentBeaconBlockRoot");
        copyOptionalText(normalized, block, "requestsHash");
        normalized.put("hash", hash);
        return Fetch.checkpoint(candidate(height, hash, height - 1, parentHash,
                timestamp, height, normalized));
    }

    private void copyText(ObjectNode target, JsonNode source, String field) {
        target.put(field, requiredText(source, field).toLowerCase(Locale.ROOT));
    }

    private void copyOptionalText(ObjectNode target, JsonNode source, String field) {
        if (!source.hasNonNull(field)) {
            target.putNull(field);
            return;
        }
        target.put(field, requiredText(source, field).toLowerCase(Locale.ROOT));
    }

    private Fetch solana(Provider provider, long slot) {
        JsonNode block = rpc(provider, "getBlock", List.of(slot, Map.of(
                "commitment", "finalized",
                "encoding", "json",
                "transactionDetails", "full",
                "rewards", false,
                "maxSupportedTransactionVersion", 0
        )));
        if (block.isNull()) return Fetch.skipped(slot);
        String blockhash = base58(block, "blockhash");
        String previous = base58(block, "previousBlockhash");
        long parentSlot = requiredLong(block, "parentSlot");
        Long blockHeight = block.hasNonNull("blockHeight") ? requiredLong(block, "blockHeight") : null;
        Long blockTime = block.hasNonNull("blockTime") ? requiredLong(block, "blockTime") : null;
        if (parentSlot >= slot) throw new UpstreamFailure("INVALID_PARENT_SLOT");
        String signaturesCommitment;
        String transactionsCommitment;
        try {
            signaturesCommitment = solanaSignatures.fromBlock(block);
            transactionsCommitment = solanaSignatures.transactionsCommitmentFromBlock(block);
        } catch (IllegalArgumentException error) {
            throw new UpstreamFailure(error.getMessage() == null
                    ? "SOLANA_SIGNATURES_COMMITMENT_INVALID" : error.getMessage());
        }

        ObjectNode normalized = mapper.createObjectNode();
        normalized.put("slot", slot);
        normalized.put("blockhash", blockhash);
        normalized.put("previousBlockhash", previous);
        normalized.put("parentSlot", parentSlot);
        normalized.put("signaturesCommitment", signaturesCommitment);
        normalized.put("transactionsCommitment", transactionsCommitment);
        if (blockHeight == null) normalized.putNull("blockHeight"); else normalized.put("blockHeight", blockHeight);
        if (blockTime == null) normalized.putNull("blockTime"); else normalized.put("blockTime", blockTime);
        return Fetch.checkpoint(candidate(slot, blockhash, parentSlot, previous,
                blockTime, blockHeight, normalized));
    }

    private CheckpointCandidate candidate(long height, String hash, Long parentHeight, String parentHash,
                                          Long blockTime, Long blockHeight, ObjectNode normalized) {
        try {
            String json = mapper.writeValueAsString(normalized);
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.getBytes(StandardCharsets.UTF_8)));
            return new CheckpointCandidate(height, hash, parentHeight, parentHash,
                    blockTime, blockHeight, json, digest);
        } catch (Exception error) {
            throw new UpstreamFailure("INVALID_UPSTREAM_RESPONSE");
        }
    }

    private JsonNode rpc(Provider provider, String method, List<?> params) {
        try {
            String payload = mapper.writeValueAsString(Map.of(
                    "jsonrpc", "2.0", "id", 1, "method", method, "params", params));
            JsonNode response = mapper.readTree(transport.post(provider, payload));
            if (response.has("error") || !response.has("result"))
                throw new UpstreamFailure("UPSTREAM_RPC_ERROR");
            return response.get("result");
        } catch (UpstreamFailure error) {
            throw error;
        } catch (RpcTransportException error) {
            throw new UpstreamFailure(error.code());
        } catch (Exception error) {
            throw new UpstreamFailure("INVALID_UPSTREAM_RESPONSE");
        }
    }

    private String requiredText(JsonNode node, String field) {
        if (!node.path(field).isTextual()) throw new UpstreamFailure("INVALID_" + field.toUpperCase());
        return node.path(field).asText();
    }

    private String bytes32(JsonNode node, String field) {
        String value = requiredText(node, field).toLowerCase();
        if (!value.matches("0x[0-9a-f]{64}")) throw new UpstreamFailure("INVALID_" + field.toUpperCase());
        return value;
    }

    private String base58(JsonNode node, String field) {
        String value = requiredText(node, field);
        if (value.length() < 32 || value.length() > 64 || !value.matches("[1-9A-HJ-NP-Za-km-z]+"))
            throw new UpstreamFailure("INVALID_" + field.toUpperCase());
        return value;
    }

    private long requiredLong(JsonNode node, String field) {
        if (!node.path(field).canConvertToLong()) throw new UpstreamFailure("INVALID_" + field.toUpperCase());
        return node.path(field).longValue();
    }

    private long hexLong(String value) {
        if (!value.matches("0x[0-9a-fA-F]+")) throw new UpstreamFailure("INVALID_HEX_QUANTITY");
        try {
            return Long.parseUnsignedLong(value.substring(2), 16);
        } catch (NumberFormatException error) {
            throw new UpstreamFailure("HEX_QUANTITY_OUT_OF_RANGE");
        }
    }

    public record Fetch(Optional<CheckpointCandidate> checkpoint, long height, boolean skipped) {
        public static Fetch checkpoint(CheckpointCandidate value) {
            return new Fetch(Optional.of(value), value.height(), false);
        }

        public static Fetch skipped(long height) {
            return new Fetch(Optional.empty(), height, true);
        }

        String quorumKey() {
            return skipped ? "SKIPPED:" + height : checkpoint.orElseThrow().digest();
        }
    }

    public static class UpstreamFailure extends RuntimeException {
        public UpstreamFailure(String code) {
            super(code);
        }
    }
}
