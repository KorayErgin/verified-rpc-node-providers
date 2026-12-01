package com.example.custody.utxosync;

import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.repository.HealthSampleRepository;
import com.example.custody.network.RpcTransportService;
import com.example.custody.operations.service.OperationalEventService;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.entity.UtxoSyncState;
import com.example.custody.utxosync.repository.UtxoBlockHeaderRepository;
import com.example.custody.utxosync.repository.UtxoHeaderObservationRepository;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import com.example.custody.utxosync.repository.UtxoSyncStateRepository;
import com.example.custody.utxosync.service.BitcoinHeaderSyncCoordinator;
import com.example.custody.utxosync.service.UtxoSyncStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.assertThat;

class BitcoinHeaderSyncCoordinatorTest {
    private final UtxoSyncStore store = mock(UtxoSyncStore.class);
    private final UtxoSyncPolicyRepository policies = mock(UtxoSyncPolicyRepository.class);
    private final UtxoSyncStateRepository states = mock(UtxoSyncStateRepository.class);
    private final UtxoBlockHeaderRepository headers = mock(UtxoBlockHeaderRepository.class);
    private final UtxoHeaderObservationRepository observations = mock(UtxoHeaderObservationRepository.class);
    private final OperationalEventService operationalEvents = mock(OperationalEventService.class);
    private final ProviderService providerService = mock(ProviderService.class);
    private final HealthSampleRepository health = mock(HealthSampleRepository.class);
    private final RpcTransportService transport = mock(RpcTransportService.class);
    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private BitcoinHeaderSyncCoordinator coordinator;
    private UtxoSyncPolicy policy;

    @BeforeEach
    void setUp() throws Exception {
        lenient().when(transport.post(any(Provider.class), anyString())).thenAnswer(invocation ->
                transport.post(((Provider) invocation.getArgument(0)).getRpcUrl(), invocation.getArgument(1)));
        coordinator = new BitcoinHeaderSyncCoordinator(store, policies, states, headers, observations, operationalEvents,
                providerService, health, transport, new ObjectMapper(), executor);
        policy = new UtxoSyncPolicy(UtxoSyncPolicy.BITCOIN_MAINNET);
        policy.setEnabled(true);
        policy.setRequiredAgreement(2);
        policy.setProviderIds(Set.of(1L, 2L, 3L));
        policy.setBatchSize(1);
        UtxoSyncState state = new UtxoSyncState(UtxoSyncPolicy.BITCOIN_MAINNET, 0,
                UtxoSyncPolicy.GENESIS_HASH, UtxoSyncPolicy.GENESIS_CHAIN_WORK);
        when(store.acquireLease(anyString(), anyString(), any())).thenReturn(true);
        when(states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(Optional.of(state));

        List<Provider> providers = List.of(provider(1), provider(2), provider(3));
        when(providerService.findEnabledByNetwork(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(providers);
        for (Provider provider : providers) {
            HealthSample sample = HealthSample.startProbe(provider.getId(), provider.getName(),
                    provider.getNetworkCode(), Instant.now());
            sample.setStatus("HEALTHY");
            when(health.findTopByProviderIdOrderByCheckedAtDesc(provider.getId())).thenReturn(Optional.of(sample));
        }
        when(transport.post(anyString(), contains("\"method\":\"getblockcount\"")))
                .thenReturn("{\"result\":1}");
        when(transport.post(eq("http://provider-1"), contains("\"method\":\"getblockhash\"")))
                .thenReturn("{\"result\":\"agreed-hash\"}");
        when(transport.post(eq("http://provider-2"), contains("\"method\":\"getblockhash\"")))
                .thenReturn("{\"result\":\"agreed-hash\"}");
        when(transport.post(eq("http://provider-3"), contains("\"method\":\"getblockhash\"")))
                .thenReturn("{\"result\":\"other-hash\"}");
        when(transport.post(anyString(), contains("\"method\":\"getblockheader\"")))
                .thenReturn("{\"result\":\"same-raw-header\"}");
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void advancesWithTwoOfThreeHashAndRawHeaderAgreement() {
        coordinator.syncOnce(policy);

        verify(store).accept(eq(UtxoSyncPolicy.BITCOIN_MAINNET), eq(1L), eq("agreed-hash"),
                eq("same-raw-header"), eq(2), anyString());
        verify(store).updateStatus(eq(UtxoSyncPolicy.BITCOIN_MAINNET), anyString(), eq("SYNCING"), isNull());
    }

    @Test
    void excludesProvidersWithBlankOperatorKey() throws Exception {
        Provider blank = provider(3);
        blank.setOperatorKey(null);
        when(providerService.findEnabledByNetwork(UtxoSyncPolicy.BITCOIN_MAINNET))
                .thenReturn(List.of(provider(1), provider(2), blank));

        coordinator.syncOnce(policy);

        verify(store).accept(eq(UtxoSyncPolicy.BITCOIN_MAINNET), eq(1L), eq("agreed-hash"),
                eq("same-raw-header"), eq(2), anyString());
        verify(transport, never()).post(eq("http://provider-3"), anyString());
    }

    @Test
    void onePerOperatorCollapsesDuplicateKeys() throws Exception {
        Provider first = provider(1);
        first.setOperatorKey("vendor-a");
        Provider duplicate = provider(2);
        duplicate.setOperatorKey("VENDOR-A");
        Provider other = provider(3);
        other.setOperatorKey("vendor-b");
        when(providerService.findEnabledByNetwork(UtxoSyncPolicy.BITCOIN_MAINNET))
                .thenReturn(List.of(first, duplicate, other));
        when(transport.post(eq("http://provider-1"), contains("\"method\":\"getblockhash\"")))
                .thenReturn("{\"result\":\"agreed-hash\"}");
        when(transport.post(eq("http://provider-3"), contains("\"method\":\"getblockhash\"")))
                .thenReturn("{\"result\":\"agreed-hash\"}");

        coordinator.syncOnce(policy);

        verify(store).accept(eq(UtxoSyncPolicy.BITCOIN_MAINNET), eq(1L), eq("agreed-hash"),
                eq("same-raw-header"), eq(2), anyString());
        verify(transport, never()).post(eq("http://provider-2"), anyString());
    }

    @Test
    void failsClosedWhenNoHashReachesQuorum() throws Exception {
        when(transport.post(eq("http://provider-2"), contains("\"method\":\"getblockhash\"")))
                .thenReturn("{\"result\":\"second-hash\"}");

        coordinator.syncOnce(policy);

        verify(store, never()).accept(anyString(), anyLong(), anyString(), anyString(), anyInt(), anyString());
        verify(store).updateStatus(eq(UtxoSyncPolicy.BITCOIN_MAINNET), anyString(),
                eq("DEGRADED"), eq("BLOCK_HASH_DISAGREEMENT"));
    }

    @Test
    void oneActiveProviderCannotAdvance() {
        Provider only = providerService.findEnabledByNetwork(UtxoSyncPolicy.BITCOIN_MAINNET).get(0);
        policy.setProviderIds(Set.of(only.getId()));
        when(providerService.findEnabledByNetwork(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(List.of(only));

        coordinator.syncOnce(policy);

        verify(store).recordQuorumContext(eq(UtxoSyncPolicy.BITCOIN_MAINNET), anyString(), eq(1), eq(2));
        verify(store, never()).accept(anyString(), anyLong(), anyString(), anyString(), anyInt(), anyString());
        verify(store).updateStatus(eq(UtxoSyncPolicy.BITCOIN_MAINNET), anyString(),
                eq("DEGRADED"), eq("INSUFFICIENT_HEALTHY_PROVIDERS"));
    }

    @Test
    void twoActiveProvidersRequireTwoOfTwo() throws Exception {
        List<Provider> two = providerService.findEnabledByNetwork(UtxoSyncPolicy.BITCOIN_MAINNET).subList(0, 2);
        policy.setProviderIds(Set.of(two.get(0).getId(), two.get(1).getId()));
        when(providerService.findEnabledByNetwork(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(two);
        when(transport.post(eq("http://provider-2"), contains("\"method\":\"getblockhash\"")))
                .thenReturn("{\"result\":\"different-hash\"}");

        coordinator.syncOnce(policy);

        verify(store).recordQuorumContext(eq(UtxoSyncPolicy.BITCOIN_MAINNET), anyString(), eq(2), eq(2));
        verify(store, never()).accept(anyString(), anyLong(), anyString(), anyString(), anyInt(), anyString());
    }

    @Test
    void thresholdRequiresStrictMajority() {
        assertThat(BitcoinHeaderSyncCoordinator.requiredAgreement(1)).isEqualTo(2);
        assertThat(BitcoinHeaderSyncCoordinator.requiredAgreement(2)).isEqualTo(2);
        assertThat(BitcoinHeaderSyncCoordinator.requiredAgreement(3)).isEqualTo(2);
        assertThat(BitcoinHeaderSyncCoordinator.requiredAgreement(4)).isEqualTo(3);
        assertThat(BitcoinHeaderSyncCoordinator.requiredAgreement(5)).isEqualTo(3);
    }

    private Provider provider(long id) {
        Provider provider = new Provider("provider-" + id, UtxoSyncPolicy.BITCOIN_MAINNET,
                "http://provider-" + id, (int) id);
        provider.setId(id);
        provider.setOperatorKey("operator-" + id);
        return provider;
    }
}
