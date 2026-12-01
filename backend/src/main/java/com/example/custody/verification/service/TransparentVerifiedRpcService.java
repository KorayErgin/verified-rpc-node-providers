package com.example.custody.verification.service;

import com.example.custody.chainsync.entity.ChainSyncPolicy;
import com.example.custody.chainsync.service.VerifiedChainRpcService;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcMethodClass;
import com.example.custody.network.RpcRequestDescriptor;
import com.example.custody.operations.service.OperationalEventService;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.service.VerifiedBitcoinRpcService;
import com.example.custody.verification.binding.VerifiedResultBindingService;
import com.example.custody.verification.dto.VerificationResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TransparentVerifiedRpcService {
    private static final Set<Integer> CANONICAL_FALLTHROUGH_CODES = Set.of(-32601, -32004, -8, -5);
    private static final Set<String> BITCOIN_STORE_METHODS = Set.of(
            "getblockcount", "getbestblockhash", "getblockhash", "getblockheader");
    private static final Set<String> ETH_STORE_METHODS = Set.of(
            "eth_blockNumber", "eth_getBlockByNumber", "eth_getBlockByHash");
    private static final Set<String> SOLANA_STORE_METHODS = Set.of(
            "getSlot", "getBlockHeight", "getBlock");

    private final NetworkRpcAdapterRegistry networkAdapters;
    private final VerifiedBitcoinRpcService bitcoinRpc;
    private final Optional<VerifiedChainRpcService> chainRpc;
    private final VerificationService verificationService;
    private final VerificationAuditService verificationAuditService;
    private final SyncVerificationSupport syncSupport;
    private final VerifiedReadPinService pinService;
    private final VerifiedResultBindingService bindingService;
    private final OperationalEventService operationalEvents;
    private final ObjectMapper objectMapper;

    public RpcOutput execute(String networkCode, String payload, String clientId,
                             String correlationId, Long deadlineEpochMs) {
        String network = networkAdapters.canonicalCode(networkCode);
        String requestId = validCorrelationId(correlationId) ? correlationId : UUID.randomUUID().toString();
        JsonNode requestIdNode = extractId(payload);
        if (!syncSupport.syncNetwork(network)) {
            return rejected(requestId, requestIdNode, network, RpcMethodClass.UNSUPPORTED,
                    -32031, "VERIFIED_RPC_NETWORK_NOT_SUPPORTED");
        }
        try {
            JsonNode root = objectMapper.readTree(payload);
            if (root != null && root.isArray()) {
                if (root.isEmpty()) {
                    return rejected(requestId, null, network, RpcMethodClass.UNSUPPORTED,
                            -32600, "Empty JSON-RPC batch");
                }
                ArrayNode batch = objectMapper.createArrayNode();
                boolean sawRequestTime = false;
                boolean sawCanonical = false;
                boolean sawRejected = false;
                Long height = null;
                String hash = null;
                String quorum = null;
                Instant verifiedAt = null;
                String finality = null;
                VerificationResponse lastVerification = null;
                for (JsonNode item : root) {
                    RpcOutput one = executeOne(network, item, clientId, requestId, deadlineEpochMs);
                    batch.add(objectMapper.readTree(one.body()));
                    sawRequestTime |= "request-time-quorum".equals(one.mode());
                    sawCanonical |= "canonical-store".equals(one.mode());
                    sawRejected |= "rejected".equals(one.mode());
                    if (one.verifiedHeight() != null) height = one.verifiedHeight();
                    if (one.verifiedHash() != null) hash = one.verifiedHash();
                    if (one.quorum() != null) quorum = one.quorum();
                    if (one.verifiedAt() != null) verifiedAt = one.verifiedAt();
                    if (one.finality() != null) finality = one.finality();
                    if (one.verification() != null) lastVerification = one.verification();
                }
                String mode = sawRequestTime ? "request-time-quorum"
                        : (sawCanonical ? "canonical-store" : "rejected");
                if (sawRejected && !sawCanonical && !sawRequestTime) mode = "rejected";
                return new RpcOutput(objectMapper.writeValueAsString(batch), mode,
                        requestId, height, hash, quorum, verifiedAt, finality, lastVerification, null);
            }
            return executeOne(network, root, clientId, requestId, deadlineEpochMs).withRequestId(requestId);
        } catch (VerifiedReadPinService.PinFailure error) {
            return rejected(requestId, requestIdNode, network, RpcMethodClass.READ_STABLE,
                    error.code(), error.getMessage());
        } catch (IllegalArgumentException error) {
            return rejected(requestId, requestIdNode, network, RpcMethodClass.UNSUPPORTED,
                    -32600, sanitize(error.getMessage(), "Invalid JSON-RPC request"));
        } catch (Exception error) {
            operationalEvents.record("VERIFIED_RPC", "TRANSPARENT_RPC_INTERNAL_ERROR", "ERROR", "FAILED",
                    network, null, null, requestId, null, null, "INTERNAL_ERROR",
                    null, null, null, null);
            return rejected(requestId, requestIdNode, network, RpcMethodClass.UNSUPPORTED,
                    -32603, "Internal verified RPC error");
        }
    }

    private RpcOutput executeOne(String network, JsonNode request, String clientId,
                                 String requestId, Long deadlineEpochMs) throws Exception {
        JsonNode id = request == null ? null : request.get("id");
        String singlePayload = objectMapper.writeValueAsString(request);
        RpcRequestDescriptor descriptor = networkAdapters.classify(network, singlePayload);
        if (!descriptor.methodClass().isReadOnly()) {
            return rejected(requestId, id, network, descriptor.methodClass(),
                    errorCodeFor(descriptor.methodClass()), messageFor(descriptor.methodClass()));
        }

        String method = request.path("method").asText();
        VerificationContext context = syncSupport.context(network);
        if (context == null && syncSupport.syncNetwork(network)) {
            return rejected(requestId, id, network, descriptor.methodClass(),
                    -32001, "Verified synchronization is disabled for custom verified reads");
        }

        Optional<VerifiedTipSnapshot> tip = syncSupport.tip(network);
        if (syncSupport.syncNetwork(network) && tip.isEmpty()) {
            return rejected(requestId, id, network, descriptor.methodClass(),
                    -32001, "Verified synchronization is disabled for custom verified reads");
        }

        VerifiedReadPinService.PinResult pinned = tip
                .map(value -> pinService.pin(network, request, value))
                .orElseGet(() -> new VerifiedReadPinService.PinResult(
                        request.deepCopy(), false, true));
        if (pinned.requiresFreshTip() && (tip.isEmpty() || !tip.get().fresh())) {
            return rejected(requestId, id, network, descriptor.methodClass(),
                    -32002, "Verified tip is stale or unavailable for tip-pinned reads");
        }

        String pinnedPayload = objectMapper.writeValueAsString(pinned.request());
        if (isStoreMethod(network, method)) {
            Optional<RpcOutput> canonical = tryCanonical(network, pinnedPayload);
            if (canonical.isPresent()) {
                // Store methods never fall through to request-time quorum: miss/unavailable
                // must stay fail-closed (no unbound tip/hash/header/slot height).
                return canonical.get().withRequestId(requestId);
            }
        }

        // Historical custom reads may proceed even if tip is stale; tip-pinned ones already checked.
        RpcRequestDescriptor classified = networkAdapters.classify(network, pinnedPayload);
        boolean forceArchive = pinned.historical()
                && (network.startsWith("ETHEREUM") || network.startsWith("SOLANA"));
        RpcRequestDescriptor verifyDescriptor = forceArchive
                ? new RpcRequestDescriptor(classified.methods(), classified.methodClass(), classified.batch(),
                true, classified.requiresDebug(), classified.requiresWebSocket())
                : classified;
        VerificationContext effectiveContext = context == null ? VerificationContext.defaults() : context;
        VerificationResponse verified = verificationService.verify(
                network, pinnedPayload, verifyDescriptor, requestId, deadlineEpochMs, effectiveContext);
        verificationAuditService.record(clientId, verified);
        return fromVerification(pinned.request(), id, verified, tip.orElse(null),
                effectiveContext, requestId, deadlineEpochMs);
    }

    private Optional<RpcOutput> tryCanonical(String network, String payload) {
        if (UtxoSyncPolicy.SUPPORTED_NETWORKS.contains(network)) {
            VerifiedBitcoinRpcService.RpcOutput output = bitcoinRpc.execute(network, payload);
            return Optional.of(RpcOutput.canonical(output.body(),
                    output.state() == null ? null : output.state().getTipHeight(),
                    output.state() == null ? null : output.state().getTipHash(),
                    quorumLabel(output.state() == null ? null : output.state().getRequiredAgreement(),
                            output.state() == null ? null : output.state().getActiveProviderCount()),
                    output.state() == null ? null : output.state().getLastQuorumAt(),
                    null));
        }
        if (ChainSyncPolicy.SUPPORTED_NETWORKS.contains(network) && chainRpc.isPresent()) {
            VerifiedChainRpcService.RpcOutput output = chainRpc.get().execute(network, payload);
            return Optional.of(RpcOutput.canonical(output.body(),
                    output.state() == null ? null : output.state().getTipHeight(),
                    output.state() == null ? null : output.state().getTipHash(),
                    quorumLabel(output.state() == null ? null : output.state().getRequiredAgreement(),
                            output.state() == null ? null : output.state().getActiveProviderCount()),
                    output.state() == null ? null : output.state().getLastQuorumAt(),
                    "provider-quorum-finalized"));
        }
        return Optional.empty();
    }

    private boolean isStoreMethod(String network, String method) {
        if (UtxoSyncPolicy.SUPPORTED_NETWORKS.contains(network))
            return BITCOIN_STORE_METHODS.contains(method.toLowerCase(Locale.ROOT));
        if (network.startsWith("ETHEREUM")) return ETH_STORE_METHODS.contains(method);
        if (network.startsWith("SOLANA")) return SOLANA_STORE_METHODS.contains(method);
        return false;
    }

    private boolean shouldFallthrough(String body) {
        try {
            JsonNode response = objectMapper.readTree(body);
            if (response == null || !response.isObject()) return false;
            JsonNode error = response.get("error");
            if (error == null || error.isNull() || !error.has("code")) return false;
            return CANONICAL_FALLTHROUGH_CODES.contains(error.path("code").asInt());
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean isHardCanonicalFailure(String body) {
        try {
            JsonNode response = objectMapper.readTree(body);
            JsonNode error = response == null ? null : response.get("error");
            if (error == null || error.isNull() || !error.has("code")) return false;
            int code = error.path("code").asInt();
            return code == -32001 || code == -32002 || code == -32600 || code == -32602 || code == -32700;
        } catch (Exception ignored) {
            return false;
        }
    }

    private RpcOutput fromVerification(JsonNode request, JsonNode requestIdNode, VerificationResponse verified,
                                       VerifiedTipSnapshot tip, VerificationContext context,
                                       String requestId, Long deadlineEpochMs) {
        operationalEvents.record("VERIFIED_RPC", "TRANSPARENT_RPC_" + verified.status(),
                "VERIFIED".equals(verified.status()) ? "INFO" : "WARN",
                verified.status(), verified.networkCode(), null, null, verified.requestId(),
                null, tip == null ? null : tip.tipHeight(), verified.status(), null,
                verified.eligibleProviders(), verified.requiredQuorum(), verified.agreementCount());
        if ("VERIFIED".equals(verified.status())) {
            try {
                JsonNode bound = bindingService.bind(verified.networkCode(), request, verified.result(),
                        tip, context, requestId, deadlineEpochMs);
                ObjectNode response = objectMapper.createObjectNode();
                response.put("jsonrpc", "2.0");
                response.set("id", requestIdNode == null ? objectMapper.nullNode() : requestIdNode);
                response.set("result", bound == null ? objectMapper.nullNode() : bound);
                return RpcOutput.requestTime(objectMapper.writeValueAsString(response),
                        verified, quorumLabel(verified.requiredQuorum(), verified.eligibleProviders()), tip);
            } catch (VerifiedResultBindingService.BindingException error) {
                return rejected(verified.requestId(), requestIdNode, verified.networkCode(),
                        RpcMethodClass.READ_STABLE, -32030, error.getMessage());
            } catch (Exception error) {
                return rejected(verified.requestId(), requestIdNode, verified.networkCode(),
                        RpcMethodClass.READ_STABLE, -32603, "Failed to encode verified response");
            }
        }
        int code = "DISAGREEMENT".equals(verified.status()) ? -32005 : -32002;
        String message = "DISAGREEMENT".equals(verified.status())
                ? "Providers disagreed on verified RPC result"
                : "Insufficient provider quorum for verified RPC result";
        return rejected(verified.requestId(), requestIdNode, verified.networkCode(),
                safeMethodClass(verified.rpcClassification()), code, message)
                .withVerification(verified)
                .withQuorum(quorumLabel(verified.requiredQuorum(), verified.eligibleProviders()))
                .withTip(tip);
    }

    private RpcOutput rejected(String requestId, JsonNode id, String network,
                               RpcMethodClass methodClass, int code, String message) {
        operationalEvents.record("VERIFIED_RPC", "TRANSPARENT_RPC_REJECTED", "WARN", "REJECTED",
                network, null, null, requestId, null, null, String.valueOf(code),
                null, null, null, null);
        ObjectNode response = objectMapper.createObjectNode();
        response.put("jsonrpc", "2.0");
        response.set("id", id == null ? objectMapper.nullNode() : id);
        ObjectNode error = response.putObject("error");
        error.put("code", code);
        error.put("message", message);
        try {
            return new RpcOutput(objectMapper.writeValueAsString(response), "rejected",
                    requestId, null, null, null, null, null, null, methodClass == null ? null : methodClass.name());
        } catch (Exception ignored) {
            return new RpcOutput(
                    "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32603,\"message\":\"Internal error\"}}",
                    "rejected", requestId, null, null, null, null, null, null, null);
        }
    }

    private RpcMethodClass safeMethodClass(String value) {
        try {
            return RpcMethodClass.valueOf(value);
        } catch (Exception ignored) {
            return RpcMethodClass.READ_STABLE;
        }
    }

    private int errorCodeFor(RpcMethodClass methodClass) {
        return switch (methodClass) {
            case BROADCAST -> -32010;
            case SUBSCRIPTION -> -32011;
            case NODE_ADMIN -> -32012;
            default -> -32601;
        };
    }

    private String messageFor(RpcMethodClass methodClass) {
        return switch (methodClass) {
            case BROADCAST -> "Broadcast methods are not available on verified RPC; use /rpc";
            case SUBSCRIPTION -> "Subscription methods are not available on verified RPC";
            case NODE_ADMIN -> "Node administration methods are not available on verified RPC";
            default -> "Method is not supported by verified RPC";
        };
    }

    private JsonNode extractId(String payload) {
        try {
            JsonNode root = objectMapper.readTree(payload);
            if (root != null && root.isObject()) return root.get("id");
        } catch (Exception ignored) {
        }
        return null;
    }

    private String quorumLabel(Integer required, Integer active) {
        if (required == null || active == null) return null;
        return required + "/" + active;
    }

    private boolean validCorrelationId(String value) {
        return value != null && value.matches("[A-Za-z0-9._:-]{1,100}");
    }

    private String sanitize(String message, String fallback) {
        if (message == null || message.isBlank()) return fallback;
        return message.length() > 180 ? message.substring(0, 180) : message;
    }

    public record RpcOutput(
            String body,
            String mode,
            String requestId,
            Long verifiedHeight,
            String verifiedHash,
            String quorum,
            Instant verifiedAt,
            String finality,
            VerificationResponse verification,
            String methodClass) {

        static RpcOutput canonical(String body, Long height, String hash, String quorum,
                                   Instant verifiedAt, String finality) {
            return new RpcOutput(body, "canonical-store", null, height, hash, quorum, verifiedAt, finality, null, null);
        }

        static RpcOutput requestTime(String body, VerificationResponse verification, String quorum,
                                     VerifiedTipSnapshot tip) {
            return new RpcOutput(body, "request-time-quorum", verification.requestId(),
                    tip == null ? null : tip.tipHeight(),
                    tip == null ? null : tip.tipHash(),
                    quorum,
                    tip == null || tip.lastQuorumAt() == null ? Instant.now() : tip.lastQuorumAt(),
                    tip == null ? null : tip.finality(),
                    verification,
                    verification.rpcClassification());
        }

        RpcOutput withRequestId(String requestId) {
            return new RpcOutput(body, mode, requestId, verifiedHeight, verifiedHash, quorum,
                    verifiedAt, finality, verification, methodClass);
        }

        RpcOutput withVerification(VerificationResponse verification) {
            return new RpcOutput(body, mode, requestId, verifiedHeight, verifiedHash, quorum,
                    verifiedAt, finality, verification, methodClass);
        }

        RpcOutput withQuorum(String quorum) {
            return new RpcOutput(body, mode, requestId, verifiedHeight, verifiedHash, quorum,
                    verifiedAt, finality, verification, methodClass);
        }

        RpcOutput withTip(VerifiedTipSnapshot tip) {
            if (tip == null) return this;
            return new RpcOutput(body, mode, requestId, tip.tipHeight(), tip.tipHash(), quorum,
                    tip.lastQuorumAt(), tip.finality(), verification, methodClass);
        }
    }
}
