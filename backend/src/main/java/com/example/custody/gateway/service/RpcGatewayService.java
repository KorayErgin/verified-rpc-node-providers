package com.example.custody.gateway.service;

import com.example.custody.broadcast.entity.BroadcastIntent;
import com.example.custody.broadcast.service.BroadcastIntentService;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcMethodClass;
import com.example.custody.network.RpcRequestDescriptor;
import com.example.custody.network.RpcTransportService;
import com.example.custody.network.RpcTransportException;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.routing.dto.RoutingPlan;
import com.example.custody.routing.service.RoutingEventService;
import com.example.custody.routing.service.ProviderCircuitBreaker;
import com.example.custody.routing.service.RoutingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RpcGatewayService {
    private final ProviderService providerService;
    private final RoutingService routingService;
    private final RoutingEventService routingEventService;
    private final ObjectMapper objectMapper;
    private final RpcTransportService rpcTransportService;
    private final NetworkRpcAdapterRegistry networkAdapters;
    private final BroadcastIntentService broadcastIntentService;
    private final ProviderCircuitBreaker circuitBreaker;

    public ResponseEntity<String> forward(String networkCode, String payload, boolean administrator,
                                          String clientId, Set<String> scopes, String correlationId,
                                          Long deadlineEpochMs, String idempotencyKey, String transactionHash) {
        RpcRequestDescriptor descriptor;
        try {
            descriptor = networkAdapters.classify(networkCode, payload);
        } catch (IllegalArgumentException error) {
            return jsonError(HttpStatus.BAD_REQUEST, "INVALID_RPC_REQUEST", error.getMessage());
        }
        RpcMethodClass methodClass = descriptor.methodClass();
        String requestId = validCorrelationId(correlationId) ? correlationId : UUID.randomUUID().toString();
        if (clientId != null && !hasScope(scopes, networkCode, methodClass)) {
            return withMetadata(jsonError(HttpStatus.FORBIDDEN, "INSUFFICIENT_SCOPE",
                    "Service client is not authorized for this network and method class"),
                    requestId, null, 0, methodClass);
        }
        if (methodClass == RpcMethodClass.UNSUPPORTED) {
            return jsonError(HttpStatus.UNPROCESSABLE_ENTITY, "UNSUPPORTED_RPC_METHOD",
                    "RPC method is not supported by this proxy");
        }
        if (methodClass == RpcMethodClass.SUBSCRIPTION) {
            return jsonError(HttpStatus.UNPROCESSABLE_ENTITY, "SESSION_RPC_UNSUPPORTED",
                    "Subscriptions and session RPC methods require a persistent connection");
        }
        if (methodClass == RpcMethodClass.NODE_ADMIN) {
            return jsonError(HttpStatus.FORBIDDEN, "NODE_ADMIN_FORBIDDEN",
                    "Node administration methods are not exposed through the proxy");
        }
        if (clientId == null && !administrator && !methodClass.isReadOnly()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("{\"error\":\"View-only role cannot submit state-changing RPC methods\"}");
        }

        List<Provider> providers = providerService.findEnabledByNetwork(networkCode);
        if (providers.isEmpty()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("{\"error\":\"No enabled provider\"}");
        }
        RoutingPlan plan = routingService.plan(networkCode, providers, descriptor,
                payload.getBytes(StandardCharsets.UTF_8).length);
        if (plan.candidates().isEmpty()) {
            if (plan.insufficientHealthyProviders()) {
                return withMetadata(jsonError(HttpStatus.SERVICE_UNAVAILABLE,
                                "INSUFFICIENT_HEALTHY_PROVIDERS", plan.reason()),
                        requestId, null, 0, methodClass);
            }
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("{\"error\":\"No eligible provider\"}");
        }

        String method = descriptor.methodLabel();
        BroadcastIntent broadcastIntent = null;
        if (methodClass == RpcMethodClass.BROADCAST) {
            if (deadlineEpochMs != null && System.currentTimeMillis() >= deadlineEpochMs) {
                return withMetadata(jsonError(HttpStatus.GATEWAY_TIMEOUT, "REQUEST_DEADLINE_EXCEEDED",
                        "Proxy request deadline was exceeded before broadcast"), requestId, null, 0, methodClass);
            }
            var begin = broadcastIntentService.begin(clientId == null ? "human-admin" : clientId,
                    networkCode.toUpperCase(), idempotencyKey, payload, transactionHash, requestId);
            broadcastIntent = begin.intent();
            if (begin.replayed()) {
                if (broadcastIntent.getResponseBody() != null) {
                    return withBroadcastOutcome(withMetadata(ResponseEntity.ok()
                                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                    .body(broadcastIntent.getResponseBody()), requestId, null, 0, methodClass),
                            broadcastIntent.getOutcome(), true);
                }
                return withBroadcastOutcome(withMetadata(jsonError(HttpStatus.ACCEPTED, "BROADCAST_" + broadcastIntent.getOutcome(),
                                "Existing broadcast intent was not sent again"), requestId, null, 0, methodClass),
                        broadcastIntent.getOutcome(), true);
            }
        }
        String lastErrorCode = "ALL_PROVIDERS_FAILED";
        for (int index = 0; index < plan.candidates().size(); index++) {
            if (deadlineEpochMs != null && System.currentTimeMillis() >= deadlineEpochMs) {
                return withMetadata(jsonError(HttpStatus.GATEWAY_TIMEOUT, "REQUEST_DEADLINE_EXCEEDED",
                        "Proxy request deadline was exceeded"), requestId, null, index, methodClass);
            }
            Provider provider = plan.candidates().get(index);
            long started = System.nanoTime();
            try {
                String response = rpcTransportService.post(provider, payload);
                circuitBreaker.success(provider.getId());
                if (hasRpcError(response)) {
                    if (broadcastIntent != null) {
                        broadcastIntentService.outcome(broadcastIntent, provider.getId(), "REJECTED",
                                "UPSTREAM_RPC_ERROR", response);
                    }
                    routingEventService.record(requestId, networkCode, method, methodClass.name(),
                            clientId == null ? "human" : clientId, provider, plan.strategy(), index + 1,
                            (System.nanoTime() - started) / 1_000_000, "RPC_ERROR",
                            plan.reason() + "; upstream returned a JSON-RPC error");
                    ResponseEntity<String> result = withMetadata(ResponseEntity.ok()
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .body(response), requestId, provider, index + 1, methodClass);
                    return broadcastIntent == null ? result : withBroadcastOutcome(result, "REJECTED", false);
                }
                if (broadcastIntent != null) {
                    broadcastIntentService.outcome(broadcastIntent, provider.getId(), "ACCEPTED", null, response);
                }
                routingEventService.record(requestId, networkCode, method, methodClass.name(),
                        clientId == null ? "human" : clientId, provider, plan.strategy(), index + 1,
                        (System.nanoTime() - started) / 1_000_000, "SUCCESS",
                        plan.reason() + (index > 0 ? "; failover attempt" : "; primary selection"));
                ResponseEntity<String> result = withMetadata(ResponseEntity.ok()
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .body(response), requestId, provider, index + 1, methodClass);
                return broadcastIntent == null ? result : withBroadcastOutcome(result, "ACCEPTED", false);
            } catch (Exception error) {
                circuitBreaker.failure(provider.getId());
                lastErrorCode = error instanceof RpcTransportException transport
                        ? transport.code() : "INVALID_UPSTREAM_RESPONSE";
                if (broadcastIntent != null) {
                    broadcastIntentService.outcome(broadcastIntent, provider.getId(), "UNKNOWN",
                            lastErrorCode, null);
                }
                routingEventService.record(requestId, networkCode, method, methodClass.name(),
                        clientId == null ? "human" : clientId, provider, plan.strategy(), index + 1,
                        (System.nanoTime() - started) / 1_000_000, "FAILED",
                        plan.reason() + "; " + lastErrorCode
                                + (index > 0 ? "; failover attempt failed" : "; primary attempt failed"));
                // Never replay state-changing RPCs automatically: a timeout does not prove that the provider rejected it.
                if (broadcastIntent != null) {
                    return withBroadcastOutcome(withMetadata(jsonError(HttpStatus.GATEWAY_TIMEOUT,
                                    "BROADCAST_OUTCOME_UNKNOWN",
                                    "Provider outcome is unknown; query the broadcast status before retrying"),
                            requestId, provider, index + 1, methodClass), "UNKNOWN", false);
                }
                if (!plan.failoverEnabled() || !methodClass.isFailoverSafe()) break;
            }
        }
        return withMetadata(jsonError(HttpStatus.BAD_GATEWAY, lastErrorCode,
                "All eligible providers failed"), requestId, null, plan.candidates().size(), methodClass);
    }

    private boolean hasScope(Set<String> scopes, String networkCode, RpcMethodClass methodClass) {
        String action = methodClass.isReadOnly() ? "read" : "broadcast";
        String network = networkCode.toUpperCase();
        return scopes.contains("rpc:*:" + action) || scopes.contains("rpc:" + network + ":" + action);
    }

    private boolean validCorrelationId(String correlationId) {
        return correlationId != null && correlationId.matches("[A-Za-z0-9._:-]{1,100}");
    }

    private ResponseEntity<String> withMetadata(ResponseEntity<String> response, String requestId,
                                                Provider provider, int attempts, RpcMethodClass methodClass) {
        var builder = ResponseEntity.status(response.getStatusCode())
                .headers(response.getHeaders())
                .header("X-Request-Id", requestId)
                .header("X-Attempt-Count", String.valueOf(attempts))
                .header("X-RPC-Classification", methodClass.name());
        if (provider != null) builder.header("X-Provider-Id", String.valueOf(provider.getId()));
        return builder.body(response.getBody());
    }

    private ResponseEntity<String> withBroadcastOutcome(ResponseEntity<String> response, String outcome,
                                                        boolean idempotentReplay) {
        return ResponseEntity.status(response.getStatusCode())
                .headers(response.getHeaders())
                .header("X-Broadcast-Outcome", outcome)
                .header("X-Idempotent-Replay", String.valueOf(idempotentReplay))
                .body(response.getBody());
    }

    private boolean hasRpcError(String response) throws Exception {
        var root = objectMapper.readTree(response);
        if (root == null || (!root.isObject() && !root.isArray())) {
            throw new IllegalStateException("Provider returned an invalid JSON-RPC response");
        }
        if (root.isArray()) {
            for (var item : root) if (item.has("error")) return true;
            return false;
        }
        return root.has("error");
    }

    private ResponseEntity<String> jsonError(HttpStatus status, String code, String message) {
        try {
            String body = objectMapper.writeValueAsString(objectMapper.createObjectNode()
                    .put("error", code)
                    .put("message", message));
            return ResponseEntity.status(status)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(body);
        } catch (Exception error) {
            return ResponseEntity.status(status).body("{\"error\":\"" + code + "\"}");
        }
    }
}
