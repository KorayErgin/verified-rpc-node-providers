package com.example.custody.verification;

import com.example.custody.chainsync.service.VerifiedChainRpcService;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcMethodClass;
import com.example.custody.operations.service.OperationalEventService;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.entity.UtxoSyncState;
import com.example.custody.utxosync.service.VerifiedBitcoinRpcService;
import com.example.custody.verification.binding.VerifiedResultBindingService;
import com.example.custody.verification.dto.VerificationResponse;
import com.example.custody.verification.service.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TransparentVerifiedRpcServiceTest {
    private final NetworkRpcAdapterRegistry adapters = new NetworkRpcAdapterRegistry(new ObjectMapper());
    private final VerifiedBitcoinRpcService bitcoinRpc = mock(VerifiedBitcoinRpcService.class);
    private final VerifiedChainRpcService chainRpc = mock(VerifiedChainRpcService.class);
    private final VerificationService verificationService = mock(VerificationService.class);
    private final VerificationAuditService auditService = mock(VerificationAuditService.class);
    private final SyncVerificationSupport syncSupport = mock(SyncVerificationSupport.class);
    private final VerifiedReadPinService pinService = new VerifiedReadPinService(new ObjectMapper());
    private final VerifiedResultBindingService bindingService = mock(VerifiedResultBindingService.class);
    private final OperationalEventService operationalEvents = mock(OperationalEventService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private TransparentVerifiedRpcService service;

    @BeforeEach
    void setUp() {
        service = new TransparentVerifiedRpcService(
                adapters, bitcoinRpc, Optional.of(chainRpc), verificationService, auditService,
                syncSupport, pinService, bindingService, operationalEvents, objectMapper);
        lenient().when(bindingService.bind(anyString(), any(), any(), any(), any(), anyString(), any()))
                .thenAnswer(invocation -> invocation.getArgument(2));
    }

    @Test
    void rejectsNetworksOutsideSyncAllowlist() {
        when(syncSupport.syncNetwork("BASE_MAINNET")).thenReturn(false);
        var output = service.execute("BASE_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_blockNumber\",\"params\":[]}",
                "custody", "corr-deny", null);
        assertThat(output.mode()).isEqualTo("rejected");
        assertThat(output.body()).contains("VERIFIED_RPC_NETWORK_NOT_SUPPORTED");
        verifyNoInteractions(verificationService, bitcoinRpc, chainRpc);
    }

    @Test
    void servesCanonicalBitcoinTipWithoutUpstreamVerify() throws Exception {
        UtxoSyncState state = new UtxoSyncState(UtxoSyncPolicy.BITCOIN_MAINNET, 100, "aa".repeat(32), "1");
        state.setLastQuorumAt(Instant.now());
        state.setRequiredAgreement(2);
        state.setActiveProviderCount(3);
        when(syncSupport.context(UtxoSyncPolicy.BITCOIN_MAINNET))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, false, true));
        when(syncSupport.syncNetwork(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(true);
        when(syncSupport.tip(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(Optional.of(tip(
                UtxoSyncPolicy.BITCOIN_MAINNET, 100, "aa".repeat(32), false)));
        when(bitcoinRpc.execute(eq(UtxoSyncPolicy.BITCOIN_MAINNET), anyString()))
                .thenReturn(new VerifiedBitcoinRpcService.RpcOutput(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":100,\"error\":null}", state, null));

        var output = service.execute(UtxoSyncPolicy.BITCOIN_MAINNET,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getblockcount\",\"params\":[]}",
                "custody", "corr-1", null);

        assertThat(output.mode()).isEqualTo("canonical-store");
        assertThat(output.body()).contains("\"result\":100");
        verifyNoInteractions(verificationService);
    }

    @Test
    void verifiesCustomReadAndReturnsRawJsonRpcResult() throws Exception {
        when(syncSupport.context(UtxoSyncPolicy.BITCOIN_MAINNET))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, false, true));
        when(syncSupport.syncNetwork(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(true);
        when(syncSupport.tip(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(Optional.of(tip(
                UtxoSyncPolicy.BITCOIN_MAINNET, 100, "aa".repeat(32), false)));
        when(verificationService.verify(eq(UtxoSyncPolicy.BITCOIN_MAINNET), anyString(), any(),
                eq("corr-2"), isNull(), any(VerificationContext.class)))
                .thenReturn(new VerificationResponse("corr-2", UtxoSyncPolicy.BITCOIN_MAINNET,
                        "getrawtransaction", RpcMethodClass.READ_STABLE.name(), "VERIFIED",
                        2, 3, 3, 2, TextNode.valueOf("010203"), List.of()));

        var output = service.execute(UtxoSyncPolicy.BITCOIN_MAINNET,
                "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"getrawtransaction\",\"params\":[\"txid\"]}",
                "custody", "corr-2", null);

        assertThat(output.mode()).isEqualTo("request-time-quorum");
        assertThat(objectMapper.readTree(output.body()).path("result").asText()).isEqualTo("010203");
        verify(bindingService).bind(eq(UtxoSyncPolicy.BITCOIN_MAINNET), any(), any(), any(), any(), anyString(), any());
    }

    @Test
    void pinsEthereumLatestToVerifiedTipBeforeVerify() throws Exception {
        when(syncSupport.context("ETHEREUM_MAINNET"))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, true, true));
        when(syncSupport.syncNetwork("ETHEREUM_MAINNET")).thenReturn(true);
        when(syncSupport.tip("ETHEREUM_MAINNET")).thenReturn(Optional.of(tip(
                "ETHEREUM_MAINNET", 100, "0xabc", true)));
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), payload.capture(), any(),
                anyString(), isNull(), any(VerificationContext.class)))
                .thenReturn(new VerificationResponse("r", "ETHEREUM_MAINNET", "eth_getBalance",
                        RpcMethodClass.READ_STABLE.name(), "VERIFIED", 3, 3, 3, 3,
                        TextNode.valueOf("0x01"), List.of()));

        service.execute("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_getBalance\",\"params\":[\"0xabc\",\"latest\"]}",
                "custody", "corr-eth", null);

        JsonNode rewritten = objectMapper.readTree(payload.getValue());
        assertThat(rewritten.path("params").get(1).asText()).isEqualTo("0x64");
    }

    @Test
    void rejectsUnboundEthCallOnVerifiedRpc() throws Exception {
        when(syncSupport.context("ETHEREUM_MAINNET"))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, true, true));
        when(syncSupport.syncNetwork("ETHEREUM_MAINNET")).thenReturn(true);
        when(syncSupport.tip("ETHEREUM_MAINNET")).thenReturn(Optional.of(tip(
                "ETHEREUM_MAINNET", 100, "0xabc", true)));

        var output = service.execute("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_call\",\"params\":[{},\"latest\"]}",
                "custody", "corr-eth", null);

        assertThat(objectMapper.readTree(output.body()).path("error").path("code").asInt()).isEqualTo(-32031);
        verifyNoInteractions(verificationService);
    }

    @Test
    void rejectsConfirmationSensitiveReadWhenTipIsStale() throws Exception {
        when(syncSupport.context(UtxoSyncPolicy.BITCOIN_MAINNET))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, false, true));
        when(syncSupport.syncNetwork(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(true);
        when(syncSupport.tip(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(Optional.of(
                new VerifiedTipSnapshot(UtxoSyncPolicy.BITCOIN_MAINNET, 100, "aa".repeat(32),
                        Instant.now().minusSeconds(600), 60_000, 3, 2, false, null)));

        var output = service.execute(UtxoSyncPolicy.BITCOIN_MAINNET,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getrawtransaction\",\"params\":[\"txid\"]}",
                "custody", null, null);

        assertThat(objectMapper.readTree(output.body()).path("error").path("code").asInt()).isEqualTo(-32002);
        verifyNoInteractions(verificationService);
    }

    @Test
    void processesBatchItemsIndependently() throws Exception {
        when(syncSupport.context(UtxoSyncPolicy.BITCOIN_MAINNET))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, false, true));
        when(syncSupport.syncNetwork(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(true);
        when(syncSupport.tip(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(Optional.of(tip(
                UtxoSyncPolicy.BITCOIN_MAINNET, 100, "aa".repeat(32), false)));
        UtxoSyncState state = new UtxoSyncState(UtxoSyncPolicy.BITCOIN_MAINNET, 100, "aa".repeat(32), "1");
        state.setLastQuorumAt(Instant.now());
        state.setRequiredAgreement(2);
        state.setActiveProviderCount(3);
        when(bitcoinRpc.execute(eq(UtxoSyncPolicy.BITCOIN_MAINNET), contains("getblockcount")))
                .thenReturn(new VerifiedBitcoinRpcService.RpcOutput(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":100,\"error\":null}", state, null));
        when(verificationService.verify(eq(UtxoSyncPolicy.BITCOIN_MAINNET), contains("getblock"),
                any(), anyString(), isNull(), any(VerificationContext.class)))
                .thenReturn(new VerificationResponse("r", UtxoSyncPolicy.BITCOIN_MAINNET,
                        "getblock", RpcMethodClass.READ_STABLE.name(), "VERIFIED",
                        2, 3, 3, 2, TextNode.valueOf("deadbeef"), List.of()));

        var output = service.execute(UtxoSyncPolicy.BITCOIN_MAINNET,
                "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getblockcount\",\"params\":[]},"
                        + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"getblock\",\"params\":[\"hash\"]}]",
                "custody", "batch-1", null);

        JsonNode batch = objectMapper.readTree(output.body());
        assertThat(batch.isArray()).isTrue();
        assertThat(batch.get(0).path("result").asLong()).isEqualTo(100);
        assertThat(batch.get(1).path("result").asText()).isEqualTo("deadbeef");
        assertThat(output.mode()).isEqualTo("request-time-quorum");
    }

    @Test
    void bitcoinStoreMissDoesNotFallThroughToUnboundQuorum() throws Exception {
        when(syncSupport.syncNetwork(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(true);
        when(syncSupport.context(UtxoSyncPolicy.BITCOIN_MAINNET))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, false, true));
        when(syncSupport.tip(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(Optional.of(tip(
                UtxoSyncPolicy.BITCOIN_MAINNET, 100, "aa".repeat(32), false)));
        when(bitcoinRpc.execute(eq(UtxoSyncPolicy.BITCOIN_MAINNET), contains("getblockhash")))
                .thenReturn(new VerifiedBitcoinRpcService.RpcOutput(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":null,\"error\":{\"code\":-8,\"message\":\"Block height is not synchronized\"}}",
                        null, null));

        var output = service.execute(UtxoSyncPolicy.BITCOIN_MAINNET,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getblockhash\",\"params\":[999]}",
                "custody", "corr-store", null);

        assertThat(output.mode()).isEqualTo("canonical-store");
        assertThat(objectMapper.readTree(output.body()).path("error").path("code").asInt()).isEqualTo(-8);
        verifyNoInteractions(verificationService);
    }

    @Test
    void bitcoinHeaderStoreMissDoesNotFallThrough() throws Exception {
        when(syncSupport.syncNetwork(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(true);
        when(syncSupport.context(UtxoSyncPolicy.BITCOIN_MAINNET))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, false, true));
        when(syncSupport.tip(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(Optional.of(tip(
                UtxoSyncPolicy.BITCOIN_MAINNET, 100, "aa".repeat(32), false)));
        when(bitcoinRpc.execute(eq(UtxoSyncPolicy.BITCOIN_MAINNET), contains("getblockheader")))
                .thenReturn(new VerifiedBitcoinRpcService.RpcOutput(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":null,\"error\":{\"code\":-5,\"message\":\"Block header not found in canonical store\"}}",
                        null, null));

        var output = service.execute(UtxoSyncPolicy.BITCOIN_MAINNET,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getblockheader\",\"params\":[\"" + "ff".repeat(32) + "\"]}",
                "custody", "corr-header", null);

        assertThat(output.mode()).isEqualTo("canonical-store");
        assertThat(objectMapper.readTree(output.body()).path("error").path("code").asInt()).isEqualTo(-5);
        verifyNoInteractions(verificationService);
    }

    @Test
    void solanaStoreMissDoesNotFallThroughToUnboundQuorum() throws Exception {
        when(syncSupport.syncNetwork("SOLANA_MAINNET")).thenReturn(true);
        when(syncSupport.context("SOLANA_MAINNET"))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, true, true));
        when(syncSupport.tip("SOLANA_MAINNET")).thenReturn(Optional.of(tip(
                "SOLANA_MAINNET", 100, "slot-hash", true)));
        when(chainRpc.execute(eq("SOLANA_MAINNET"), contains("getBlockHeight")))
                .thenReturn(new VerifiedChainRpcService.RpcOutput(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":null,\"error\":{\"code\":-32004,\"message\":\"Verified block height is unavailable\"}}",
                        null, null));

        var output = service.execute("SOLANA_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getBlockHeight\",\"params\":[]}",
                "custody", "corr-sol-store", null);

        assertThat(output.mode()).isEqualTo("canonical-store");
        assertThat(objectMapper.readTree(output.body()).path("error").path("code").asInt()).isEqualTo(-32004);
        verifyNoInteractions(verificationService);
    }

    @Test
    void rejectsBroadcastWithJsonRpcError() throws Exception {
        when(syncSupport.syncNetwork("ETHEREUM_MAINNET")).thenReturn(true);
        var output = service.execute("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"eth_sendRawTransaction\",\"params\":[\"0x\"]}",
                "custody", null, null);

        assertThat(output.mode()).isEqualTo("rejected");
        assertThat(objectMapper.readTree(output.body()).path("error").path("code").asInt()).isEqualTo(-32010);
        verifyNoInteractions(verificationService, chainRpc);
    }

    @Test
    void failsClosedOnProviderDisagreement() throws Exception {
        when(syncSupport.context("ETHEREUM_MAINNET"))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, true, true));
        when(syncSupport.syncNetwork("ETHEREUM_MAINNET")).thenReturn(true);
        when(syncSupport.tip("ETHEREUM_MAINNET")).thenReturn(Optional.of(tip(
                "ETHEREUM_MAINNET", 100, "0xabc", true)));
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), anyString(), any(),
                anyString(), isNull(), any(VerificationContext.class)))
                .thenReturn(new VerificationResponse("req", "ETHEREUM_MAINNET",
                        "eth_getBalance", RpcMethodClass.READ_STABLE.name(), "DISAGREEMENT",
                        3, 3, 3, 1, null, List.of()));

        var output = service.execute("ETHEREUM_MAINNET",
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"eth_getBalance\",\"params\":[\"0xabc\",\"0x64\"]}",
                "custody", null, null);

        assertThat(objectMapper.readTree(output.body()).path("error").path("code").asInt()).isEqualTo(-32005);
    }

    @Test
    void returnsBindingFailureWhenFakeDataFailsCanonicalBind() throws Exception {
        when(syncSupport.context(UtxoSyncPolicy.BITCOIN_MAINNET))
                .thenReturn(new VerificationContext(Set.of(1L, 2L, 3L), null, false, true));
        when(syncSupport.syncNetwork(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(true);
        when(syncSupport.tip(UtxoSyncPolicy.BITCOIN_MAINNET)).thenReturn(Optional.of(tip(
                UtxoSyncPolicy.BITCOIN_MAINNET, 100, "aa".repeat(32), false)));
        when(verificationService.verify(eq(UtxoSyncPolicy.BITCOIN_MAINNET), anyString(), any(),
                anyString(), isNull(), any(VerificationContext.class)))
                .thenReturn(new VerificationResponse("r", UtxoSyncPolicy.BITCOIN_MAINNET,
                        "getrawtransaction", RpcMethodClass.READ_STABLE.name(), "VERIFIED",
                        2, 3, 3, 2, TextNode.valueOf("fake"), List.of()));
        when(bindingService.bind(anyString(), any(), any(), any(), any(), anyString(), any()))
                .thenThrow(new VerifiedResultBindingService.BindingException("BITCOIN_HEADER_NOT_CANONICAL"));

        var output = service.execute(UtxoSyncPolicy.BITCOIN_MAINNET,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getrawtransaction\",\"params\":[\"txid\"]}",
                "custody", null, null);

        assertThat(objectMapper.readTree(output.body()).path("error").path("code").asInt()).isEqualTo(-32030);
        assertThat(objectMapper.readTree(output.body()).path("error").path("message").asText())
                .isEqualTo("BITCOIN_HEADER_NOT_CANONICAL");
    }

    private VerifiedTipSnapshot tip(String network, long height, String hash, boolean operatorAware) {
        return new VerifiedTipSnapshot(network, height, hash, Instant.now(), 60_000,
                3, operatorAware ? 3 : 2, operatorAware,
                operatorAware ? "provider-quorum-finalized" : null);
    }
}
