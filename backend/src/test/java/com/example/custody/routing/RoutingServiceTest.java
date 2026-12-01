package com.example.custody.routing;

import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.service.HealthCheckService;
import com.example.custody.network.RpcMethodClass;
import com.example.custody.network.RpcRequestDescriptor;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.routing.dto.RoutingPolicyRequest;
import com.example.custody.routing.entity.RoutingPolicy;
import com.example.custody.routing.repository.RoutingPolicyRepository;
import com.example.custody.routing.service.ProviderCircuitBreaker;
import com.example.custody.routing.service.RoutingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class RoutingServiceTest {
    private final RoutingPolicyRepository policyRepository = mock(RoutingPolicyRepository.class);
    private final HealthCheckService healthCheckService = mock(HealthCheckService.class);
    private final ProviderService providerService = mock(ProviderService.class);
    private ProviderCircuitBreaker circuitBreaker;
    private RoutingService service;

    @BeforeEach
    void setUp() {
        reset(policyRepository, healthCheckService, providerService);
        circuitBreaker = new ProviderCircuitBreaker();
        service = new RoutingService(policyRepository, healthCheckService, providerService, circuitBreaker);
    }

    @Test
    void selectsHealthyProvidersInStrictConfiguredPriorityOrder() {
        Provider tertiary = provider(3, 30);
        Provider primary = provider(1, 10);
        Provider secondary = provider(2, 20);
        healthy(primary);
        healthy(secondary);
        healthy(tertiary);

        var plan = service.plan("ETHEREUM_MAINNET", List.of(tertiary, primary, secondary), read(), 100);

        assertThat(plan.insufficientHealthyProviders()).isFalse();
        assertThat(plan.minimumHealthyProviders()).isEqualTo(2);
        assertThat(plan.candidates()).extracting(Provider::getId).containsExactly(1L, 2L, 3L);
    }

    @Test
    void failsClosedWhenFewerThanMinimumProvidersAreHealthy() {
        Provider healthy = provider(1, 10);
        Provider unhealthy = provider(2, 20);
        healthy(healthy);
        sample(unhealthy, "UNHEALTHY", 100, 0, 0, Instant.now());

        var plan = service.plan("ETHEREUM_MAINNET", List.of(healthy, unhealthy), read(), 100);

        assertThat(plan.insufficientHealthyProviders()).isTrue();
        assertThat(plan.eligibleProviderCount()).isEqualTo(1);
        assertThat(plan.candidates()).isEmpty();
        assertThat(plan.reason()).contains("requires 2");
    }

    @Test
    void excludesMissingStaleDegradedSlowLaggingAndOldHeadSamples() {
        Provider good1 = provider(1, 1);
        Provider good2 = provider(2, 2);
        Provider missing = provider(3, 3);
        Provider stale = provider(4, 4);
        Provider degraded = provider(5, 5);
        Provider slow = provider(6, 6);
        Provider lagging = provider(7, 7);
        Provider oldHead = provider(8, 8);
        healthy(good1);
        healthy(good2);
        sample(stale, "HEALTHY", 100, 0, 0, Instant.now().minusSeconds(61));
        sample(degraded, "DEGRADED", 100, 0, 0, Instant.now());
        sample(slow, "HEALTHY", 3001, 0, 0, Instant.now());
        sample(lagging, "HEALTHY", 100, 4, 0, Instant.now());
        sample(oldHead, "HEALTHY", 100, 0, 1801, Instant.now());

        var plan = service.verificationPlan("ETHEREUM_MAINNET",
                List.of(good1, good2, missing, stale, degraded, slow, lagging, oldHead), read(), 100);

        assertThat(plan.candidates()).extracting(Provider::getId).containsExactly(1L, 2L);
        assertThat(plan.eligibleProviderCount()).isEqualTo(2);
    }

    @Test
    void excludesProvidersWithoutRequiredCapabilitiesOrWithOpenCircuit() {
        Provider good1 = provider(1, 1);
        Provider good2 = provider(2, 2);
        Provider noArchive = provider(3, 3);
        Provider noBatch = provider(4, 4);
        Provider oversized = provider(5, 5);
        Provider openCircuit = provider(6, 6);
        good1.configureCapabilities(true, false, true, false, 1000, null);
        good2.configureCapabilities(true, false, true, false, 1000, null);
        noArchive.configureCapabilities(false, false, true, false, 1000, null);
        noBatch.configureCapabilities(true, false, false, false, 1000, null);
        oversized.configureCapabilities(true, false, true, false, 10, null);
        openCircuit.configureCapabilities(true, false, true, false, 1000, null);
        List.of(good1, good2, noArchive, noBatch, oversized, openCircuit).forEach(this::healthy);
        circuitBreaker.failure(openCircuit.getId());
        circuitBreaker.failure(openCircuit.getId());
        circuitBreaker.failure(openCircuit.getId());
        RpcRequestDescriptor request = new RpcRequestDescriptor(
                List.of("eth_getBalance"), RpcMethodClass.READ_STABLE, true, true, false, false);

        var plan = service.verificationPlan("ETHEREUM_MAINNET",
                List.of(good1, good2, noArchive, noBatch, oversized, openCircuit), request, 100);

        assertThat(plan.candidates()).extracting(Provider::getId).containsExactly(1L, 2L);
    }

    @Test
    void excludesProvidersWithoutDebugOrWebSocketCapabilities() {
        Provider good1 = provider(1, 1);
        Provider good2 = provider(2, 2);
        Provider incompatible = provider(3, 3);
        good1.configureCapabilities(true, true, true, true, 1000, null);
        good2.configureCapabilities(true, true, true, true, 1000, null);
        incompatible.configureCapabilities(true, false, true, false, 1000, null);
        List.of(good1, good2, incompatible).forEach(this::healthy);
        RpcRequestDescriptor request = new RpcRequestDescriptor(
                List.of("debug_traceTransaction"), RpcMethodClass.EXPENSIVE_READ,
                false, true, true, true);

        var plan = service.verificationPlan(
                "ETHEREUM_MAINNET", List.of(good1, good2, incompatible), request, 100);

        assertThat(plan.candidates()).extracting(Provider::getId).containsExactly(1L, 2L);
    }

    @Test
    void failsClosedForNoConfiguredOrNoCapabilityCompatibleProviders() {
        var empty = service.plan("ETHEREUM_MAINNET", List.of(), read(), 100);
        assertThat(empty.insufficientHealthyProviders()).isTrue();
        assertThat(empty.reason()).isEqualTo("No enabled endpoints");

        Provider tooSmall = provider(1, 1);
        tooSmall.configureCapabilities(false, false, true, false, 10, null);
        var incompatible = service.plan("ETHEREUM_MAINNET", List.of(tooSmall), read(), 100);
        assertThat(incompatible.insufficientHealthyProviders()).isTrue();
        assertThat(incompatible.reason()).contains("capabilities");
    }

    @Test
    void normalPlanUsesOnlyPrimaryWhenFailoverDisabledButVerificationKeepsAll() {
        when(policyRepository.findByNetworkCode("ETHEREUM_MAINNET")).thenReturn(Optional.of(
                new RoutingPolicy("ETHEREUM_MAINNET", "PRIORITY", 3000, 3, false, 2)));
        Provider primary = provider(1, 1);
        Provider secondary = provider(2, 2);
        healthy(primary);
        healthy(secondary);

        var normal = service.plan("ETHEREUM_MAINNET", List.of(primary, secondary), read(), 100);
        var verification = service.verificationPlan(
                "ETHEREUM_MAINNET", List.of(primary, secondary), read(), 100);

        assertThat(normal.candidates()).extracting(Provider::getId).containsExactly(1L);
        assertThat(verification.candidates()).extracting(Provider::getId).containsExactly(1L, 2L);
    }

    @Test
    void rejectsUnsupportedStrategyAndUnsafePolicyLimits() {
        assertThatThrownBy(() -> service.savePolicy("ETHEREUM_MAINNET",
                new RoutingPolicyRequest("ROUND_ROBIN", 3000, 3, true, 2)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.savePolicy("ETHEREUM_MAINNET",
                new RoutingPolicyRequest("PRIORITY", 99, 3, true, 2)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.savePolicy("ETHEREUM_MAINNET",
                new RoutingPolicyRequest("PRIORITY", 3000, 3, true, 1)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.savePolicy("ETHEREUM_MAINNET",
                new RoutingPolicyRequest("PRIORITY", 3000, 3, true, 11)))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void defaultsNullMinimumToTwoAndAcceptsSupportedBoundaryValues() {
        when(policyRepository.save(any(RoutingPolicy.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var defaultMinimum = service.savePolicy("ETHEREUM_MAINNET",
                new RoutingPolicyRequest("PRIORITY", 100, 0, true, null));
        var upperBounds = service.savePolicy("BASE_MAINNET",
                new RoutingPolicyRequest("PRIORITY", 30000, 1000, true, 10));

        assertThat(defaultMinimum.minimumHealthyProviders()).isEqualTo(2);
        assertThat(upperBounds.minimumHealthyProviders()).isEqualTo(10);
    }

    @Test
    void savedPolicyImmediatelyInvalidatesCachedDefault() {
        assertThat(service.policySnapshot("ETHEREUM_MAINNET").getMinimumHealthyProviders()).isEqualTo(2);
        when(policyRepository.save(any(RoutingPolicy.class))).thenAnswer(invocation -> invocation.getArgument(0));
        service.savePolicy("ETHEREUM_MAINNET",
                new RoutingPolicyRequest("PRIORITY", 3000, 3, true, 3));

        assertThat(service.policySnapshot("ETHEREUM_MAINNET").getMinimumHealthyProviders()).isEqualTo(3);
    }

    private RpcRequestDescriptor read() {
        return new RpcRequestDescriptor(List.of("eth_getBalance"), RpcMethodClass.READ_STABLE,
                false, false, false, false);
    }

    private Provider provider(long id, int priority) {
        Provider provider = new Provider("node-" + id, "ETHEREUM_MAINNET", "http://node-" + id, priority);
        provider.setId(id);
        return provider;
    }

    private void healthy(Provider provider) {
        sample(provider, "HEALTHY", 100, 0, 0, Instant.now());
    }

    private void sample(Provider provider, String status, long latency, long lag,
                        long headAge, Instant checkedAt) {
        HealthSample sample = HealthSample.startProbe(
                provider.getId(), provider.getName(), provider.getNetworkCode(), checkedAt);
        sample.setStatus(status);
        sample.setLatencyMs(latency);
        sample.setBlockLag(lag);
        sample.setHeadAgeSeconds(headAge);
        when(healthCheckService.latestSnapshot(provider.getId())).thenReturn(sample);
    }
}
