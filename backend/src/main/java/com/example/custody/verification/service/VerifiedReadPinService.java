package com.example.custody.verification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class VerifiedReadPinService {
    private static final Set<String> ETH_BLOCK_TAG_METHODS = Set.of(
            "eth_call", "eth_estimateGas", "eth_getBalance", "eth_getCode",
            "eth_getStorageAt", "eth_getTransactionCount", "eth_getProof");
    private static final Set<String> VOLATILE_UNPINNABLE = Set.of(
            "eth_gasPrice", "eth_maxPriorityFeePerGas", "eth_syncing", "net_peerCount", "net_listening",
            "getmempoolinfo", "getpeerinfo", "getnetworkinfo", "getmininginfo", "getchaintips",
            "getLatestBlockhash", "getRecentPerformanceSamples", "getTransactionCount", "getHealth");
    /**
     * Custody-grade verified RPC cannot bind these results to a finalized checkpoint root/slot.
     * Fail closed instead of returning quorum-only data under a VERIFIED label.
     */
    private static final Set<String> UNBOUND_DENIED = Set.of(
            "eth_call", "eth_estimateGas", "eth_getLogs",
            "web3_clientVersion",
            "gettxout",
            "getBalance", "getAccountInfo", "getTokenAccountBalance", "getMultipleAccounts",
            "getProgramAccounts", "getTokenAccountsByOwner", "getTokenAccountsByDelegate",
            "getSignatureStatuses", "getSignaturesForAddress", "simulateTransaction",
            "getVersion", "getEpochInfo");
    private static final Set<String> CONFIRMATION_SENSITIVE = Set.of(
            "getrawtransaction", "gettxoutproof",
            "eth_getTransactionReceipt", "eth_getTransactionByHash",
            "eth_getTransactionByBlockHashAndIndex", "eth_getTransactionByBlockNumberAndIndex",
            "getTransaction");

    private final ObjectMapper objectMapper;

    public PinResult pin(String network, JsonNode request, VerifiedTipSnapshot tip) {
        if (request == null || !request.isObject() || !request.path("method").isTextual())
            throw new PinFailure(-32600, "Invalid JSON-RPC request");
        String method = request.path("method").asText();
        if (VOLATILE_UNPINNABLE.contains(method) || VOLATILE_UNPINNABLE.contains(method.toLowerCase(Locale.ROOT)))
            throw new PinFailure(-32020, "Volatile method is not available on verified RPC");
        if (UNBOUND_DENIED.contains(method))
            throw new PinFailure(-32031, "UNBOUND_METHOD_NOT_ALLOWED");

        ObjectNode rewritten = request.deepCopy();
        boolean requiresFreshTip = false;
        boolean historical = false;

        if (network.startsWith("ETHEREUM")) {
            PinMutation mutation = pinEthereum(method, rewritten, tip);
            requiresFreshTip = mutation.requiresFreshTip();
            historical = mutation.historical();
        } else if (network.startsWith("SOLANA")) {
            PinMutation mutation = pinSolana(method, rewritten);
            requiresFreshTip = mutation.requiresFreshTip();
            historical = mutation.historical();
        } else if (network.startsWith("BITCOIN")) {
            PinMutation mutation = pinBitcoin(method.toLowerCase(Locale.ROOT), rewritten);
            requiresFreshTip = mutation.requiresFreshTip();
            historical = mutation.historical();
        }
        return new PinResult(rewritten, requiresFreshTip, historical);
    }

    private PinMutation pinEthereum(String method, ObjectNode request, VerifiedTipSnapshot tip) {
        ArrayNode params = ensureArrayParams(request);
        boolean requiresFresh = false;
        boolean historical = false;
        if ("eth_getBlockByNumber".equals(method) || "eth_feeHistory".equals(method)) {
            if (!params.isEmpty() && params.get(0).isTextual()) {
                String tag = params.get(0).asText();
                if (isFloatingTag(tag)) {
                    params.set(0, objectMapper.getNodeFactory().textNode(tip.tipHeightHex()));
                    requiresFresh = true;
                } else if ("finalized".equalsIgnoreCase(tag)) {
                    params.set(0, objectMapper.getNodeFactory().textNode(tip.tipHeightHex()));
                    requiresFresh = true;
                } else {
                    historical = true;
                }
            }
        } else if (ETH_BLOCK_TAG_METHODS.contains(method)) {
            int index = "eth_getStorageAt".equals(method) || "eth_getProof".equals(method) ? 2 : 1;
            if (params.size() <= index) {
                while (params.size() < index) params.addNull();
                params.add(tip.tipHeightHex());
                requiresFresh = true;
            } else if (params.get(index).isTextual()) {
                String tag = params.get(index).asText();
                if (isFloatingTag(tag) || "finalized".equalsIgnoreCase(tag)) {
                    params.set(index, objectMapper.getNodeFactory().textNode(tip.tipHeightHex()));
                    requiresFresh = true;
                } else {
                    historical = true;
                }
            }
        } else if ("eth_getLogs".equals(method)) {
            if (!params.isEmpty() && params.get(0).isObject()) {
                ObjectNode filter = (ObjectNode) params.get(0);
                requiresFresh |= rewriteBlockField(filter, "fromBlock", tip);
                requiresFresh |= rewriteBlockField(filter, "toBlock", tip);
                historical = !requiresFresh;
            }
        } else if (Set.of("eth_getTransactionReceipt", "eth_getTransactionByHash",
                "eth_getBlockByHash", "eth_getTransactionByBlockHashAndIndex").contains(method)) {
            historical = true;
            requiresFresh = CONFIRMATION_SENSITIVE.contains(method);
        } else if (Set.of("eth_blockNumber", "eth_chainId", "web3_clientVersion", "net_version").contains(method)) {
            requiresFresh = "eth_blockNumber".equals(method);
        }
        if (CONFIRMATION_SENSITIVE.contains(method)) requiresFresh = true;
        return new PinMutation(requiresFresh, historical);
    }

    private PinMutation pinSolana(String method, ObjectNode request) {
        ArrayNode params = ensureArrayParams(request);
        boolean historical = Set.of("getBlock", "getTransaction", "getSignatureStatuses",
                "getSignaturesForAddress", "getBlocks").contains(method);
        boolean requiresFresh = Set.of("getSlot", "getBlockHeight", "getEpochInfo").contains(method)
                || CONFIRMATION_SENSITIVE.contains(method);
        boolean mutated = false;
        for (int i = 0; i < params.size(); i++) {
            JsonNode value = params.get(i);
            if (value != null && value.isObject()) {
                ObjectNode config = (ObjectNode) value;
                if (config.has("commitment") || looksLikeSolanaConfig(config)) {
                    config.put("commitment", "finalized");
                    mutated = true;
                }
            }
        }
        if (!mutated && acceptsSolanaCommitment(method)) {
            ObjectNode config = objectMapper.createObjectNode();
            config.put("commitment", "finalized");
            params.add(config);
            mutated = true;
        }
        if (mutated && !historical) requiresFresh = true;
        return new PinMutation(requiresFresh, historical);
    }

    private PinMutation pinBitcoin(String method, ObjectNode request) {
        boolean historical = Set.of("getblock", "getblockhash", "getblockheader",
                "getrawtransaction", "gettxoutproof").contains(method);
        boolean requiresFresh = Set.of("getblockcount", "getbestblockhash").contains(method)
                || CONFIRMATION_SENSITIVE.contains(method);
        return new PinMutation(requiresFresh, historical);
    }

    private boolean rewriteBlockField(ObjectNode filter, String field, VerifiedTipSnapshot tip) {
        if (!filter.has(field) || !filter.get(field).isTextual()) return false;
        String tag = filter.get(field).asText();
        if (isFloatingTag(tag) || "finalized".equalsIgnoreCase(tag)) {
            filter.put(field, tip.tipHeightHex());
            return true;
        }
        return false;
    }

    private ArrayNode ensureArrayParams(ObjectNode request) {
        JsonNode params = request.get("params");
        if (params == null || params.isNull() || params.isMissingNode()) {
            ArrayNode array = objectMapper.createArrayNode();
            request.set("params", array);
            return array;
        }
        if (!params.isArray()) throw new PinFailure(-32602, "params must be an array");
        return (ArrayNode) params;
    }

    private boolean isFloatingTag(String tag) {
        return "latest".equalsIgnoreCase(tag)
                || "safe".equalsIgnoreCase(tag)
                || "pending".equalsIgnoreCase(tag);
    }

    private boolean acceptsSolanaCommitment(String method) {
        return method.startsWith("get") && !Set.of("getHealth", "getVersion", "getGenesisHash").contains(method);
    }

    private boolean looksLikeSolanaConfig(ObjectNode config) {
        return config.has("encoding")
                || config.has("dataSlice")
                || config.has("minContextSlot")
                || config.has("transactionDetails")
                || config.has("maxSupportedTransactionVersion");
    }

    public record PinResult(ObjectNode request, boolean requiresFreshTip, boolean historical) {
    }

    private record PinMutation(boolean requiresFreshTip, boolean historical) {
    }

    public static class PinFailure extends RuntimeException {
        private final int code;

        public PinFailure(int code, String message) {
            super(message);
            this.code = code;
        }

        public int code() {
            return code;
        }
    }
}
