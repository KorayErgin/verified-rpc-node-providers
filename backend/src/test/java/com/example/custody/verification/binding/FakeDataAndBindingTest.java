package com.example.custody.verification.binding;

import com.example.custody.chainsync.entity.ChainCheckpoint;
import com.example.custody.chainsync.repository.ChainCheckpointRepository;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcMethodClass;
import com.example.custody.network.RpcRequestDescriptor;
import com.example.custody.utxosync.entity.UtxoBlockHeader;
import com.example.custody.utxosync.repository.UtxoBlockHeaderRepository;
import com.example.custody.verification.dto.VerificationResponse;
import com.example.custody.verification.service.VerificationContext;
import com.example.custody.verification.service.VerificationService;
import com.example.custody.verification.service.VerifiedTipSnapshot;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FakeDataAndBindingTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final VerificationService verificationService = mock(VerificationService.class);
    private final BitcoinMerkleProofVerifier bitcoinProofs = new BitcoinMerkleProofVerifier();
    private final BitcoinTxidHasher bitcoinTxids = new BitcoinTxidHasher();
    private final EthereumAccountProofVerifier ethereumProofs = new EthereumAccountProofVerifier();
    private final UtxoBlockHeaderRepository bitcoinHeaders = mock(UtxoBlockHeaderRepository.class);
    private final ChainCheckpointRepository checkpoints = mock(ChainCheckpointRepository.class);
    private VerifiedResultBindingService binding;

    @BeforeEach
    void setUp() {
        binding = new VerifiedResultBindingService(mapper, verificationService, bitcoinProofs,
                bitcoinTxids, ethereumProofs, new EthereumBlockTrieVerifier(),
                new EthereumHeaderSealVerifier(), new EthereumTransactionDecoder(),
                new SolanaSignaturesCommitment(), bitcoinHeaders, checkpoints,
                new NetworkRpcAdapterRegistry(mapper));
    }

    @Test
    void bitcoinRejectsProofWhenHeaderIsNotCanonical() throws Exception {
        String txid = "11".repeat(32);
        String proof = singleTxProof(txid);
        String blockHash = blockHashFromProof(proof);
        when(bitcoinHeaders.findByNetworkCodeAndBlockHashAndCanonicalTrue(
                eq("BITCOIN_MAINNET"), eq(blockHash))).thenReturn(Optional.empty());

        ObjectNode request = mapper.createObjectNode();
        request.put("method", "gettxoutproof");
        request.putArray("params").addArray().add(txid);

        assertThatThrownBy(() -> binding.bind("BITCOIN_MAINNET", request, TextNode.valueOf(proof),
                tip("BITCOIN_MAINNET"), context(false), "req", null))
                .isInstanceOf(VerifiedResultBindingService.BindingException.class)
                .hasMessage("BITCOIN_HEADER_NOT_CANONICAL");
    }

    @Test
    void bitcoinRejectsFakeTxidNotPresentInProof() throws Exception {
        String realTx = "11".repeat(32);
        String fakeTx = "22".repeat(32);
        String proof = singleTxProof(realTx);
        assertThatThrownBy(() -> bitcoinProofs.verifyTxOutProof(proof, merkleFromProof(proof), fakeTx))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("BITCOIN_TX_NOT_IN_PROOF");
    }

    @Test
    void bitcoinAcceptsProofBoundToCanonicalHeader() throws Exception {
        String txid = "11".repeat(32);
        String proof = singleTxProof(txid);
        String blockHash = blockHashFromProof(proof);
        String merkle = merkleFromProof(proof);
        UtxoBlockHeader header = new UtxoBlockHeader("BITCOIN_MAINNET", 100, blockHash,
                "00".repeat(32), merkle, "00".repeat(80), 1, 1, "1d00ffff", 0, "1", 2);
        when(bitcoinHeaders.findByNetworkCodeAndBlockHashAndCanonicalTrue(
                "BITCOIN_MAINNET", blockHash)).thenReturn(Optional.of(header));

        ObjectNode request = mapper.createObjectNode();
        request.put("method", "gettxoutproof");
        request.putArray("params").addArray().add(txid);

        assertThat(binding.bind("BITCOIN_MAINNET", request, TextNode.valueOf(proof),
                tip("BITCOIN_MAINNET"), context(false), "req", null).asText()).isEqualTo(proof);
    }

    @Test
    void ethereumRejectsReceiptForUnknownBlockHash() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "eth_getTransactionReceipt");
        request.putArray("params").add("0xabc");
        ObjectNode receipt = mapper.createObjectNode();
        receipt.put("blockHash", "0x" + "9".repeat(64));
        receipt.put("transactionHash", "0xabc");
        receipt.put("status", "0x1");
        when(checkpoints.findByNetworkCodeAndCheckpointHash(eq("ETHEREUM_MAINNET"), anyString()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> binding.bind("ETHEREUM_MAINNET", request, receipt,
                tip("ETHEREUM_MAINNET"), context(true), "req", null))
                .hasMessage("ETH_TX_BLOCK_NOT_FINALIZED");
    }

    @Test
    void ethereumRejectsReceiptWhenTransactionHashDoesNotMatchRequest() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "eth_getTransactionReceipt");
        request.putArray("params").add("0xabc");
        ObjectNode receipt = mapper.createObjectNode();
        receipt.put("blockHash", "0xabc");
        receipt.put("transactionHash", "0xdef");
        receipt.put("status", "0x1");
        ChainCheckpoint checkpoint = new ChainCheckpoint("ETHEREUM_MAINNET", 100, "0xabc",
                99L, "0xparent", 1L, 100L, "{}", "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHash("ETHEREUM_MAINNET", "0xabc"))
                .thenReturn(Optional.of(checkpoint));

        assertThatThrownBy(() -> binding.bind("ETHEREUM_MAINNET", request, receipt,
                tip("ETHEREUM_MAINNET"), context(true), "req", null))
                .hasMessage("ETH_TX_HASH_MISMATCH");
    }

    @Test
    void ethereumRejectsBalanceWhenSecondaryProofQuorumFails() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "eth_getBalance");
        request.putArray("params").add("0x" + "1".repeat(40)).add("0x64");
        ChainCheckpoint checkpoint = new ChainCheckpoint("ETHEREUM_MAINNET", 100, "0xabc",
                99L, "0xparent", 1L, 100L,
                "{\"stateRoot\":\"0x" + "3".repeat(64) + "\"}", "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHeight("ETHEREUM_MAINNET", 100L))
                .thenReturn(Optional.of(checkpoint));
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), contains("eth_getProof"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "proof", "ETHEREUM_MAINNET", "eth_getProof", "READ_STABLE",
                "DISAGREEMENT", 3, 3, 3, 1, null, List.of()));

        assertThatThrownBy(() -> binding.bind("ETHEREUM_MAINNET", request,
                TextNode.valueOf("0x10"), tip("ETHEREUM_MAINNET"), context(true), "req", null))
                .hasMessage("SECONDARY_PROOF_QUORUM_FAILED");
    }

    @Test
    void solanaRejectsTransactionOutsideVerifiedStore() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getTransaction");
        request.putArray("params").add("sig-1");
        ObjectNode result = mapper.createObjectNode();
        result.put("slot", 50);
        result.put("blockhash", "hash-50");
        when(checkpoints.findByNetworkCodeAndCheckpointHeight("SOLANA_MAINNET", 50))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request, result,
                tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_TX_SLOT_NOT_FINALIZED");
    }

    @Test
    void solanaRejectsTransactionAboveVerifiedTip() {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getTransaction");
        request.putArray("params").add("sig-1");
        ObjectNode result = mapper.createObjectNode();
        result.put("slot", 101);
        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request, result,
                tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_TX_ABOVE_VERIFIED_TIP");
    }

    @Test
    void solanaRejectsTransactionMissingFromVerifiedBlock() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getTransaction");
        request.putArray("params").add("sig-wanted");
        ObjectNode result = mapper.createObjectNode();
        result.put("slot", 100);
        SolanaSignaturesCommitment commitment = new SolanaSignaturesCommitment();
        ObjectNode block = mapper.createObjectNode();
        block.put("blockhash", "blockhash-100");
        block.putArray("transactions").addArray().add("sig-other");
        String signaturesCommitment = commitment.fromBlock(block);
        ChainCheckpoint checkpoint = new ChainCheckpoint("SOLANA_MAINNET", 100, "blockhash-100",
                99L, "prev", 1L, 100L,
                "{\"signaturesCommitment\":\"" + signaturesCommitment + "\"}", "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHeight("SOLANA_MAINNET", 100))
                .thenReturn(Optional.of(checkpoint));
        when(verificationService.verify(eq("SOLANA_MAINNET"), contains("getBlock"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "block", "SOLANA_MAINNET", "getBlock", "READ_STABLE",
                "VERIFIED", 3, 3, 3, 3, block, List.of()));

        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request, result,
                tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_TX_NOT_IN_BLOCK");
    }

    @Test
    void solanaRejectsBlockWhenSignaturesCommitmentDrifts() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getBlock");
        request.putArray("params").add(100);
        ObjectNode result = mapper.createObjectNode();
        result.put("slot", 100);
        result.put("blockhash", "blockhash-100");
        result.putArray("transactions").addArray().add("sig-a");
        ChainCheckpoint checkpoint = new ChainCheckpoint("SOLANA_MAINNET", 100, "blockhash-100",
                99L, "prev", 1L, 100L,
                "{\"signaturesCommitment\":\"" + "11".repeat(32) + "\"}", "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHeight("SOLANA_MAINNET", 100))
                .thenReturn(Optional.of(checkpoint));

        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request, result,
                tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_SIGNATURES_COMMITMENT_MISMATCH");
    }

    @Test
    void bitcoinRejectsGetblockWhenTxMerkleDoesNotMatchHeader() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getblock");
        ObjectNode block = mapper.createObjectNode();
        block.put("hash", "aa".repeat(32));
        block.put("merkleroot", "bb".repeat(32));
        block.putArray("tx").add("11".repeat(32)).add("22".repeat(32));
        UtxoBlockHeader header = new UtxoBlockHeader("BITCOIN_MAINNET", 100, "aa".repeat(32),
                "00".repeat(32), "bb".repeat(32), "00".repeat(80), 1, 1, "1d00ffff", 0, "1", 2);
        when(bitcoinHeaders.findByNetworkCodeAndBlockHashAndCanonicalTrue(
                "BITCOIN_MAINNET", "aa".repeat(32))).thenReturn(Optional.of(header));

        assertThatThrownBy(() -> binding.bind("BITCOIN_MAINNET", request, block,
                tip("BITCOIN_MAINNET"), context(false), "req", null))
                .hasMessage("BITCOIN_BLOCK_TX_MERKLE_MISMATCH");
    }

    @Test
    void bitcoinRejectsHexGetblockAsUnbound() {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getblock");
        assertThatThrownBy(() -> binding.bind("BITCOIN_MAINNET", request,
                TextNode.valueOf("00".repeat(80)), tip("BITCOIN_MAINNET"), context(false), "req", null))
                .hasMessage("BITCOIN_GETBLOCK_REQUIRES_VERBOSE");
    }

    @Test
    void bitcoinRejectsFullTxGetblockWithoutHex() {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getblock");
        ObjectNode block = mapper.createObjectNode();
        block.put("hash", "aa".repeat(32));
        block.put("merkleroot", "bb".repeat(32));
        ObjectNode tx = mapper.createObjectNode();
        tx.put("txid", "11".repeat(32));
        block.putArray("tx").add(tx);
        UtxoBlockHeader header = new UtxoBlockHeader("BITCOIN_MAINNET", 100, "aa".repeat(32),
                "00".repeat(32), "bb".repeat(32), "00".repeat(80), 1, 1, "1d00ffff", 0, "1", 2);
        when(bitcoinHeaders.findByNetworkCodeAndBlockHashAndCanonicalTrue(
                "BITCOIN_MAINNET", "aa".repeat(32))).thenReturn(Optional.of(header));

        assertThatThrownBy(() -> binding.bind("BITCOIN_MAINNET", request, block,
                tip("BITCOIN_MAINNET"), context(false), "req", null))
                .hasMessage("BITCOIN_GETBLOCK_FULL_TX_REQUIRES_HEX");
    }

    @Test
    void solanaRejectsTransactionWhenExecutionMetaDrifts() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getTransaction");
        request.putArray("params").add("sig-wanted");
        ObjectNode message = mapper.createObjectNode();
        message.put("recentBlockhash", "recent");
        message.putArray("accountKeys").add("acct-1");
        message.putArray("instructions");
        ObjectNode result = mapper.createObjectNode();
        result.put("slot", 100);
        ObjectNode resultTx = result.putObject("transaction");
        resultTx.putArray("signatures").add("sig-wanted");
        resultTx.set("message", message);
        result.putObject("meta").putNull("err").put("fee", 5_000L);

        ObjectNode blockTx = mapper.createObjectNode();
        ObjectNode blockTransaction = blockTx.putObject("transaction");
        blockTransaction.putArray("signatures").add("sig-wanted");
        blockTransaction.set("message", message.deepCopy());
        blockTx.putObject("meta").putObject("err").put("InstructionError", 1).put("fee", 5_000L);

        ObjectNode block = mapper.createObjectNode();
        block.put("blockhash", "blockhash-100");
        block.putArray("transactions").add(blockTx);
        SolanaSignaturesCommitment commitment = new SolanaSignaturesCommitment();
        String signaturesCommitment = commitment.fromBlock(block);
        String transactionsCommitment = commitment.transactionsCommitmentFromBlock(block);
        ChainCheckpoint checkpoint = new ChainCheckpoint("SOLANA_MAINNET", 100, "blockhash-100",
                99L, "prev", 1L, 100L,
                "{\"signaturesCommitment\":\"" + signaturesCommitment
                        + "\",\"transactionsCommitment\":\"" + transactionsCommitment + "\"}",
                "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHeight("SOLANA_MAINNET", 100))
                .thenReturn(Optional.of(checkpoint));
        when(verificationService.verify(eq("SOLANA_MAINNET"), contains("getBlock"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "block", "SOLANA_MAINNET", "getBlock", "READ_STABLE",
                "VERIFIED", 3, 3, 3, 3, block, List.of()));

        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request, result,
                tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_TX_ERR_MISMATCH");
    }

    @Test
    void solanaRejectsTransactionWhenMessageDriftsFromBlock() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getTransaction");
        request.putArray("params").add("sig-wanted");
        ObjectNode honestMessage = mapper.createObjectNode();
        honestMessage.put("recentBlockhash", "recent");
        honestMessage.putArray("accountKeys").add("acct-1");
        honestMessage.putArray("instructions");
        ObjectNode forgedMessage = honestMessage.deepCopy();
        forgedMessage.putArray("accountKeys").removeAll().add("acct-forged");

        ObjectNode result = mapper.createObjectNode();
        result.put("slot", 100);
        ObjectNode resultTx = result.putObject("transaction");
        resultTx.putArray("signatures").add("sig-wanted");
        resultTx.set("message", forgedMessage);
        result.putObject("meta").putNull("err").put("fee", 5_000L);

        ObjectNode blockTx = mapper.createObjectNode();
        ObjectNode blockTransaction = blockTx.putObject("transaction");
        blockTransaction.putArray("signatures").add("sig-wanted");
        blockTransaction.set("message", honestMessage);
        blockTx.putObject("meta").putNull("err").put("fee", 5_000L);

        ObjectNode block = mapper.createObjectNode();
        block.put("blockhash", "blockhash-100");
        block.putArray("transactions").add(blockTx);
        SolanaSignaturesCommitment commitment = new SolanaSignaturesCommitment();
        ChainCheckpoint checkpoint = new ChainCheckpoint("SOLANA_MAINNET", 100, "blockhash-100",
                99L, "prev", 1L, 100L,
                "{\"signaturesCommitment\":\"" + commitment.fromBlock(block)
                        + "\",\"transactionsCommitment\":\""
                        + commitment.transactionsCommitmentFromBlock(block) + "\"}",
                "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHeight("SOLANA_MAINNET", 100))
                .thenReturn(Optional.of(checkpoint));
        when(verificationService.verify(eq("SOLANA_MAINNET"), contains("getBlock"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "block", "SOLANA_MAINNET", "getBlock", "READ_STABLE",
                "VERIFIED", 3, 3, 3, 3, block, List.of()));

        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request, result,
                tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_TX_MESSAGE_MISMATCH");
    }

    @Test
    void solanaRejectsBlockWhenTransactionsCommitmentDrifts() throws Exception {
        ObjectNode message = mapper.createObjectNode();
        message.put("recentBlockhash", "recent");
        message.putArray("accountKeys").add("acct-1");
        message.putArray("instructions");
        ObjectNode blockTx = mapper.createObjectNode();
        ObjectNode blockTransaction = blockTx.putObject("transaction");
        blockTransaction.putArray("signatures").add("sig-a");
        blockTransaction.set("message", message);
        ObjectNode block = mapper.createObjectNode();
        block.put("slot", 100);
        block.put("blockhash", "blockhash-100");
        block.putArray("transactions").add(blockTx);
        String signaturesCommitment = new SolanaSignaturesCommitment().fromBlock(block);
        ChainCheckpoint checkpoint = new ChainCheckpoint("SOLANA_MAINNET", 100, "blockhash-100",
                99L, "prev", 1L, 100L,
                "{\"signaturesCommitment\":\"" + signaturesCommitment
                        + "\",\"transactionsCommitment\":\"" + "11".repeat(32) + "\"}",
                "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHeight("SOLANA_MAINNET", 100))
                .thenReturn(Optional.of(checkpoint));

        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getBlock");
        request.putArray("params").add(100);
        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request, block,
                tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_TRANSACTIONS_COMMITMENT_MISMATCH");
    }

    @Test
    void solanaRejectsTransactionWhenPreBalancesMetaDrifts() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getTransaction");
        request.putArray("params").add("sig-wanted");
        ObjectNode message = mapper.createObjectNode();
        message.put("recentBlockhash", "recent");
        message.putArray("accountKeys").add("acct-1");
        message.putArray("instructions");

        ObjectNode result = mapper.createObjectNode();
        result.put("slot", 100);
        ObjectNode resultTx = result.putObject("transaction");
        resultTx.putArray("signatures").add("sig-wanted");
        resultTx.set("message", message);
        ObjectNode resultMeta = result.putObject("meta");
        resultMeta.putNull("err");
        resultMeta.put("fee", 5_000L);
        resultMeta.putArray("preBalances").add(10L).add(20L);

        ObjectNode blockTx = mapper.createObjectNode();
        ObjectNode blockTransaction = blockTx.putObject("transaction");
        blockTransaction.putArray("signatures").add("sig-wanted");
        blockTransaction.set("message", message.deepCopy());
        ObjectNode blockMeta = blockTx.putObject("meta");
        blockMeta.putNull("err");
        blockMeta.put("fee", 5_000L);
        blockMeta.putArray("preBalances").add(10L).add(99L);

        ObjectNode block = mapper.createObjectNode();
        block.put("blockhash", "blockhash-100");
        block.putArray("transactions").add(blockTx);
        SolanaSignaturesCommitment commitment = new SolanaSignaturesCommitment();
        ChainCheckpoint checkpoint = new ChainCheckpoint("SOLANA_MAINNET", 100, "blockhash-100",
                99L, "prev", 1L, 100L,
                "{\"signaturesCommitment\":\"" + commitment.fromBlock(block)
                        + "\",\"transactionsCommitment\":\""
                        + commitment.transactionsCommitmentFromBlock(block) + "\"}",
                "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHeight("SOLANA_MAINNET", 100))
                .thenReturn(Optional.of(checkpoint));
        when(verificationService.verify(eq("SOLANA_MAINNET"), contains("getBlock"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "block", "SOLANA_MAINNET", "getBlock", "READ_STABLE",
                "VERIFIED", 3, 3, 3, 3, block, List.of()));

        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request, result,
                tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_TX_META_FIELD_MISMATCH");
    }

    @Test
    void ethereumRejectsIndexLookupWhenReceiptIndexDiffers() throws Exception {
        String txHash = "0x" + "a".repeat(64);
        String blockHash = "0x" + "b".repeat(64);
        ObjectNode receipt = mapper.createObjectNode();
        receipt.put("transactionHash", txHash);
        receipt.put("blockHash", blockHash);
        receipt.put("blockNumber", "0x64");
        receipt.put("transactionIndex", "0x0");
        receipt.put("status", "0x1");
        receipt.put("cumulativeGasUsed", "0x5208");
        receipt.put("logsBloom", EthereumHeaderSealVerifier.EMPTY_BLOOM);
        receipt.putArray("logs");
        String receiptsRoot = new EthereumBlockTrieVerifier().receiptsRoot(List.of(receipt));
        ChainCheckpoint checkpoint = new ChainCheckpoint("ETHEREUM_MAINNET", 100, blockHash,
                99L, "0xparent", 1L, 100L,
                "{\"receiptsRoot\":\"" + receiptsRoot + "\"}", "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHash("ETHEREUM_MAINNET", blockHash))
                .thenReturn(Optional.of(checkpoint));
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), contains("eth_getBlockReceipts"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "receipts", "ETHEREUM_MAINNET", "eth_getBlockReceipts", "READ_STABLE",
                "VERIFIED", 3, 3, 3, 3, mapper.createArrayNode().add(receipt), List.of()));

        ObjectNode request = mapper.createObjectNode();
        request.put("method", "eth_getTransactionByBlockHashAndIndex");
        request.putArray("params").add(blockHash).add("0x1");
        ObjectNode result = mapper.createObjectNode();
        result.put("hash", txHash);
        result.put("blockHash", blockHash);
        result.put("transactionIndex", "0x1");

        assertThatThrownBy(() -> binding.bind("ETHEREUM_MAINNET", request, result,
                tip("ETHEREUM_MAINNET"), context(true), "req", null))
                .hasMessage("ETH_TX_INDEX_RECEIPT_MISMATCH");
    }

    @Test
    void ethereumRejectsWhenResultTransactionIndexDiffersFromRequest() throws Exception {
        String txHash = "0x" + "a".repeat(64);
        String blockHash = "0x" + "b".repeat(64);
        ObjectNode receipt = mapper.createObjectNode();
        receipt.put("transactionHash", txHash);
        receipt.put("blockHash", blockHash);
        receipt.put("blockNumber", "0x64");
        receipt.put("transactionIndex", "0x0");
        receipt.put("status", "0x1");
        receipt.put("cumulativeGasUsed", "0x5208");
        receipt.put("logsBloom", EthereumHeaderSealVerifier.EMPTY_BLOOM);
        receipt.putArray("logs");
        String receiptsRoot = new EthereumBlockTrieVerifier().receiptsRoot(List.of(receipt));
        ChainCheckpoint checkpoint = new ChainCheckpoint("ETHEREUM_MAINNET", 100, blockHash,
                99L, "0xparent", 1L, 100L,
                "{\"receiptsRoot\":\"" + receiptsRoot + "\"}", "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHash("ETHEREUM_MAINNET", blockHash))
                .thenReturn(Optional.of(checkpoint));
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), contains("eth_getBlockReceipts"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "receipts", "ETHEREUM_MAINNET", "eth_getBlockReceipts", "READ_STABLE",
                "VERIFIED", 3, 3, 3, 3, mapper.createArrayNode().add(receipt), List.of()));

        ObjectNode request = mapper.createObjectNode();
        request.put("method", "eth_getTransactionByBlockNumberAndIndex");
        request.putArray("params").add("0x64").add("0x0");
        ObjectNode result = mapper.createObjectNode();
        result.put("hash", txHash);
        result.put("blockHash", blockHash);
        result.put("transactionIndex", "0x7");

        assertThatThrownBy(() -> binding.bind("ETHEREUM_MAINNET", request, result,
                tip("ETHEREUM_MAINNET"), context(true), "req", null))
                .hasMessage("ETH_TX_INDEX_MISMATCH");
    }

    @Test
    void bitcoinRejectsVerboseRawTxWhenFloatValueMismatchesHex() throws Exception {
        String raw = "01000000010000000000000000000000000000000000000000000000000000000000000000"
                + "ffffffff00ffffffff0100e1f505000000000000000000";
        String txid = bitcoinTxids.txidFromRawHex(raw);
        String proof = singleTxProof(txid);
        String blockHash = blockHashFromProof(proof);
        String merkle = merkleFromProof(proof);
        UtxoBlockHeader header = new UtxoBlockHeader("BITCOIN_MAINNET", 100, blockHash,
                "00".repeat(32), merkle, "00".repeat(80), 1, 1, "1d00ffff", 0, "1", 2);
        when(bitcoinHeaders.findByNetworkCodeAndBlockHashAndCanonicalTrue(
                "BITCOIN_MAINNET", blockHash)).thenReturn(Optional.of(header));
        when(verificationService.verify(eq("BITCOIN_MAINNET"), contains("gettxoutproof"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "proof", "BITCOIN_MAINNET", "gettxoutproof", "READ_STABLE",
                "VERIFIED", 2, 3, 3, 2, TextNode.valueOf(proof), List.of()));

        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getrawtransaction");
        request.putArray("params").add(txid).add(true);
        ObjectNode result = mapper.createObjectNode();
        result.put("txid", txid);
        result.put("hex", raw);
        ObjectNode vout = result.putArray("vout").addObject();
        vout.put("value", 2.0d);
        vout.putObject("scriptPubKey").put("hex", "");

        assertThatThrownBy(() -> binding.bind("BITCOIN_MAINNET", request, result,
                tip("BITCOIN_MAINNET"), context(false), "req", null))
                .hasMessage("BITCOIN_RAWTX_VALUE_MISMATCH");
    }

    @Test
    void ethereumRejectsReceiptWhenReceiptsRootDoesNotMatchCheckpoint() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "eth_getTransactionReceipt");
        request.putArray("params").add("0xabc");
        ObjectNode receipt = mapper.createObjectNode();
        receipt.put("blockHash", "0xabc");
        receipt.put("transactionHash", "0xabc");
        receipt.put("status", "0x1");
        receipt.put("cumulativeGasUsed", "0x1");
        receipt.put("logsBloom", EthereumHeaderSealVerifier.EMPTY_BLOOM);
        receipt.putArray("logs");
        ChainCheckpoint checkpoint = new ChainCheckpoint("ETHEREUM_MAINNET", 100, "0xabc",
                99L, "0xparent", 1L, 100L,
                "{\"receiptsRoot\":\"" + EthereumHeaderSealVerifier.EMPTY_TRIE_ROOT + "\"}",
                "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHash("ETHEREUM_MAINNET", "0xabc"))
                .thenReturn(Optional.of(checkpoint));
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), contains("eth_getBlockReceipts"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "receipts", "ETHEREUM_MAINNET", "eth_getBlockReceipts", "READ_STABLE",
                "VERIFIED", 3, 3, 3, 3, mapper.createArrayNode().add(receipt), List.of()));

        assertThatThrownBy(() -> binding.bind("ETHEREUM_MAINNET", request, receipt,
                tip("ETHEREUM_MAINNET"), context(true), "req", null))
                .hasMessage("ETH_RECEIPTS_ROOT_MISMATCH");
    }

    @Test
    void deniesUnsupportedVerifiedNetworks() {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "eth_blockNumber");
        assertThatThrownBy(() -> binding.bind("BASE_MAINNET", request, mapper.nullNode(),
                tip("ETHEREUM_MAINNET"), context(true), "req", null))
                .hasMessage("UNBOUND_NETWORK_NOT_ALLOWED");
    }

    @Test
    void deniesUnboundCustodySensitiveMethods() {
        for (String method : List.of("eth_call", "eth_getLogs", "web3_clientVersion", "getBalance",
                "gettxout", "getSignatureStatuses", "simulateTransaction", "getVersion", "getEpochInfo")) {
            ObjectNode request = mapper.createObjectNode();
            request.put("method", method);
            String network = method.startsWith("eth_") || method.startsWith("web3_")
                    ? "ETHEREUM_MAINNET"
                    : method.equals("gettxout") ? "BITCOIN_MAINNET" : "SOLANA_MAINNET";
            assertThatThrownBy(() -> binding.bind(network, request, mapper.nullNode(),
                    tip(network), context(true), "req", null))
                    .as(method)
                    .hasMessage("UNBOUND_METHOD_NOT_ALLOWED");
        }
    }

    @Test
    void ethereumPinsChainIdToCanonicalIdentity() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "eth_chainId");
        assertThat(binding.bind("ETHEREUM_MAINNET", request, TextNode.valueOf("0x1"),
                tip("ETHEREUM_MAINNET"), context(true), "req", null).asText()).isEqualTo("0x1");
        assertThatThrownBy(() -> binding.bind("ETHEREUM_MAINNET", request, TextNode.valueOf("0x5"),
                tip("ETHEREUM_MAINNET"), context(true), "req", null))
                .hasMessage("ETH_CHAIN_ID_MISMATCH");
    }

    @Test
    void solanaPinsSlotToVerifiedTip() {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getSlot");
        assertThat(binding.bind("SOLANA_MAINNET", request, mapper.getNodeFactory().numberNode(100),
                tip("SOLANA_MAINNET"), context(true), "req", null).asLong()).isEqualTo(100L);
        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request,
                mapper.getNodeFactory().numberNode(101), tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_SLOT_TIP_MISMATCH");
    }

    @Test
    void solanaPinsBlockHeightToTipCheckpoint() {
        ChainCheckpoint tipCheckpoint = new ChainCheckpoint("SOLANA_MAINNET", 100, "0xabc",
                99L, "prev", 1L, 55L, "{}", "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHash("SOLANA_MAINNET", "0xabc"))
                .thenReturn(Optional.of(tipCheckpoint));
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getBlockHeight");
        assertThat(binding.bind("SOLANA_MAINNET", request, mapper.getNodeFactory().numberNode(55),
                tip("SOLANA_MAINNET"), context(true), "req", null).asLong()).isEqualTo(55L);
        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request,
                mapper.getNodeFactory().numberNode(99), tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_BLOCK_HEIGHT_MISMATCH");
    }

    @Test
    void solanaPinsGenesisHashToCanonicalIdentity() {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getGenesisHash");
        assertThat(binding.bind("SOLANA_MAINNET", request,
                TextNode.valueOf("5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d"),
                tip("SOLANA_MAINNET"), context(true), "req", null).asText())
                .isEqualTo("5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d");
        assertThatThrownBy(() -> binding.bind("SOLANA_MAINNET", request,
                TextNode.valueOf("forged-genesis"), tip("SOLANA_MAINNET"), context(true), "req", null))
                .hasMessage("SOLANA_GENESIS_MISMATCH");
    }

    @Test
    void ethereumPinsNetVersionToCanonicalIdentity() {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "net_version");
        assertThat(binding.bind("ETHEREUM_MAINNET", request, TextNode.valueOf("1"),
                tip("ETHEREUM_MAINNET"), context(true), "req", null).asText()).isEqualTo("1");
        assertThatThrownBy(() -> binding.bind("ETHEREUM_MAINNET", request, TextNode.valueOf("5"),
                tip("ETHEREUM_MAINNET"), context(true), "req", null))
                .hasMessage("ETH_NET_VERSION_MISMATCH");
    }

    @Test
    void bitcoinVerboseRawTxStripsVinAndRewritesExactSats() throws Exception {
        String raw = "01000000010000000000000000000000000000000000000000000000000000000000000000"
                + "ffffffff00ffffffff0100e1f505000000000000000000";
        String txid = bitcoinTxids.txidFromRawHex(raw);
        String proof = singleTxProof(txid);
        String blockHash = blockHashFromProof(proof);
        String merkle = merkleFromProof(proof);
        UtxoBlockHeader header = new UtxoBlockHeader("BITCOIN_MAINNET", 100, blockHash,
                "00".repeat(32), merkle, "00".repeat(80), 1, 1, "1d00ffff", 0, "1", 2);
        when(bitcoinHeaders.findByNetworkCodeAndBlockHashAndCanonicalTrue(
                "BITCOIN_MAINNET", blockHash)).thenReturn(Optional.of(header));
        when(verificationService.verify(eq("BITCOIN_MAINNET"), contains("gettxoutproof"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "proof", "BITCOIN_MAINNET", "gettxoutproof", "READ_STABLE",
                "VERIFIED", 2, 3, 3, 2, TextNode.valueOf(proof), List.of()));

        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getrawtransaction");
        request.putArray("params").add(txid).add(true);
        ObjectNode result = mapper.createObjectNode();
        result.put("txid", txid);
        result.put("hex", raw);
        result.putArray("vin").addObject().put("txid", "forged");
        ObjectNode vout = result.putArray("vout").addObject();
        vout.put("value", "1");
        vout.putObject("scriptPubKey").put("hex", "").put("address", "forged-addr");

        JsonNode bound = binding.bind("BITCOIN_MAINNET", request, result,
                tip("BITCOIN_MAINNET"), context(false), "req", null);
        assertThat(bound.has("vin")).isFalse();
        assertThat(bound.path("vout").get(0).path("value").asText()).isEqualTo("1");
        assertThat(bound.path("vout").get(0).path("scriptPubKey").has("address")).isFalse();
        assertThat(bound.path("vout").get(0).path("scriptPubKey").path("hex").asText()).isEmpty();
    }

    @Test
    void bitcoinRejectsRawTransactionWhenPayloadHashDoesNotMatchTxid() {
        // Valid minimal legacy tx whose txid is NOT 11..11
        String raw = "01000000010000000000000000000000000000000000000000000000000000000000000000"
                + "ffffffff00ffffffff0100e1f505000000000000000000";
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "getrawtransaction");
        request.putArray("params").add("11".repeat(32));
        assertThatThrownBy(() -> binding.bind("BITCOIN_MAINNET", request, TextNode.valueOf(raw),
                tip("BITCOIN_MAINNET"), context(false), "req", null))
                .hasMessage("BITCOIN_TXID_HASH_MISMATCH");
    }

    @Test
    void ethereumRejectsCodeWhenKeccakDoesNotMatchAccountProof() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("method", "eth_getCode");
        request.putArray("params").add("0x" + "1".repeat(40)).add("0x64");
        ChainCheckpoint checkpoint = new ChainCheckpoint("ETHEREUM_MAINNET", 100, "0xabc",
                99L, "0xparent", 1L, 100L,
                "{\"stateRoot\":\"0x" + "3".repeat(64) + "\"}", "digest", 3);
        when(checkpoints.findByNetworkCodeAndCheckpointHeight("ETHEREUM_MAINNET", 100L))
                .thenReturn(Optional.of(checkpoint));
        when(verificationService.verify(eq("ETHEREUM_MAINNET"), contains("eth_getProof"), any(),
                anyString(), any(), any())).thenReturn(new VerificationResponse(
                "proof", "ETHEREUM_MAINNET", "eth_getProof", "READ_STABLE",
                "DISAGREEMENT", 3, 3, 3, 1, null, List.of()));

        assertThatThrownBy(() -> binding.bind("ETHEREUM_MAINNET", request,
                TextNode.valueOf("0x6001600055"), tip("ETHEREUM_MAINNET"), context(true), "req", null))
                .hasMessage("SECONDARY_PROOF_QUORUM_FAILED");
    }

    private VerificationContext context(boolean operatorAware) {
        return new VerificationContext(Set.of(1L, 2L, 3L), null, operatorAware, true);
    }

    private VerifiedTipSnapshot tip(String network) {
        return new VerifiedTipSnapshot(network, 100, "0xabc", Instant.now(), 60_000,
                3, 3, true, "provider-quorum-finalized");
    }

    private static String singleTxProof(String txidDisplay) throws Exception {
        byte[] txInternal = reverse(HexFormat.of().parseHex(txidDisplay));
        byte[] header = new byte[80];
        System.arraycopy(txInternal, 0, header, 36, 32); // merkle root field
        ByteBuffer buffer = ByteBuffer.allocate(80 + 4 + 4 + 32 + 1 + 1).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put(header);
        buffer.putInt(1); // tx count
        buffer.putInt(1); // hash count
        buffer.put(txInternal);
        buffer.put((byte) 1); // flag bytes length
        buffer.put((byte) 0b00000001); // matched leaf
        return HexFormat.of().formatHex(buffer.array());
    }

    private static String merkleFromProof(String proofHex) {
        byte[] proof = HexFormat.of().parseHex(proofHex);
        return HexFormat.of().formatHex(reverse(Arrays.copyOfRange(proof, 36, 68)));
    }

    private static String blockHashFromProof(String proofHex) throws Exception {
        byte[] header = Arrays.copyOfRange(HexFormat.of().parseHex(proofHex), 0, 80);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(digest.digest(header));
        return HexFormat.of().formatHex(reverse(hash));
    }

    private static byte[] reverse(byte[] input) {
        byte[] out = Arrays.copyOf(input, input.length);
        for (int i = 0; i < out.length / 2; i++) {
            byte tmp = out[i];
            out[i] = out[out.length - 1 - i];
            out[out.length - 1 - i] = tmp;
        }
        return out;
    }
}
