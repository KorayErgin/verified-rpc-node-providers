package com.example.custody.verification.binding;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EthereumBlockTrieVerifierTest {
    private final EthereumBlockTrieVerifier verifier = new EthereumBlockTrieVerifier();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void emptyReceiptsRootMatchesEmptyTrieConstant() {
        assertThat(verifier.receiptsRoot(List.of()))
                .isEqualToIgnoringCase(EthereumHeaderSealVerifier.EMPTY_TRIE_ROOT);
    }

    @Test
    void rejectsReceiptRootMismatch() {
        ObjectNode receipt = receipt("0xabc");
        assertThatThrownBy(() -> verifier.requireReceiptsRoot(
                EthereumHeaderSealVerifier.EMPTY_TRIE_ROOT, List.of(receipt)))
                .hasMessage("ETH_RECEIPTS_ROOT_MISMATCH");
    }

    @Test
    void findsReceiptByTransactionHash() {
        ObjectNode receipt = receipt("0x" + "a".repeat(64));
        String root = verifier.receiptsRoot(List.of(receipt));
        verifier.requireReceiptsRoot(root, List.of(receipt));
        assertThat(verifier.requireReceipt(List.of(receipt), "0x" + "a".repeat(64))
                .path("status").asText()).isEqualTo("0x1");
    }

    @Test
    void typedEip2718ReceiptChangesTrieLeafVersusLegacy() {
        ObjectNode legacy = receipt("0x" + "a".repeat(64));
        ObjectNode typed = receipt("0x" + "a".repeat(64));
        typed.put("type", "0x2");
        assertThat(verifier.receiptsRoot(List.of(typed)))
                .isNotEqualToIgnoringCase(verifier.receiptsRoot(List.of(legacy)));
        String typedRoot = verifier.receiptsRoot(List.of(typed));
        verifier.requireReceiptsRoot(typedRoot, List.of(typed));
    }

    private ObjectNode receipt(String txHash) {
        ObjectNode receipt = mapper.createObjectNode();
        receipt.put("transactionHash", txHash);
        receipt.put("blockHash", "0x" + "b".repeat(64));
        receipt.put("blockNumber", "0x64");
        receipt.put("status", "0x1");
        receipt.put("cumulativeGasUsed", "0x5208");
        receipt.put("logsBloom", EthereumHeaderSealVerifier.EMPTY_BLOOM);
        receipt.putArray("logs");
        return receipt;
    }
}
