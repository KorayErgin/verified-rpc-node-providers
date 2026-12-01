package com.example.custody.utxosync;

import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.repository.ProviderRepository;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.entity.UtxoSyncState;
import com.example.custody.utxosync.repository.UtxoHeaderObservationRepository;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import com.example.custody.utxosync.repository.UtxoSyncStateRepository;
import com.example.custody.utxosync.service.BitcoinHeaderSyncCoordinator;
import com.example.custody.utxosync.service.UtxoSyncAdminService;
import com.example.custody.utxosync.service.UtxoSyncStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UtxoSyncAdminServiceTest {
    private final UtxoSyncStore store = mock(UtxoSyncStore.class);
    private final UtxoSyncPolicyRepository policies = mock(UtxoSyncPolicyRepository.class);
    private final UtxoSyncStateRepository states = mock(UtxoSyncStateRepository.class);
    private final UtxoHeaderObservationRepository observations = mock(UtxoHeaderObservationRepository.class);
    private final ProviderRepository providers = mock(ProviderRepository.class);
    private UtxoSyncAdminService service;
    private UtxoSyncPolicy policy;

    @BeforeEach
    void setUp() {
        service = new UtxoSyncAdminService(store, policies, states, observations, providers);
        policy = new UtxoSyncPolicy(UtxoSyncPolicy.BITCOIN_MAINNET);
        when(store.ensureInitialized(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(policy);
        when(states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_MAINNET))
                .thenReturn(Optional.of(new UtxoSyncState(UtxoSyncPolicy.BITCOIN_MAINNET, 0,
                        UtxoSyncPolicy.GENESIS_HASH, UtxoSyncPolicy.GENESIS_CHAIN_WORK)));
        when(policies.save(any(UtxoSyncPolicy.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void updateSetsRequiredAgreementFromDistinctOperatorCount() {
        List<Provider> selected = List.of(
                provider(1, "vendor-a"),
                provider(2, "vendor-b"),
                provider(3, "vendor-c"),
                provider(4, "vendor-a"));
        when(providers.findAllById(any())).thenReturn(selected);

        var view = service.update(UtxoSyncPolicy.BITCOIN_MAINNET,
                new UtxoSyncAdminService.SyncPolicyRequest(
                        true, 15_000, 25, 6, 60_000, Set.of(1L, 2L, 3L, 4L)));

        // 4 providers but only 3 distinct operatorKeys → majority of 3 is 2
        assertThat(policy.getRequiredAgreement()).isEqualTo(2);
        assertThat(view.requiredAgreement()).isEqualTo(2);
        assertThat(BitcoinHeaderSyncCoordinator.requiredAgreement(3)).isEqualTo(2);
    }

    private Provider provider(long id, String operator) {
        Provider provider = new Provider("p-" + id, UtxoSyncPolicy.BITCOIN_MAINNET,
                "http://p-" + id, (int) id);
        provider.setId(id);
        provider.setOperatorKey(operator);
        return provider;
    }
}
