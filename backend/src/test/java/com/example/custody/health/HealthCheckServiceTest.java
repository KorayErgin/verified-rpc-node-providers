package com.example.custody.health;

import com.example.custody.alert.service.AlertService;
import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.repository.HealthSampleRepository;
import com.example.custody.health.service.HealthCheckService;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcTransportException;
import com.example.custody.network.RpcTransportService;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class HealthCheckServiceTest {
    private final ProviderService providerService = mock(ProviderService.class);
    private final HealthSampleRepository repository = mock(HealthSampleRepository.class);
    private final AlertService alertService = mock(AlertService.class);
    private final RpcTransportService transport = mock(RpcTransportService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final NetworkRpcAdapterRegistry adapters = new NetworkRpcAdapterRegistry(objectMapper);
    private HealthCheckService service;

    @BeforeEach
    void setUp() throws Exception {
        reset(providerService, repository, alertService, transport);
        lenient().when(transport.post(any(Provider.class), anyString())).thenAnswer(invocation ->
                transport.post(((Provider) invocation.getArgument(0)).getRpcUrl(), invocation.getArgument(1)));
        service = new HealthCheckService(
                providerService, repository, alertService, transport, objectMapper, adapters);
        when(repository.save(any(HealthSample.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void marksProviderHealthyWhenHeightIdentityAndFinalityAreValid() throws Exception {
        Provider provider = evmProvider(1, "0x1");
        when(providerService.findAllEnabledEntities()).thenReturn(List.of(provider));
        stubHealthyEvm(provider, "0x1", "0x64");

        assertThat(service.checkEnabledProviders()).isEqualTo(1);

        HealthSample sample = service.latestSnapshot(1L);
        assertThat(sample.getStatus()).isEqualTo("HEALTHY");
        assertThat(sample.getBlockHeight()).isEqualTo(100);
        assertThat(sample.getFinalizedHeight()).isEqualTo(96);
        assertThat(sample.getChainIdentity()).isEqualTo("0x1");
        assertThat(sample.getHeadHash()).isEqualTo("0xabc");
        verify(alertService).syncProviderHealth(sample);
    }

    @Test
    void marksProviderMisconfiguredWhenChainIdentityDoesNotMatch() throws Exception {
        Provider provider = evmProvider(1, "0x1");
        when(providerService.findAllEnabledEntities()).thenReturn(List.of(provider));
        stubHealthyEvm(provider, "0x2105", "0x64");

        service.checkEnabledProviders();

        HealthSample sample = service.latestSnapshot(1L);
        assertThat(sample.getStatus()).isEqualTo("MISCONFIGURED");
        assertThat(sample.getErrorMessage()).contains("chain identity");
    }

    @Test
    void marksProviderUnhealthyWhenTransportFailsWithoutLeakingExceptionDetails() throws Exception {
        Provider provider = evmProvider(1, "0x1");
        when(providerService.findAllEnabledEntities()).thenReturn(List.of(provider));
        when(transport.post(eq(provider.getRpcUrl()), anyString()))
                .thenThrow(new RpcTransportException("UPSTREAM_TIMEOUT", new RuntimeException("secret")));

        service.checkEnabledProviders();

        HealthSample sample = service.latestSnapshot(1L);
        assertThat(sample.getStatus()).isEqualTo("UNHEALTHY");
        assertThat(sample.getErrorMessage()).isEqualTo("Health probe failed: RpcTransportException");
        assertThat(sample.getAvailabilityScore()).isZero();
    }

    @Test
    void degradesProviderThatLagsBehindNetworkMedian() throws Exception {
        Provider current = evmProvider(1, "0x1");
        Provider lagging = evmProvider(2, "0x1");
        when(providerService.findAllEnabledEntities()).thenReturn(List.of(current, lagging));
        stubHealthyEvm(current, "0x1", "0x64");
        stubHealthyEvm(lagging, "0x1", "0x5a");

        service.checkEnabledProviders();

        assertThat(service.latestSnapshot(1L).getStatus()).isEqualTo("HEALTHY");
        assertThat(service.latestSnapshot(2L).getStatus()).isEqualTo("DEGRADED");
        assertThat(service.latestSnapshot(2L).getBlockLag()).isEqualTo(10);
    }

    private Provider evmProvider(long id, String expectedIdentity) {
        Provider provider = new Provider(
                "node-" + id, "ETHEREUM_MAINNET", "http://node-" + id, (int) id);
        provider.setId(id);
        provider.configureCapabilities(false, false, true, false, 1000, expectedIdentity);
        return provider;
    }

    private void stubHealthyEvm(Provider provider, String identity, String height) throws Exception {
        String url = provider.getRpcUrl();
        when(transport.post(url, adapters.latestHeightRequest("ETHEREUM_MAINNET")))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"" + height + "\"}");
        when(transport.post(url, adapters.chainIdentityRequest("ETHEREUM_MAINNET")))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"" + identity + "\"}");
        String timestamp = "0x" + Long.toHexString(Instant.now().getEpochSecond());
        when(transport.post(url, adapters.finalizedHeadRequest("ETHEREUM_MAINNET")))
                .thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{"
                        + "\"number\":\"0x60\",\"hash\":\"0xabc\",\"timestamp\":\"" + timestamp + "\"}}");
    }
}
