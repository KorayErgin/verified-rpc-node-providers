package com.example.custody.utxosync.service;

import com.example.custody.utxosync.bitcoin.BitcoinHeaderValidator;
import com.example.custody.utxosync.entity.UtxoBlockHeader;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.entity.UtxoSyncState;
import com.example.custody.utxosync.repository.UtxoBlockHeaderRepository;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import com.example.custody.utxosync.repository.UtxoSyncStateRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class VerifiedBitcoinRpcService {
    private static final Set<String> METHODS = Set.of(
            "getblockcount", "getbestblockhash", "getblockhash", "getblockheader");

    private final UtxoSyncStore store;
    private final UtxoSyncPolicyRepository policies;
    private final UtxoSyncStateRepository states;
    private final UtxoBlockHeaderRepository headers;
    private final ObjectMapper objectMapper;

    @Transactional
    public RpcOutput execute(String networkCode, String payload) {
        String network = networkCode == null ? "" : networkCode.toUpperCase(Locale.ROOT);
        if (!UtxoSyncPolicy.SUPPORTED_NETWORKS.contains(network))
            return new RpcOutput(errorEnvelope(null, -32602, "Unsupported verified Bitcoin network"), null, null);
        store.ensureInitialized(network);
        UtxoSyncPolicy policy = policies.findByNetworkCode(network).orElseThrow();
        UtxoSyncState state = states.findByNetworkCode(network).orElseThrow();
        try {
            JsonNode request = objectMapper.readTree(payload);
            JsonNode response;
            if (request != null && request.isArray()) {
                if (request.isEmpty()) throw new RpcFailure(-32600, "Empty JSON-RPC batch");
                ArrayNode batch = objectMapper.createArrayNode();
                request.forEach(item -> batch.add(executeOne(item, network, policy, state)));
                response = batch;
            } else {
                response = executeOne(request, network, policy, state);
            }
            return new RpcOutput(objectMapper.writeValueAsString(response), state, policy);
        } catch (RpcFailure error) {
            return new RpcOutput(errorEnvelope(null, error.code, error.getMessage()), state, policy);
        } catch (Exception error) {
            return new RpcOutput(errorEnvelope(null, -32700, "Invalid JSON-RPC request"), state, policy);
        }
    }

    private ObjectNode executeOne(JsonNode request, String networkCode,
                                  UtxoSyncPolicy policy, UtxoSyncState state) {
        JsonNode id = request == null ? null : request.get("id");
        try {
            if (request == null || !request.isObject() || !request.path("method").isTextual())
                throw new RpcFailure(-32600, "Invalid JSON-RPC request");
            ensureAvailable(policy, state);
            String method = request.path("method").asText().toLowerCase();
            if (!METHODS.contains(method)) throw new RpcFailure(-32601, "Method not available from verified header store");
            JsonNode params = request.path("params");
            if (!params.isMissingNode() && !params.isArray()) throw new RpcFailure(-32602, "params must be an array");
            JsonNode result = switch (method) {
                case "getblockcount" -> objectMapper.getNodeFactory().numberNode(state.getTipHeight());
                case "getbestblockhash" -> objectMapper.getNodeFactory().textNode(state.getTipHash());
                case "getblockhash" -> blockHash(networkCode, params);
                case "getblockheader" -> blockHeader(networkCode, params, state);
                default -> throw new RpcFailure(-32601, "Unsupported method");
            };
            ObjectNode response = base(id);
            response.set("result", result);
            response.putNull("error");
            return response;
        } catch (RpcFailure error) {
            return errorNode(id, error.code, error.getMessage());
        }
    }

    private void ensureAvailable(UtxoSyncPolicy policy, UtxoSyncState state) {
        if (!policy.isEnabled()) throw new RpcFailure(-32001, "Verified Bitcoin synchronization is disabled");
        if (state.getLastQuorumAt() == null
                || state.getLastQuorumAt().plusMillis(policy.getStaleAfterMs()).isBefore(Instant.now()))
            throw new RpcFailure(-32002, "Verified Bitcoin tip is stale or has not reached quorum");
    }

    private JsonNode blockHash(String networkCode, JsonNode params) {
        if (!params.isArray() || params.size() != 1 || !params.get(0).canConvertToLong())
            throw new RpcFailure(-32602, "getblockhash requires one integer height");
        long height = params.get(0).longValue();
        return objectMapper.getNodeFactory().textNode(headers
                .findByNetworkCodeAndBlockHeightAndCanonicalTrue(networkCode, height)
                .orElseThrow(() -> new RpcFailure(-8, "Block height is not synchronized")).getBlockHash());
    }

    private JsonNode blockHeader(String networkCode, JsonNode params, UtxoSyncState state) {
        if (!params.isArray() || params.isEmpty() || !params.get(0).isTextual())
            throw new RpcFailure(-32602, "getblockheader requires a block hash");
        boolean verbose = params.size() < 2 || params.get(1).asBoolean(true);
        UtxoBlockHeader header = headers
                .findByNetworkCodeAndBlockHashAndCanonicalTrue(
                        networkCode, params.get(0).asText().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new RpcFailure(-5, "Block header not found in canonical store"));
        if (!verbose) return objectMapper.getNodeFactory().textNode(header.getRawHeader());

        ObjectNode result = objectMapper.createObjectNode();
        result.put("hash", header.getBlockHash());
        result.put("confirmations", state.getTipHeight() - header.getBlockHeight() + 1);
        result.put("height", header.getBlockHeight());
        result.put("version", header.getHeaderVersion());
        result.put("versionHex", "%08x".formatted(header.getHeaderVersion()));
        result.put("merkleroot", header.getMerkleRoot());
        result.put("time", header.getBlockTime());
        result.put("mediantime", medianTime(networkCode, header));
        result.put("nonce", header.getNonce());
        result.put("bits", header.getBits());
        BigInteger target = BitcoinHeaderValidator.compactToTarget(
                Long.parseUnsignedLong(header.getBits(), 16));
        result.put("difficulty", new BigDecimal(BitcoinHeaderValidator.compactToTarget(0x1d00ffffL))
                .divide(new BigDecimal(target), MathContext.DECIMAL64).doubleValue());
        result.put("chainwork", "%064x".formatted(new BigInteger(header.getChainWork())));
        result.put("nTx", 0);
        if (header.getBlockHeight() > 0) result.put("previousblockhash", header.getPreviousHash());
        headers.findByNetworkCodeAndBlockHeightAndCanonicalTrue(
                networkCode, header.getBlockHeight() + 1)
                .ifPresent(next -> result.put("nextblockhash", next.getBlockHash()));
        return result;
    }

    private long medianTime(String networkCode, UtxoBlockHeader header) {
        List<Long> values = headers
                .findTop11ByNetworkCodeAndCanonicalTrueAndBlockHeightLessThanOrderByBlockHeightDesc(
                        networkCode, header.getBlockHeight() + 1)
                .stream().map(UtxoBlockHeader::getBlockTime).sorted().toList();
        return values.get(values.size() / 2);
    }

    private ObjectNode base(JsonNode id) {
        ObjectNode response = objectMapper.createObjectNode();
        response.put("jsonrpc", "2.0");
        response.set("id", id == null ? objectMapper.nullNode() : id);
        return response;
    }

    private ObjectNode errorNode(JsonNode id, int code, String message) {
        ObjectNode response = base(id);
        response.putNull("result");
        ObjectNode error = response.putObject("error");
        error.put("code", code);
        error.put("message", message);
        return response;
    }

    private String errorEnvelope(JsonNode id, int code, String message) {
        try {
            return objectMapper.writeValueAsString(errorNode(id, code, message));
        } catch (Exception error) {
            return "{\"result\":null,\"error\":{\"code\":-32603,\"message\":\"Internal error\"},\"id\":null}";
        }
    }

    public record RpcOutput(String body, UtxoSyncState state, UtxoSyncPolicy policy) {
    }

    private static class RpcFailure extends RuntimeException {
        private final int code;

        RpcFailure(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
