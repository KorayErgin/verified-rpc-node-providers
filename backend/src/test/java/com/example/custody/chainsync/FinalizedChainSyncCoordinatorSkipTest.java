package com.example.custody.chainsync;

import com.example.custody.chainsync.entity.ChainSyncPolicy;
import com.example.custody.chainsync.entity.ChainSyncState;
import com.example.custody.chainsync.repository.ChainCheckpointObservationRepository;
import com.example.custody.chainsync.repository.ChainSyncPolicyRepository;
import com.example.custody.chainsync.repository.ChainSyncStateRepository;
import com.example.custody.chainsync.service.CheckpointCandidate;
import com.example.custody.chainsync.service.FinalizedChainSyncCoordinator;
import com.example.custody.chainsync.service.FinalizedCheckpointClient;
import com.example.custody.chainsync.service.ChainSyncStore;
import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.repository.HealthSampleRepository;
import com.example.custody.operations.service.OperationalEventService;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.service.ProviderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FinalizedChainSyncCoordinatorSkipTest {
    private final ChainSyncStore store = mock(ChainSyncStore.class);
    private final ChainSyncPolicyRepository policies = mock(ChainSyncPolicyRepository.class);
    private final ChainSyncStateRepository states = mock(ChainSyncStateRepository.class);
    private final ChainCheckpointObservationRepository observations = mock(ChainCheckpointObservationRepository.class);
    private final OperationalEventService events = mock(OperationalEventService.class);
    private final ProviderService providers = mock(ProviderService.class);
    private final HealthSampleRepository health = mock(HealthSampleRepository.class);
    private final FinalizedCheckpointClient client = mock(FinalizedCheckpointClient.class);
    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private FinalizedChainSyncCoordinator coordinator;
    private ChainSyncPolicy policy;
    private ChainSyncState state;

    @BeforeEach
    void setUp() {
        coordinator = new FinalizedChainSyncCoordinator(
                store, policies, states, observations, events, providers, health, client, executor);
        policy = new ChainSyncPolicy(ChainSyncPolicy.SOLANA_MAINNET);
        policy.setEnabled(true);
        policy.setBatchSize(FinalizedChainSyncCoordinator.MAX_CONSECUTIVE_SKIPS + 5);
        policy.setRequiredAgreement(2);
        policy.setStaleAfterMs(60_000);
        policy.getProviderIds().addAll(Set.of(1L, 2L));
        state = new ChainSyncState(ChainSyncPolicy.SOLANA_MAINNET);
        state.setTipHeight(10);
        state.setTipHash("tip-10");
        state.setCursorHeight(10);
        when(store.acquireLease(anyString(), anyString(), any())).thenReturn(true);
        when(states.findByNetworkCode(ChainSyncPolicy.SOLANA_MAINNET)).thenReturn(Optional.of(state));

        List<Provider> nodes = List.of(provider(1, "op-a"), provider(2, "op-b"));
        when(providers.findEnabledByNetwork(ChainSyncPolicy.SOLANA_MAINNET)).thenReturn(nodes);
        for (Provider provider : nodes) {
            HealthSample sample = HealthSample.startProbe(provider.getId(), provider.getName(),
                    provider.getNetworkCode(), Instant.now());
            sample.setStatus("HEALTHY");
            when(health.findTopByProviderIdOrderByCheckedAtDesc(provider.getId()))
                    .thenReturn(Optional.of(sample));
        }
        CheckpointCandidate latest = new CheckpointCandidate(
                10 + FinalizedChainSyncCoordinator.MAX_CONSECUTIVE_SKIPS + 3,
                "tip-target", 10L, "tip-10", 1L, 1L, "{}", "digest-latest");
        when(client.fetchLatest(eq(ChainSyncPolicy.SOLANA_MAINNET), any(Provider.class)))
                .thenReturn(FinalizedCheckpointClient.Fetch.checkpoint(latest));
        when(client.fetchAt(eq(ChainSyncPolicy.SOLANA_MAINNET), any(Provider.class), anyLong()))
                .thenAnswer(invocation -> FinalizedCheckpointClient.Fetch.skipped(invocation.getArgument(2)));
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void failsClosedWhenConsecutiveSolanaSkipsExceedBound() {
        coordinator.syncOnce(policy);

        verify(store, atLeast(FinalizedChainSyncCoordinator.MAX_CONSECUTIVE_SKIPS))
                .skip(eq(ChainSyncPolicy.SOLANA_MAINNET), anyLong(), anyString());
        verify(store).updateStatus(eq(ChainSyncPolicy.SOLANA_MAINNET), anyString(),
                eq("DEGRADED"), eq("SOLANA_SKIP_LIMIT_EXCEEDED"));
        assertThat(FinalizedChainSyncCoordinator.MAX_CONSECUTIVE_SKIPS).isEqualTo(32);
    }

    private Provider provider(long id, String operator) {
        Provider provider = new Provider("node-" + id, ChainSyncPolicy.SOLANA_MAINNET,
                "http://node-" + id, (int) id);
        provider.setId(id);
        provider.setOperatorKey(operator);
        return provider;
    }
}
