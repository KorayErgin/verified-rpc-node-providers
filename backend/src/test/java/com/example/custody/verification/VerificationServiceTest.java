package com.example.custody.verification;

import com.example.custody.network.*;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.routing.dto.RoutingPlan;
import com.example.custody.routing.entity.RoutingPolicy;
import com.example.custody.routing.service.ProviderCircuitBreaker;
import com.example.custody.routing.service.RoutingService;
import com.example.custody.verification.service.VerificationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VerificationServiceTest {
    private final ProviderService providerService = mock(ProviderService.class);
    private final RoutingService routingService = mock(RoutingService.class);
    private final RpcTransportService transport = mock(RpcTransportService.class);
    private final ProviderCircuitBreaker circuitBreaker = new ProviderCircuitBreaker();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final NetworkRpcAdapterRegistry registry = new NetworkRpcAdapterRegistry(objectMapper);
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final VerificationService service = new VerificationService(providerService, routingService,
            registry, transport, circuitBreaker, objectMapper, executor);

    @BeforeEach
    void bridgeProviderTransport() throws Exception {
        lenient().when(transport.post(any(Provider.class), anyString())).thenAnswer(invocation ->
                transport.post(((Provider) invocation.getArgument(0)).getRpcUrl(), invocation.getArgument(1)));
    }

    @AfterEach
    void closeExecutor() {
        executor.shutdownNow();
    }

    @Test
    void verifiesTwoMatchingDeterministicResults() throws Exception {
        List<Provider> providers = providers(3);
        stubPlan(providers, 2, 3);
        when(transport.post("http://node-1", "{}")).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"value\":\"ok\"}}");
        when(transport.post("http://node-2", "{}")).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"value\":\"ok\"}}");
        when(transport.post("http://node-3", "{}")).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"value\":\"different\"}}");

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_getBalance", RpcMethodClass.READ_STABLE), "request-1", null);

        assertThat(response.status()).isEqualTo("VERIFIED");
        assertThat(response.agreementCount()).isEqualTo(2);
        assertThat(response.result().path("value").asText()).isEqualTo("ok");
    }

    @Test
    void appliesBlockLagToleranceToHeightQuorum() throws Exception {
        List<Provider> providers = providers(3);
        stubPlan(providers, 2, 2);
        when(transport.post("http://node-1", "{}")).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0x64\"}");
        when(transport.post("http://node-2", "{}")).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":\"0x65\"}");
        when(transport.post("http://node-3", "{}")).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":\"0x70\"}");

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_blockNumber", RpcMethodClass.READ_VOLATILE), "request-2", null);

        assertThat(response.status()).isEqualTo("VERIFIED");
        assertThat(response.agreementCount()).isEqualTo(2);
    }

    @Test
    void reportsDisagreementWhenSuccessfulProvidersDoNotMatch() throws Exception {
        List<Provider> providers = providers(2);
        stubPlan(providers, 2, 3);
        when(transport.post("http://node-1", "{}")).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"a\"}");
        when(transport.post("http://node-2", "{}")).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":\"b\"}");

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_getCode", RpcMethodClass.READ_STABLE), "request-3", null);

        assertThat(response.status()).isEqualTo("DISAGREEMENT");
        assertThat(response.agreementCount()).isEqualTo(1);
    }

    @Test
    void reportsInsufficientQuorumWhenOneProviderReturnsRpcError() throws Exception {
        List<Provider> providers = providers(2);
        stubPlan(providers, 2, 3);
        circuitBreaker.failure(2L);
        circuitBreaker.failure(2L);
        circuitBreaker.failure(2L);
        when(transport.post("http://node-1", "{}")).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"a\"}");
        when(transport.post("http://node-2", "{}")).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":2,\"error\":{\"code\":-1}}");

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_getCode", RpcMethodClass.READ_STABLE), "request-4", null);

        assertThat(response.status()).isEqualTo("INSUFFICIENT_QUORUM");
        assertThat(response.respondedProviders()).isEqualTo(2);
        assertThat(response.observations()).anyMatch(item -> "UPSTREAM_RPC_ERROR".equals(item.errorCode()));
        assertThat(circuitBreaker.isAvailable(2L)).isTrue();
    }

    @Test
    void treatsBitcoinStyleNullErrorFieldAsSuccess() throws Exception {
        List<Provider> providers = providers(2);
        when(providerService.findEnabledByNetwork("BITCOIN_MAINNET")).thenReturn(providers);
        when(routingService.verificationPlan(eq("BITCOIN_MAINNET"), eq(providers), any(), anyInt()))
                .thenReturn(new RoutingPlan("PRIORITY", "test", true, 2,
                        providers.size(), false, providers));
        when(routingService.policySnapshot("BITCOIN_MAINNET"))
                .thenReturn(new RoutingPolicy("BITCOIN_MAINNET", "PRIORITY", 3000, 3, true, 2));
        when(transport.post("http://node-1", "{}"))
                .thenReturn("{\"result\":\"0102\",\"error\":null,\"id\":1}");
        when(transport.post("http://node-2", "{}"))
                .thenReturn("{\"result\":\"0102\",\"error\":null,\"id\":2}");

        var response = service.verify("BITCOIN_MAINNET", "{}",
                new RpcRequestDescriptor(List.of("getrawtransaction"), RpcMethodClass.READ_STABLE,
                        false, false, false, false),
                "request-btc-null-error", null);

        assertThat(response.status()).isEqualTo("VERIFIED");
        assertThat(response.result().asText()).isEqualTo("0102");
    }

    @Test
    void canonicalizesObjectFieldOrderBeforeExactComparison() throws Exception {
        List<Provider> providers = providers(2);
        stubPlan(providers, 2, 3);
        when(transport.post("http://node-1", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"a\":1,\"nested\":{\"x\":2,\"y\":3}}}");
        when(transport.post("http://node-2", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"nested\":{\"y\":3,\"x\":2},\"a\":1}}");

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_getBalance", RpcMethodClass.READ_STABLE), "request-5", null);

        assertThat(response.status()).isEqualTo("VERIFIED");
        assertThat(response.agreementCount()).isEqualTo(2);
        assertThat(response.observations()).extracting(item -> item.resultDigest()).containsOnly(
                response.observations().get(0).resultDigest());
    }

    @Test
    void doesNotQueryProvidersWhenHealthyGateIsInsufficient() {
        List<Provider> providers = providers(1);
        when(providerService.findEnabledByNetwork("ETHEREUM_MAINNET")).thenReturn(providers);
        when(routingService.verificationPlan(eq("ETHEREUM_MAINNET"), eq(providers), any(), anyInt()))
                .thenReturn(new RoutingPlan("PRIORITY", "requires 2", true,
                        2, 1, true, List.of()));
        when(routingService.policySnapshot("ETHEREUM_MAINNET"))
                .thenReturn(new RoutingPolicy("ETHEREUM_MAINNET", "PRIORITY", 3000, 3, true, 2));

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_chainId", RpcMethodClass.READ_STABLE), "request-6", null);

        assertThat(response.status()).isEqualTo("INSUFFICIENT_QUORUM");
        assertThat(response.eligibleProviders()).isEqualTo(1);
        assertThat(response.respondedProviders()).isZero();
        verifyNoInteractions(transport);
    }

    @Test
    void rejectsStateChangingMethodsEvenIfCalledOutsideController() {
        assertThatThrownBy(() -> service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_sendRawTransaction", RpcMethodClass.BROADCAST), "request-7", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Only read");
        verifyNoInteractions(providerService, routingService, transport);
    }

    @Test
    void excludesTransportAndInvalidJsonFailuresFromQuorum() throws Exception {
        List<Provider> providers = providers(3);
        stubPlan(providers, 2, 3);
        when(transport.post("http://node-1", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"ok\"}");
        when(transport.post("http://node-2", "{}"))
                .thenThrow(new RpcTransportException("UPSTREAM_TIMEOUT", null));
        when(transport.post("http://node-3", "{}")).thenReturn("not-json");

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_getCode", RpcMethodClass.READ_STABLE), "request-8", null);

        assertThat(response.status()).isEqualTo("INSUFFICIENT_QUORUM");
        assertThat(response.agreementCount()).isEqualTo(1);
        assertThat(response.observations()).anyMatch(item -> "UPSTREAM_TIMEOUT".equals(item.errorCode()));
        assertThat(response.observations()).anyMatch(item -> "INVALID_UPSTREAM_RESPONSE".equals(item.errorCode()));
    }

    @Test
    void reportsHeightDisagreementWhenValuesExceedTolerance() throws Exception {
        List<Provider> providers = providers(2);
        stubPlan(providers, 2, 2);
        when(transport.post("http://node-1", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0x64\"}");
        when(transport.post("http://node-2", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":\"0x70\"}");

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_blockNumber", RpcMethodClass.READ_VOLATILE), "request-9", null);

        assertThat(response.status()).isEqualTo("DISAGREEMENT");
        assertThat(response.agreementCount()).isEqualTo(1);
    }

    @Test
    void choosesLargestHeightWindowIncludingToleranceBoundaryAndReturnsMedian() throws Exception {
        List<Provider> providers = providers(4);
        stubPlan(providers, 3, 2);
        when(transport.post("http://node-1", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0x64\"}");
        when(transport.post("http://node-2", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":\"0x65\"}");
        when(transport.post("http://node-3", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":\"0x66\"}");
        when(transport.post("http://node-4", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":4,\"result\":\"0x70\"}");

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_blockNumber", RpcMethodClass.READ_VOLATILE), "request-11", null);

        assertThat(response.status()).isEqualTo("VERIFIED");
        assertThat(response.agreementCount()).isEqualTo(3);
        assertThat(response.result().asText()).isEqualTo("0x65");
    }

    @Test
    void excludesUnparseableHeightFromAgreementWithoutCrashingVerification() throws Exception {
        List<Provider> providers = providers(3);
        stubPlan(providers, 2, 2);
        when(transport.post("http://node-1", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"invalid-height\"}");
        when(transport.post("http://node-2", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":\"0x64\"}");
        when(transport.post("http://node-3", "{}"))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":\"0x64\"}");

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_blockNumber", RpcMethodClass.READ_VOLATILE), "request-12", null);

        assertThat(response.status()).isEqualTo("VERIFIED");
        assertThat(response.agreementCount()).isEqualTo(2);
    }

    @Test
    void comparesBatchResponsesAsCanonicalExactArrays() throws Exception {
        List<Provider> providers = providers(2);
        stubPlan(providers, 2, 3);
        String first = "[{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"a\":1,\"b\":2}},"
                + "{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":\"x\"}]";
        String second = "[{\"id\":1,\"result\":{\"b\":2,\"a\":1},\"jsonrpc\":\"2.0\"},"
                + "{\"result\":\"x\",\"id\":2,\"jsonrpc\":\"2.0\"}]";
        when(transport.post("http://node-1", "{}")).thenReturn(first);
        when(transport.post("http://node-2", "{}")).thenReturn(second);
        RpcRequestDescriptor batch = new RpcRequestDescriptor(
                List.of("eth_getCode", "eth_getBalance"), RpcMethodClass.READ_STABLE,
                true, false, false, false);

        var response = service.verify(
                "ETHEREUM_MAINNET", "{}", batch, "request-13", null);

        assertThat(response.status()).isEqualTo("VERIFIED");
        assertThat(response.agreementCount()).isEqualTo(2);
    }

    @Test
    void marksProvidersThatMissTheCommonDeadlineAsFailed() throws Exception {
        List<Provider> providers = providers(2);
        stubPlan(providers, 2, 3);
        when(transport.post(anyString(), eq("{}"))).thenAnswer(invocation -> {
            Thread.sleep(100);
            return "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"ok\"}";
        });

        var response = service.verify("ETHEREUM_MAINNET", "{}",
                descriptor("eth_getCode", RpcMethodClass.READ_STABLE), "request-10",
                System.currentTimeMillis() + 5);

        assertThat(response.status()).isEqualTo("INSUFFICIENT_QUORUM");
        assertThat(response.observations()).hasSize(2)
                .allMatch(item -> "VERIFY_DEADLINE_EXCEEDED".equals(item.errorCode()));
    }

    private void stubPlan(List<Provider> providers, int minimum, long maxBlockLag) {
        when(providerService.findEnabledByNetwork("ETHEREUM_MAINNET")).thenReturn(providers);
        when(routingService.verificationPlan(eq("ETHEREUM_MAINNET"), eq(providers), any(), anyInt()))
                .thenReturn(new RoutingPlan("PRIORITY", "test", true, minimum,
                        providers.size(), false, providers));
        when(routingService.policySnapshot("ETHEREUM_MAINNET"))
                .thenReturn(new RoutingPolicy("ETHEREUM_MAINNET", "PRIORITY", 3000,
                        maxBlockLag, true, minimum));
    }

    private List<Provider> providers(int count) {
        return java.util.stream.IntStream.rangeClosed(1, count).mapToObj(index -> {
            Provider provider = new Provider("node-" + index, "ETHEREUM_MAINNET",
                    "http://node-" + index, index);
            provider.setId((long) index);
            return provider;
        }).toList();
    }

    private RpcRequestDescriptor descriptor(String method, RpcMethodClass methodClass) {
        return new RpcRequestDescriptor(List.of(method), methodClass, false,
                false, false, false);
    }
}
