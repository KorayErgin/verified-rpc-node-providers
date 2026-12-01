package com.example.custody.utxosync;

import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.repository.UtxoBlockHeaderRepository;
import com.example.custody.utxosync.repository.UtxoSyncStateRepository;
import com.example.custody.utxosync.service.UtxoSyncStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.task.scheduling.enabled=false")
@Transactional
class UtxoSyncContextTest {
    @Autowired UtxoSyncStore store;
    @Autowired UtxoSyncStateRepository states;
    @Autowired UtxoBlockHeaderRepository headers;

    @Test
    void migrationAndBootstrapCreateCanonicalGenesisCheckpoint() {
        store.ensureInitialized();

        var state = states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_MAINNET).orElseThrow();
        var genesis = headers.findByNetworkCodeAndBlockHeightAndCanonicalTrue(
                UtxoSyncPolicy.BITCOIN_MAINNET, 0).orElseThrow();
        assertThat(state.getTipHash()).isEqualTo(UtxoSyncPolicy.GENESIS_HASH);
        assertThat(genesis.getBlockHash()).isEqualTo(UtxoSyncPolicy.GENESIS_HASH);
        assertThat(genesis.isCanonical()).isTrue();

        store.ensureInitialized(UtxoSyncPolicy.BITCOIN_TESTNET3);
        var testnetState = states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_TESTNET3).orElseThrow();
        var testnetGenesis = headers.findByNetworkCodeAndBlockHeightAndCanonicalTrue(
                UtxoSyncPolicy.BITCOIN_TESTNET3, 0).orElseThrow();
        assertThat(testnetState.getTipHash()).isEqualTo(UtxoSyncPolicy.TESTNET3_GENESIS_HASH);
        assertThat(testnetGenesis.getBlockHash()).isEqualTo(UtxoSyncPolicy.TESTNET3_GENESIS_HASH);

        store.ensureInitialized(UtxoSyncPolicy.BITCOIN_TESTNET4);
        var testnet4State = states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_TESTNET4).orElseThrow();
        var testnet4Genesis = headers.findByNetworkCodeAndBlockHeightAndCanonicalTrue(
                UtxoSyncPolicy.BITCOIN_TESTNET4, 0).orElseThrow();
        assertThat(testnet4State.getTipHash()).isEqualTo(UtxoSyncPolicy.TESTNET4_GENESIS_HASH);
        assertThat(testnet4Genesis.getBlockHash()).isEqualTo(UtxoSyncPolicy.TESTNET4_GENESIS_HASH);
    }
}
