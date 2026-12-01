package com.example.custody.verification.binding;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EthereumHeaderSealVerifierTest {
    private final EthereumHeaderSealVerifier seal = new EthereumHeaderSealVerifier();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void acceptsSelfConsistentHeaderAndRejectsTamperedStateRoot() {
        ObjectNode block = baseBlock();
        String hash = seal.computeHash(block);
        block.put("hash", hash);
        seal.verify(block);

        block.put("stateRoot", "0x" + "b".repeat(64));
        assertThatThrownBy(() -> seal.verify(block))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("ETH_HEADER_SEAL_MISMATCH");
    }

    @Test
    void emptyTrieRootConstantMatchesKeccakOfEmptyRlpString() {
        assertThat(EthereumHeaderSealVerifier.EMPTY_TRIE_ROOT)
                .isEqualTo("0x56e81f171bcc55a6ff8345e692c0f86e5b48e01b996cadc001622fb5e363b421");
    }

    private ObjectNode baseBlock() {
        ObjectNode block = mapper.createObjectNode();
        block.put("parentHash", "0x" + "1".repeat(64));
        block.put("sha3Uncles", EthereumHeaderSealVerifier.EMPTY_UNCLE_HASH);
        block.put("miner", "0x" + "0".repeat(40));
        block.put("stateRoot", "0x" + "a".repeat(64));
        block.put("transactionsRoot", EthereumHeaderSealVerifier.EMPTY_TRIE_ROOT);
        block.put("receiptsRoot", EthereumHeaderSealVerifier.EMPTY_TRIE_ROOT);
        block.put("logsBloom", EthereumHeaderSealVerifier.EMPTY_BLOOM);
        block.put("difficulty", "0x0");
        block.put("number", "0x64");
        block.put("gasLimit", "0x1c9c380");
        block.put("gasUsed", "0x0");
        block.put("timestamp", "0x64");
        block.put("extraData", "0x");
        block.put("mixHash", "0x" + "0".repeat(64));
        block.put("nonce", "0x0000000000000000");
        block.put("baseFeePerGas", "0x7");
        block.put("withdrawalsRoot", "0x" + "d".repeat(64));
        return block;
    }
}
