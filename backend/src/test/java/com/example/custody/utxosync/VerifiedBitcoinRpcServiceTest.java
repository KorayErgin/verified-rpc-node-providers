package com.example.custody.utxosync;

import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.entity.UtxoSyncState;
import com.example.custody.utxosync.repository.UtxoBlockHeaderRepository;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import com.example.custody.utxosync.repository.UtxoSyncStateRepository;
import com.example.custody.utxosync.service.UtxoSyncStore;
import com.example.custody.utxosync.service.VerifiedBitcoinRpcService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VerifiedBitcoinRpcServiceTest {
    private final UtxoSyncStore store = mock(UtxoSyncStore.class);
    private final UtxoSyncPolicyRepository policies = mock(UtxoSyncPolicyRepository.class);
    private final UtxoSyncStateRepository states = mock(UtxoSyncStateRepository.class);
    private final UtxoBlockHeaderRepository headers = mock(UtxoBlockHeaderRepository.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final VerifiedBitcoinRpcService service =
            new VerifiedBitcoinRpcService(store, policies, states, headers, objectMapper);
    private UtxoSyncPolicy policy;
    private UtxoSyncState state;

    @BeforeEach
    void setUp() {
        policy = new UtxoSyncPolicy(UtxoSyncPolicy.BITCOIN_MAINNET);
        policy.setEnabled(true);
        policy.setRequiredAgreement(2);
        policy.setProviderIds(Set.of(1L, 2L, 3L));
        state = new UtxoSyncState(UtxoSyncPolicy.BITCOIN_MAINNET, 100,
                "00".repeat(32), "1000");
        state.setLastQuorumAt(Instant.now());
        when(policies.findByNetworkCode(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(Optional.of(policy));
        when(states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(Optional.of(state));
    }

    @Test
    void servesOnlyPersistedVerifiedTipAndPreservesRequestId() throws Exception {
        var output = service.execute(UtxoSyncPolicy.BITCOIN_MAINNET,
                "{\"jsonrpc\":\"2.0\",\"id\":\"custody-7\",\"method\":\"getblockcount\",\"params\":[]}");

        JsonNode response = objectMapper.readTree(output.body());
        assertThat(response.path("id").asText()).isEqualTo("custody-7");
        assertThat(response.path("result").asLong()).isEqualTo(100);
        assertThat(response.path("error").isNull()).isTrue();
    }

    @Test
    void failsClosedWhenTipIsStale() throws Exception {
        state.setLastQuorumAt(Instant.now().minusSeconds(120));

        var output = service.execute(UtxoSyncPolicy.BITCOIN_MAINNET,
                "{\"id\":4,\"method\":\"getbestblockhash\",\"params\":[]}");

        JsonNode response = objectMapper.readTree(output.body());
        assertThat(response.path("result").isNull()).isTrue();
        assertThat(response.path("error").path("code").asInt()).isEqualTo(-32002);
    }

    @Test
    void rejectsMethodsThatRequireUnstoredBlockOrUtxoData() throws Exception {
        var output = service.execute(UtxoSyncPolicy.BITCOIN_MAINNET,
                "{\"id\":5,\"method\":\"getblock\",\"params\":[\"hash\"]}");

        JsonNode response = objectMapper.readTree(output.body());
        assertThat(response.path("error").path("code").asInt()).isEqualTo(-32601);
    }
}
