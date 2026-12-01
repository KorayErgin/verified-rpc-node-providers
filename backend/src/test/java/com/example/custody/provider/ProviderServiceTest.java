package com.example.custody.provider;

import com.example.custody.alert.service.AlertService;
import com.example.custody.chainsync.repository.ChainSyncPolicyRepository;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.provider.dto.ProviderRequest;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.repository.ProviderRepository;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ProviderServiceTest {
    private final ProviderRepository repository = mock(ProviderRepository.class);
    private final AlertService alerts = mock(AlertService.class);
    private final NetworkRpcAdapterRegistry adapters = new NetworkRpcAdapterRegistry(new ObjectMapper());
    private final UtxoSyncPolicyRepository utxoPolicies = mock(UtxoSyncPolicyRepository.class);
    private final ChainSyncPolicyRepository chainPolicies = mock(ChainSyncPolicyRepository.class);
    private ProviderService service;

    @BeforeEach
    void setUp() {
        service = new ProviderService(repository, alerts, adapters, utxoPolicies, chainPolicies);
        lenient().when(utxoPolicies.findAll()).thenReturn(List.of());
        lenient().when(chainPolicies.findAll()).thenReturn(List.of());
        when(repository.save(any(Provider.class))).thenAnswer(invocation -> {
            Provider provider = invocation.getArgument(0);
            if (provider.getId() == null) provider.setId(1L);
            return provider;
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"BITCOIN_MAINNET", "ETHEREUM_MAINNET", "SOLANA_MAINNET"})
    void createRequiresOperatorKeyForCustodyNetworks(String network) {
        assertThatThrownBy(() -> service.create(new ProviderRequest(
                "node-a", network, "http://127.0.0.1:8332", 1)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("operatorKey is required");
        verify(repository, never()).save(any());
    }

    @Test
    void createAllowsMissingOperatorKeyForNonCustodyNetwork() {
        var response = service.create(new ProviderRequest(
                "base-node", "BASE_MAINNET", "http://127.0.0.1:8545", 1));
        assertThat(response.operatorKey()).isNull();
        verify(repository).save(any(Provider.class));
    }

    @Test
    void createPersistsBitcoinProviderWhenOperatorKeyPresent() {
        var response = service.create(new ProviderRequest(
                "btc-node", "BITCOIN_MAINNET", "http://127.0.0.1:8332", 1, "vendor-a"));
        assertThat(response.operatorKey()).isEqualTo("vendor-a");
    }

    @Test
    void setOperatorKeyCannotClearForBitcoin() {
        Provider existing = new Provider("btc-node", "BITCOIN_MAINNET", "http://127.0.0.1:8332", 1);
        existing.setId(9L);
        existing.setOperatorKey("vendor-a");
        when(repository.findById(9L)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.setOperatorKey(9L, "  "))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("operatorKey is required");
        assertThat(existing.getOperatorKey()).isEqualTo("vendor-a");
    }

    @Test
    void setOperatorKeyRejectsCollisionThatDropsSyncBelowThreeOperators() {
        Provider changing = new Provider("btc-a", "BITCOIN_MAINNET", "http://127.0.0.1:8332", 1);
        changing.setId(1L);
        changing.setOperatorKey("vendor-a");
        Provider b = new Provider("btc-b", "BITCOIN_MAINNET", "http://127.0.0.1:8333", 2);
        b.setId(2L);
        b.setOperatorKey("vendor-b");
        Provider c = new Provider("btc-c", "BITCOIN_MAINNET", "http://127.0.0.1:8334", 3);
        c.setId(3L);
        c.setOperatorKey("vendor-c");
        UtxoSyncPolicy policy = new UtxoSyncPolicy(UtxoSyncPolicy.BITCOIN_MAINNET);
        policy.getProviderIds().addAll(Set.of(1L, 2L, 3L));
        when(repository.findById(1L)).thenReturn(Optional.of(changing));
        when(utxoPolicies.findAll()).thenReturn(List.of(policy));
        when(repository.findAllById(Set.of(1L, 2L, 3L))).thenReturn(List.of(changing, b, c));

        assertThatThrownBy(() -> service.setOperatorKey(1L, "vendor-b"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("three independent operators");
        assertThat(changing.getOperatorKey()).isEqualTo("vendor-a");
    }
}
