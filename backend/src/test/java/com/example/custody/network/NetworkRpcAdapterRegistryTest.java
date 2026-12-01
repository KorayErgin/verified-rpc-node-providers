package com.example.custody.network;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NetworkRpcAdapterRegistryTest {
    private final NetworkRpcAdapterRegistry registry = new NetworkRpcAdapterRegistry(new ObjectMapper());

    @Test
    void classifiesReadsBroadcastsAndNodeAdministration() {
        assertThat(registry.classify("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_getBalance\",\"params\":[]}").methodClass())
                .isEqualTo(RpcMethodClass.READ_STABLE);
        assertThat(registry.classify("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_sendRawTransaction\",\"params\":[\"0x01\"]}").methodClass())
                .isEqualTo(RpcMethodClass.BROADCAST);
        assertThat(registry.classify("POLKADOT_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"system_addReservedPeer\",\"params\":[]}").methodClass())
                .isEqualTo(RpcMethodClass.NODE_ADMIN);
    }

    @Test
    void acceptsHomogeneousReadBatchAndRejectsMixedBatch() {
        RpcRequestDescriptor descriptor = registry.classify("ETHEREUM_MAINNET", """
                [
                  {"jsonrpc":"2.0","id":1,"method":"eth_getBalance","params":[]},
                  {"jsonrpc":"2.0","id":2,"method":"eth_getCode","params":[]}
                ]
                """);
        assertThat(descriptor.batch()).isTrue();
        assertThat(descriptor.methodClass()).isEqualTo(RpcMethodClass.READ_STABLE);

        assertThatThrownBy(() -> registry.classify("ETHEREUM_MAINNET", """
                [
                  {"jsonrpc":"2.0","id":1,"method":"eth_getBalance","params":[]},
                  {"jsonrpc":"2.0","id":2,"method":"eth_sendRawTransaction","params":["0x01"]}
                ]
                """)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Mixed RPC method classes");
    }

    @Test
    void rejectsMalformedScalarEmptyBatchAndMissingMethodPayloads() {
        assertThatThrownBy(() -> registry.classify("ETHEREUM_MAINNET", "not-json"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid JSON-RPC payload");
        assertThatThrownBy(() -> registry.classify("ETHEREUM_MAINNET", "\"scalar\""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("object or array");
        assertThatThrownBy(() -> registry.classify("ETHEREUM_MAINNET", "[]"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot be empty");
        assertThatThrownBy(() -> registry.classify("ETHEREUM_MAINNET", "{\"jsonrpc\":\"2.0\"}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("contain a method");
    }

    @Test
    void classifiesEveryBusinessRiskClassAndCapabilityFlag() {
        assertThat(methodClass("ETHEREUM_MAINNET", "eth_blockNumber")).isEqualTo(RpcMethodClass.READ_VOLATILE);
        assertThat(methodClass("ETHEREUM_MAINNET", "eth_getLogs")).isEqualTo(RpcMethodClass.EXPENSIVE_READ);
        assertThat(methodClass("ETHEREUM_MAINNET", "eth_subscribe")).isEqualTo(RpcMethodClass.SUBSCRIPTION);
        assertThat(methodClass("ETHEREUM_MAINNET", "personal_unlockAccount")).isEqualTo(RpcMethodClass.NODE_ADMIN);
        assertThat(methodClass("ETHEREUM_MAINNET", "unknown_method")).isEqualTo(RpcMethodClass.UNSUPPORTED);

        RpcRequestDescriptor debug = registry.classify("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"debug_traceTransaction\",\"params\":[]}");
        assertThat(debug.requiresDebug()).isTrue();
        assertThat(debug.requiresArchive()).isTrue();
        assertThat(debug.methodClass()).isEqualTo(RpcMethodClass.EXPENSIVE_READ);

        RpcRequestDescriptor proof = registry.classify("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_getProof\",\"params\":[]}");
        assertThat(proof.requiresArchive()).isTrue();
        assertThat(proof.requiresDebug()).isFalse();
        assertThat(registry.classify("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_getLogs\",\"params\":[]}")
                .requiresArchive()).isTrue();
        assertThat(registry.classify("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_subscribe\",\"params\":[]}")
                .requiresWebSocket()).isTrue();
    }

    @Test
    void classifiesRepresentativeMethodsAcrossSupportedChainFamilies() {
        assertThat(methodClass("BITCOIN_MAINNET", "sendrawtransaction")).isEqualTo(RpcMethodClass.BROADCAST);
        assertThat(methodClass("BITCOIN_TESTNET3", "sendrawtransaction")).isEqualTo(RpcMethodClass.BROADCAST);
        assertThat(methodClass("BITCOIN_TESTNET4", "sendrawtransaction")).isEqualTo(RpcMethodClass.BROADCAST);
        assertThat(methodClass("BITCOIN_MAINNET", "getblockcount")).isEqualTo(RpcMethodClass.READ_VOLATILE);
        assertThat(registry.canonicalIdentity("BITCOIN_TESTNET3"))
                .isEqualTo("000000000933ea01ad0ee984209779baaec3ced90fa3f408719526f8d77f4943");
        assertThat(registry.canonicalIdentity("BITCOIN_TESTNET4"))
                .isEqualTo("00000000da84f2bafbbc53dee25a72ae507ff4914b867c565be350b0da8bf043");
        assertThat(methodClass("SOLANA_MAINNET", "getProgramAccounts")).isEqualTo(RpcMethodClass.EXPENSIVE_READ);
        assertThat(methodClass("SOLANA_MAINNET", "accountSubscribe")).isEqualTo(RpcMethodClass.SUBSCRIPTION);
        assertThat(methodClass("XRPL_MAINNET", "submit")).isEqualTo(RpcMethodClass.BROADCAST);
        assertThat(methodClass("POLKADOT_MAINNET", "author_submitExtrinsic")).isEqualTo(RpcMethodClass.BROADCAST);
        assertThat(methodClass("CARDANO_MAINNET", "queryNetwork/blockHeight")).isEqualTo(RpcMethodClass.READ_VOLATILE);
    }

    @Test
    void identifiesAndExtractsChainSpecificHeightQuorumValues() throws Exception {
        RpcRequestDescriptor evm = registry.classify("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_blockNumber\",\"params\":[]}");
        assertThat(registry.usesHeightQuorum("ETHEREUM_MAINNET", evm)).isTrue();
        assertThat(registry.extractVerificationHeight("ETHEREUM_MAINNET",
                new ObjectMapper().readTree("{\"result\":\"0x64\"}"))).isEqualTo(100);

        RpcRequestDescriptor stable = registry.classify("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_chainId\",\"params\":[]}");
        assertThat(registry.usesHeightQuorum("ETHEREUM_MAINNET", stable)).isFalse();
        assertThat(registry.extractVerificationHeight("XRPL_MAINNET",
                new ObjectMapper().readTree("{\"result\":{\"ledger_index\":123}}"))).isEqualTo(123);
        assertThat(registry.extractVerificationHeight("POLKADOT_MAINNET",
                new ObjectMapper().readTree("{\"result\":{\"number\":\"0x7b\"}}"))).isEqualTo(123);
        assertThat(registry.extractVerificationHeight("CARDANO_MAINNET",
                new ObjectMapper().readTree("{\"result\":{\"blockHeight\":123}}"))).isEqualTo(123);
    }

    @Test
    void exposesCompleteCanonicalSolanaGenesisIdentity() {
        assertThat(registry.canonicalIdentity("SOLANA_MAINNET"))
                .isEqualTo("5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d");
        assertThat(registry.canonicalIdentity("SOLANA_DEVNET"))
                .isEqualTo("EtWTRABZaYq6iMfeYKouRu166VU2xqa1");
        assertThat(registry.canonicalIdentity("ETHEREUM_SEPOLIA")).isEqualTo("0xaa36a7");
        assertThat(registry.canonicalIdentity("ETHEREUM_HOODI")).isEqualTo("0x88bb0");
        assertThat(registry.supports("ETHEREUM_SEPOLIA")).isTrue();
        assertThat(registry.supports("ETHEREUM_HOODI")).isTrue();
        assertThat(registry.supports("SOLANA_DEVNET")).isTrue();
    }

    private RpcMethodClass methodClass(String network, String method) {
        return registry.classify(network,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":[]}")
                .methodClass();
    }
}
