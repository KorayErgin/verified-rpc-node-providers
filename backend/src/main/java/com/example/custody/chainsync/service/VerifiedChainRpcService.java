package com.example.custody.chainsync.service;

import com.example.custody.chainsync.entity.ChainCheckpoint;
import com.example.custody.chainsync.entity.ChainSyncPolicy;
import com.example.custody.chainsync.entity.ChainSyncState;
import com.example.custody.chainsync.repository.ChainCheckpointRepository;
import com.example.custody.chainsync.repository.ChainSyncPolicyRepository;
import com.example.custody.chainsync.repository.ChainSyncStateRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class VerifiedChainRpcService {
    private final ChainSyncStore store;
    private final ChainSyncPolicyRepository policies;
    private final ChainSyncStateRepository states;
    private final ChainCheckpointRepository checkpoints;
    private final ObjectMapper mapper;

    @Transactional
    public RpcOutput execute(String networkCode, String payload) {
        String network = networkCode == null ? "" : networkCode.toUpperCase(Locale.ROOT);
        if (!ChainSyncPolicy.SUPPORTED_NETWORKS.contains(network))
            return new RpcOutput(envelope(null, -32602, "Unsupported finalized network"), null, null);
        store.ensureInitialized(network);
        ChainSyncPolicy policy = policies.findByNetworkCode(network).orElseThrow();
        ChainSyncState state = states.findByNetworkCode(network).orElseThrow();
        try {
            JsonNode request = mapper.readTree(payload);
            JsonNode response;
            if (request != null && request.isArray()) {
                if (request.isEmpty()) throw new RpcFailure(-32600, "Empty JSON-RPC batch");
                ArrayNode batch = mapper.createArrayNode();
                request.forEach(item -> batch.add(executeOne(item, network, policy, state)));
                response = batch;
            } else response = executeOne(request, network, policy, state);
            return new RpcOutput(mapper.writeValueAsString(response), state, policy);
        } catch (RpcFailure error) {
            return new RpcOutput(envelope(null, error.code, error.getMessage()), state, policy);
        } catch (Exception error) {
            return new RpcOutput(envelope(null, -32700, "Invalid JSON-RPC request"), state, policy);
        }
    }

    private ObjectNode executeOne(JsonNode request, String network,
                                  ChainSyncPolicy policy, ChainSyncState state) {
        JsonNode id = request == null ? null : request.get("id");
        try {
            if (request == null || !request.isObject() || !request.path("method").isTextual())
                throw new RpcFailure(-32600, "Invalid JSON-RPC request");
            available(policy, state);
            JsonNode params = request.path("params");
            if (!params.isMissingNode() && !params.isArray())
                throw new RpcFailure(-32602, "params must be an array");
            JsonNode result = "ETHEREUM".equals(policy.getProtocol())
                    ? ethereum(request.path("method").asText(), params, network, state)
                    : solana(request.path("method").asText(), params, network, state);
            ObjectNode response = base(id);
            response.set("result", result);
            return response;
        } catch (RpcFailure error) {
            return errorNode(id, error.code, error.getMessage());
        }
    }

    private JsonNode ethereum(String method, JsonNode params, String network, ChainSyncState state) {
        return switch (method) {
            case "eth_blockNumber" -> mapper.getNodeFactory().textNode("0x" + Long.toHexString(state.getTipHeight()));
            case "eth_getBlockByNumber" -> {
                if (!params.isArray() || params.isEmpty() || !params.get(0).isTextual())
                    throw new RpcFailure(-32602, "eth_getBlockByNumber requires a block tag");
                String tag = params.get(0).asText();
                long height = "finalized".equalsIgnoreCase(tag)
                        ? state.getTipHeight() : parseHex(tag);
                yield metadata(checkpoints.findByNetworkCodeAndCheckpointHeight(network, height)
                        .orElseThrow(() -> new RpcFailure(-32004, "Block is not in the verified finalized store")));
            }
            case "eth_getBlockByHash" -> {
                if (!params.isArray() || params.isEmpty() || !params.get(0).isTextual())
                    throw new RpcFailure(-32602, "eth_getBlockByHash requires a block hash");
                yield metadata(checkpoints.findByNetworkCodeAndCheckpointHash(
                                network, params.get(0).asText().toLowerCase(Locale.ROOT))
                        .orElseThrow(() -> new RpcFailure(-32004, "Block is not in the verified finalized store")));
            }
            default -> throw new RpcFailure(-32601, "Method not available from verified finalized store");
        };
    }

    private JsonNode solana(String method, JsonNode params, String network, ChainSyncState state) {
        ChainCheckpoint tip = checkpoints.findByNetworkCodeAndCheckpointHeight(network, state.getTipHeight())
                .orElseThrow(() -> new RpcFailure(-32004, "No verified finalized block"));
        return switch (method) {
            case "getSlot" -> mapper.getNodeFactory().numberNode(state.getTipHeight());
            case "getBlockHeight" -> {
                if (tip.getBlockHeight() == null)
                    throw new RpcFailure(-32004, "Verified block height is unavailable");
                yield mapper.getNodeFactory().numberNode(tip.getBlockHeight());
            }
            case "getBlock" -> {
                if (!params.isArray() || params.isEmpty() || !params.get(0).canConvertToLong())
                    throw new RpcFailure(-32602, "getBlock requires a slot");
                yield metadata(checkpoints.findByNetworkCodeAndCheckpointHeight(network, params.get(0).longValue())
                        .orElseThrow(() -> new RpcFailure(-32004, "Slot is not in the verified finalized store")));
            }
            default -> throw new RpcFailure(-32601, "Method not available from verified finalized store");
        };
    }

    private JsonNode metadata(ChainCheckpoint checkpoint) {
        try {
            return mapper.readTree(checkpoint.getMetadataJson());
        } catch (Exception error) {
            throw new RpcFailure(-32603, "Stored checkpoint is invalid");
        }
    }

    private void available(ChainSyncPolicy policy, ChainSyncState state) {
        if (!policy.isEnabled()) throw new RpcFailure(-32001, "Verified finalized synchronization is disabled");
        if (state.getTipHeight() < 0 || state.getLastQuorumAt() == null
                || state.getLastQuorumAt().plusMillis(policy.getStaleAfterMs()).isBefore(Instant.now()))
            throw new RpcFailure(-32002, "Verified finalized checkpoint is stale or unavailable");
    }

    private long parseHex(String value) {
        if (!value.matches("0x[0-9a-fA-F]+")) throw new RpcFailure(-32602, "Invalid block number");
        try {
            return Long.parseUnsignedLong(value.substring(2), 16);
        } catch (NumberFormatException error) {
            throw new RpcFailure(-32602, "Invalid block number");
        }
    }

    private ObjectNode base(JsonNode id) {
        ObjectNode response = mapper.createObjectNode();
        response.put("jsonrpc", "2.0");
        response.set("id", id == null ? mapper.nullNode() : id);
        return response;
    }

    private ObjectNode errorNode(JsonNode id, int code, String message) {
        ObjectNode response = base(id);
        ObjectNode error = response.putObject("error");
        error.put("code", code);
        error.put("message", message);
        return response;
    }

    private String envelope(JsonNode id, int code, String message) {
        try {
            return mapper.writeValueAsString(errorNode(id, code, message));
        } catch (Exception error) {
            return "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32603,\"message\":\"Internal error\"}}";
        }
    }

    public record RpcOutput(String body, ChainSyncState state, ChainSyncPolicy policy) {
    }

    private static class RpcFailure extends RuntimeException {
        private final int code;

        RpcFailure(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
