package com.example.custody.gateway;

import com.example.custody.broadcast.entity.BroadcastIntent;
import com.example.custody.broadcast.service.BroadcastIntentService;
import com.example.custody.gateway.service.RpcGatewayService;
import com.example.custody.network.*;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.routing.dto.RoutingPlan;
import com.example.custody.routing.service.ProviderCircuitBreaker;
import com.example.custody.routing.service.RoutingEventService;
import com.example.custody.routing.service.RoutingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RpcGatewayServiceTest {
    private final ProviderService providerService = mock(ProviderService.class);
    private final RoutingService routingService = mock(RoutingService.class);
    private final RoutingEventService routingEventService = mock(RoutingEventService.class);
    private final RpcTransportService transport = mock(RpcTransportService.class);
    private final NetworkRpcAdapterRegistry adapters = mock(NetworkRpcAdapterRegistry.class);
    private final BroadcastIntentService broadcastService = mock(BroadcastIntentService.class);
    private ProviderCircuitBreaker circuitBreaker;
    private RpcGatewayService service;

    @BeforeEach
    void setUp() throws Exception {
        reset(providerService, routingService, routingEventService, transport, adapters, broadcastService);
        lenient().when(transport.post(any(Provider.class), anyString())).thenAnswer(invocation ->
                transport.post(((Provider) invocation.getArgument(0)).getRpcUrl(), invocation.getArgument(1)));
        circuitBreaker = new ProviderCircuitBreaker();
        service = new RpcGatewayService(providerService, routingService, routingEventService,
                new ObjectMapper(), transport, adapters, broadcastService, circuitBreaker);
    }

    @Test
    void rejectsMalformedRpcRequest() throws Exception {
        when(adapters.classify(anyString(), anyString())).thenThrow(new IllegalArgumentException("bad json"));

        var response = forward(true, null, Set.of(), null, null);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).contains("INVALID_RPC_REQUEST");
        verifyNoInteractions(providerService, transport);
    }

    @Test
    void enforcesServiceClientScopeBeforeRouting() throws Exception {
        classify(RpcMethodClass.READ_STABLE);

        var response = forward(false, "service-a", Set.of("rpc:BASE_MAINNET:read"), null, null);

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getBody()).contains("INSUFFICIENT_SCOPE");
        verifyNoInteractions(providerService, transport);
    }

    @Test
    void rejectsUnsupportedSubscriptionAdminAndViewerBroadcastMethods() throws Exception {
        classify(RpcMethodClass.UNSUPPORTED);
        assertThat(forward(true, null, Set.of(), null, null).getStatusCode().value()).isEqualTo(422);
        classify(RpcMethodClass.SUBSCRIPTION);
        assertThat(forward(true, null, Set.of(), null, null).getBody()).contains("SESSION_RPC_UNSUPPORTED");
        classify(RpcMethodClass.NODE_ADMIN);
        assertThat(forward(true, null, Set.of(), null, null).getStatusCode().value()).isEqualTo(403);
        classify(RpcMethodClass.BROADCAST);
        assertThat(forward(false, null, Set.of(), "idempotency-1", null).getStatusCode().value()).isEqualTo(403);
        verifyNoInteractions(providerService, transport);
    }

    @Test
    void returnsServiceUnavailableWhenNetworkHasNoProviderOrHealthGateFails() throws Exception {
        classify(RpcMethodClass.READ_STABLE);
        when(providerService.findEnabledByNetwork("ETHEREUM_MAINNET")).thenReturn(List.of());
        assertThat(forward(true, null, Set.of(), null, null).getStatusCode().value()).isEqualTo(503);

        Provider provider = provider(1);
        when(providerService.findEnabledByNetwork("ETHEREUM_MAINNET")).thenReturn(List.of(provider));
        when(routingService.plan(eq("ETHEREUM_MAINNET"), anyList(), any(), anyInt()))
                .thenReturn(new RoutingPlan("PRIORITY", "Only 1 healthy providers; policy requires 2",
                        true, 2, 1, true, List.of()));

        var response = forward(true, null, Set.of(), null, null);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).contains("INSUFFICIENT_HEALTHY_PROVIDERS");
        verifyNoInteractions(transport);
    }

    @Test
    void failsOverReadFromPrimaryToSecondaryInPriorityOrder() throws Exception {
        classify(RpcMethodClass.READ_STABLE);
        Provider primary = provider(1);
        Provider secondary = provider(2);
        route(List.of(primary, secondary), true);
        when(transport.post(primary.getRpcUrl(), "{}"))
                .thenThrow(new RpcTransportException("UPSTREAM_TIMEOUT", null));
        when(transport.post(secondary.getRpcUrl(), "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0x1\"}");

        var response = forward(true, null, Set.of(), null, null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getFirst("X-Provider-Id")).isEqualTo("2");
        assertThat(response.getHeaders().getFirst("X-Attempt-Count")).isEqualTo("2");
        var ordered = inOrder(transport);
        ordered.verify(transport).post(primary.getRpcUrl(), "{}");
        ordered.verify(transport).post(secondary.getRpcUrl(), "{}");
    }

    @Test
    void permitsMatchingReadScopeAndRecordsSuccessfulProviderSelection() throws Exception {
        classify(RpcMethodClass.READ_STABLE);
        Provider provider = provider(1);
        route(List.of(provider, provider(2)), true);
        circuitBreaker.failure(1L);
        circuitBreaker.failure(1L);
        circuitBreaker.failure(1L);
        when(transport.post(provider.getRpcUrl(), "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"ok\"}");

        var response = forward(
                false, "service-a", Set.of("rpc:ETHEREUM_MAINNET:read"), null, null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getFirst("X-Request-Id")).isEqualTo("correlation-1");
        assertThat(response.getHeaders().getFirst("X-RPC-Classification")).isEqualTo("READ_STABLE");
        assertThat(circuitBreaker.isAvailable(1L)).isTrue();
        verify(routingEventService).record(eq("correlation-1"), eq("ETHEREUM_MAINNET"),
                eq("method"), eq("READ_STABLE"), eq("service-a"), eq(provider),
                eq("PRIORITY"), eq(1), anyLong(), eq("SUCCESS"), contains("primary selection"));
    }

    @Test
    void treatsInvalidUpstreamJsonAsProviderFailureAndFailsOverForSafeRead() throws Exception {
        classify(RpcMethodClass.READ_STABLE);
        Provider primary = provider(1);
        Provider secondary = provider(2);
        route(List.of(primary, secondary), true);
        when(transport.post(primary.getRpcUrl(), "{}")).thenReturn("not-json");
        when(transport.post(secondary.getRpcUrl(), "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"ok\"}");

        var response = forward(true, null, Set.of(), null, null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getFirst("X-Attempt-Count")).isEqualTo("2");
        verify(routingEventService).record(anyString(), anyString(), anyString(), anyString(),
                anyString(), eq(primary), anyString(), eq(1), anyLong(), eq("FAILED"),
                contains("INVALID_UPSTREAM_RESPONSE"));
    }

    @Test
    void returnsUpstreamRpcErrorWithoutTryingAnotherProvider() throws Exception {
        classify(RpcMethodClass.READ_STABLE);
        Provider primary = provider(1);
        Provider secondary = provider(2);
        route(List.of(primary, secondary), true);
        when(transport.post(primary.getRpcUrl(), "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32000}}");

        var response = forward(true, null, Set.of(), null, null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("\"error\"");
        assertThat(response.getHeaders().getFirst("X-Attempt-Count")).isEqualTo("1");
        verify(transport, never()).post(secondary.getRpcUrl(), "{}");
    }

    @Test
    void doesNotFailOverExpensiveReadOrWhenPolicyDisablesFailover() throws Exception {
        Provider primary = provider(1);
        Provider secondary = provider(2);
        classify(RpcMethodClass.EXPENSIVE_READ);
        route(List.of(primary, secondary), true);
        when(transport.post(primary.getRpcUrl(), "{}"))
                .thenThrow(new RpcTransportException("UPSTREAM_TIMEOUT", null));

        assertThat(forward(true, null, Set.of(), null, null).getStatusCode().value()).isEqualTo(502);
        verify(transport, never()).post(secondary.getRpcUrl(), "{}");

        reset(transport);
        classify(RpcMethodClass.READ_STABLE);
        route(List.of(primary, secondary), false);
        when(transport.post(primary.getRpcUrl(), "{}"))
                .thenThrow(new RpcTransportException("UPSTREAM_TIMEOUT", null));

        assertThat(forward(true, null, Set.of(), null, null).getStatusCode().value()).isEqualTo(502);
        verify(transport, never()).post(secondary.getRpcUrl(), "{}");
    }

    @Test
    void neverRetriesBroadcastWhenProviderOutcomeIsUnknown() throws Exception {
        classify(RpcMethodClass.BROADCAST);
        Provider primary = provider(1);
        Provider secondary = provider(2);
        route(List.of(primary, secondary), true);
        BroadcastIntent intent = BroadcastIntent.pending(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1", "fingerprint", null, "request");
        when(broadcastService.begin(eq("service-a"), eq("ETHEREUM_MAINNET"), eq("idempotency-1"),
                eq("{}"), isNull(), anyString()))
                .thenReturn(new BroadcastIntentService.BeginResult(intent, false));
        when(transport.post(primary.getRpcUrl(), "{}"))
                .thenThrow(new RpcTransportException("UPSTREAM_TIMEOUT", null));

        var response = forward(false, "service-a", Set.of("rpc:*:broadcast"), "idempotency-1", null);

        assertThat(response.getStatusCode().value()).isEqualTo(504);
        assertThat(response.getBody()).contains("BROADCAST_OUTCOME_UNKNOWN");
        assertThat(response.getHeaders().getFirst("X-Broadcast-Outcome")).isEqualTo("UNKNOWN");
        verify(transport, never()).post(secondary.getRpcUrl(), "{}");
        verify(broadcastService).outcome(intent, 1L, "UNKNOWN", "UPSTREAM_TIMEOUT", null);
    }

    @Test
    void marksBroadcastAsAcceptedOrRejectedFromProviderResponse() throws Exception {
        classify(RpcMethodClass.BROADCAST);
        Provider provider = provider(1);
        route(List.of(provider, provider(2)), true);
        BroadcastIntent accepted = BroadcastIntent.pending(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1", "fingerprint", null, "request");
        when(broadcastService.begin(eq("service-a"), eq("ETHEREUM_MAINNET"), eq("idempotency-1"),
                eq("{}"), isNull(), anyString()))
                .thenReturn(new BroadcastIntentService.BeginResult(accepted, false));
        when(transport.post(provider.getRpcUrl(), "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0xhash\"}");

        var acceptedResponse = forward(
                false, "service-a", Set.of("rpc:ETHEREUM_MAINNET:broadcast"), "idempotency-1", null);

        assertThat(acceptedResponse.getHeaders().getFirst("X-Broadcast-Outcome")).isEqualTo("ACCEPTED");
        verify(broadcastService).outcome(accepted, 1L, "ACCEPTED", null,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0xhash\"}");

        reset(transport, broadcastService);
        lenient().when(transport.post(any(Provider.class), anyString())).thenAnswer(invocation ->
                transport.post(((Provider) invocation.getArgument(0)).getRpcUrl(), invocation.getArgument(1)));
        BroadcastIntent rejected = BroadcastIntent.pending(
                "service-a", "ETHEREUM_MAINNET", "idempotency-2", "fingerprint", null, "request");
        when(broadcastService.begin(eq("service-a"), eq("ETHEREUM_MAINNET"), eq("idempotency-2"),
                eq("{}"), isNull(), anyString()))
                .thenReturn(new BroadcastIntentService.BeginResult(rejected, false));
        when(transport.post(provider.getRpcUrl(), "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-1}}");

        var rejectedResponse = forward(
                false, "service-a", Set.of("rpc:*:broadcast"), "idempotency-2", null);

        assertThat(rejectedResponse.getHeaders().getFirst("X-Broadcast-Outcome")).isEqualTo("REJECTED");
        verify(broadcastService).outcome(eq(rejected), eq(1L), eq("REJECTED"),
                eq("UPSTREAM_RPC_ERROR"), contains("\"error\""));
    }

    @Test
    void returnsStoredBroadcastResponseForIdempotentReplayWithoutResending() throws Exception {
        classify(RpcMethodClass.BROADCAST);
        route(List.of(provider(1), provider(2)), true);
        BroadcastIntent existing = BroadcastIntent.pending(
                "service-a", "ETHEREUM_MAINNET", "idempotency-1", "fingerprint", null, "request");
        existing.setOutcome("ACCEPTED");
        existing.setResponseBody("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0xhash\"}");
        when(broadcastService.begin(eq("service-a"), eq("ETHEREUM_MAINNET"), eq("idempotency-1"),
                eq("{}"), isNull(), anyString()))
                .thenReturn(new BroadcastIntentService.BeginResult(existing, true));

        var response = forward(
                false, "service-a", Set.of("rpc:*:broadcast"), "idempotency-1", null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getFirst("X-Idempotent-Replay")).isEqualTo("true");
        assertThat(response.getHeaders().getFirst("X-Broadcast-Outcome")).isEqualTo("ACCEPTED");
        verifyNoInteractions(transport);
    }

    @Test
    void rejectsExpiredBroadcastDeadlineBeforeCreatingIntent() throws Exception {
        classify(RpcMethodClass.BROADCAST);
        route(List.of(provider(1), provider(2)), true);

        var response = forward(false, "service-a", Set.of("rpc:*:broadcast"),
                "idempotency-1", System.currentTimeMillis() - 1);

        assertThat(response.getStatusCode().value()).isEqualTo(504);
        assertThat(response.getBody()).contains("REQUEST_DEADLINE_EXCEEDED");
        verifyNoInteractions(broadcastService, transport);
    }

    @Test
    void rejectsExpiredReadDeadlineWithoutDispatchingAndReplacesUnsafeCorrelationId() throws Exception {
        classify(RpcMethodClass.READ_STABLE);
        route(List.of(provider(1), provider(2)), true);

        var expired = service.forward("ETHEREUM_MAINNET", "{}", true, null, Set.of(),
                "bad correlation!", System.currentTimeMillis() - 1, null, null);

        assertThat(expired.getStatusCode().value()).isEqualTo(504);
        assertThat(expired.getHeaders().getFirst("X-Request-Id"))
                .isNotEqualTo("bad correlation!")
                .matches("[0-9a-f-]{36}");
        verifyNoInteractions(transport);
    }

    @Test
    void reportsLastTransportFailureWhenAllReadProvidersFail() throws Exception {
        classify(RpcMethodClass.READ_STABLE);
        Provider first = provider(1);
        Provider second = provider(2);
        route(List.of(first, second), true);
        when(transport.post(first.getRpcUrl(), "{}"))
                .thenThrow(new RpcTransportException("UPSTREAM_TIMEOUT", null));
        when(transport.post(second.getRpcUrl(), "{}"))
                .thenThrow(new RpcTransportException("UPSTREAM_CONNECTION_FAILED", null));

        var response = forward(true, null, Set.of(), null, null);

        assertThat(response.getStatusCode().value()).isEqualTo(502);
        assertThat(response.getBody()).contains("UPSTREAM_CONNECTION_FAILED");
        assertThat(response.getHeaders().getFirst("X-Attempt-Count")).isEqualTo("2");
    }

    private org.springframework.http.ResponseEntity<String> forward(
            boolean administrator, String clientId, Set<String> scopes,
            String idempotencyKey, Long deadline) {
        return service.forward("ETHEREUM_MAINNET", "{}", administrator, clientId, scopes,
                "correlation-1", deadline, idempotencyKey, null);
    }

    private void classify(RpcMethodClass methodClass) {
        when(adapters.classify(anyString(), anyString())).thenReturn(new RpcRequestDescriptor(
                List.of("method"), methodClass, false, false, false, false));
    }

    private void route(List<Provider> providers, boolean failover) {
        when(providerService.findEnabledByNetwork("ETHEREUM_MAINNET")).thenReturn(providers);
        when(routingService.plan(eq("ETHEREUM_MAINNET"), eq(providers), any(), anyInt()))
                .thenReturn(new RoutingPlan("PRIORITY", "test", failover,
                        2, providers.size(), false, providers));
    }

    private Provider provider(long id) {
        Provider provider = new Provider("node-" + id, "ETHEREUM_MAINNET", "http://node-" + id, (int) id);
        provider.setId(id);
        return provider;
    }
}
