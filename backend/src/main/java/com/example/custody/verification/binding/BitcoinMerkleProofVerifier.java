package com.example.custody.verification.binding;

import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

@Component
public class BitcoinMerkleProofVerifier {
    public VerifiedInclusion verifyTxOutProof(String proofHex, String expectedMerkleRoot, String txid) {
        if (proofHex == null || proofHex.isBlank()) throw fail("BITCOIN_PROOF_MISSING");
        byte[] proof = HexFormat.of().parseHex(proofHex);
        if (proof.length < 80 + 4 + 4 + 1) throw fail("BITCOIN_PROOF_TRUNCATED");

        byte[] header = Arrays.copyOfRange(proof, 0, 80);
        String merkleRoot = bytesToHexLE(Arrays.copyOfRange(header, 36, 68));
        if (!merkleRoot.equalsIgnoreCase(normalize(expectedMerkleRoot)))
            throw fail("BITCOIN_PROOF_MERKLE_MISMATCH");

        int offset = 80;
        long txCount = u32(proof, offset); offset += 4;
        if (txCount < 1 || txCount > 100_000) throw fail("BITCOIN_PROOF_TX_COUNT");

        int hashCount = (int) u32(proof, offset); offset += 4;
        if (hashCount < 1 || hashCount > 10_000 || offset + (hashCount * 32L) > proof.length)
            throw fail("BITCOIN_PROOF_HASHES");
        List<byte[]> hashes = new ArrayList<>(hashCount);
        for (int i = 0; i < hashCount; i++) {
            hashes.add(Arrays.copyOfRange(proof, offset, offset + 32));
            offset += 32;
        }

        int flagBytes = Byte.toUnsignedInt(proof[offset]); offset += 1;
        if (offset + flagBytes > proof.length) throw fail("BITCOIN_PROOF_FLAGS");
        byte[] flags = Arrays.copyOfRange(proof, offset, offset + flagBytes);

        PartialMerkleTree tree = new PartialMerkleTree((int) txCount, hashes, flags);
        String root = bytesToHexLE(tree.root());
        if (!root.equalsIgnoreCase(normalize(expectedMerkleRoot)))
            throw fail("BITCOIN_PROOF_TREE_ROOT_MISMATCH");
        String wanted = normalize(txid);
        boolean matched = tree.matchedTxids().stream().anyMatch(value -> value.equalsIgnoreCase(wanted));
        if (!matched) throw fail("BITCOIN_TX_NOT_IN_PROOF");
        String blockHash = blockHash(header);
        return new VerifiedInclusion(wanted, merkleRoot, blockHash, (int) txCount);
    }

    private String blockHash(byte[] header) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] first = digest.digest(header);
            byte[] second = digest.digest(first);
            return bytesToHexLE(second);
        } catch (Exception error) {
            throw fail("BITCOIN_PROOF_HASH_ERROR");
        }
    }

    private static long u32(byte[] data, int offset) {
        return ByteBuffer.wrap(data, offset, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xffffffffL;
    }

    private static String bytesToHexLE(byte[] input) {
        byte[] copy = Arrays.copyOf(input, input.length);
        for (int i = 0; i < copy.length / 2; i++) {
            byte tmp = copy[i];
            copy[i] = copy[copy.length - 1 - i];
            copy[copy.length - 1 - i] = tmp;
        }
        return HexFormat.of().formatHex(copy);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static IllegalArgumentException fail(String code) {
        return new IllegalArgumentException(code);
    }

    public String merkleRootFromTxids(List<String> txids) {
        if (txids == null || txids.isEmpty()) throw fail("BITCOIN_BLOCK_TXIDS_EMPTY");
        List<byte[]> level = new ArrayList<>(txids.size());
        for (String txid : txids) level.add(internalTxid(txid));
        while (level.size() > 1) {
            List<byte[]> next = new ArrayList<>((level.size() + 1) / 2);
            for (int i = 0; i < level.size(); i += 2) {
                byte[] left = level.get(i);
                byte[] right = i + 1 < level.size() ? level.get(i + 1) : left;
                next.add(hashChildren(left, right));
            }
            level = next;
        }
        return bytesToHexLE(level.get(0));
    }

    private byte[] internalTxid(String txid) {
        String normalized = normalize(txid);
        if (normalized.startsWith("0x")) normalized = normalized.substring(2);
        if (normalized.length() != 64) throw fail("BITCOIN_TXID_INVALID");
        byte[] raw = HexFormat.of().parseHex(normalized);
        for (int i = 0; i < raw.length / 2; i++) {
            byte tmp = raw[i];
            raw[i] = raw[raw.length - 1 - i];
            raw[raw.length - 1 - i] = tmp;
        }
        return raw;
    }

    private static byte[] hashChildren(byte[] left, byte[] right) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] concat = Arrays.copyOf(left, left.length + right.length);
            System.arraycopy(right, 0, concat, left.length, right.length);
            return digest.digest(digest.digest(concat));
        } catch (Exception error) {
            throw fail("BITCOIN_PROOF_HASH_ERROR");
        }
    }

    public record VerifiedInclusion(String txid, String merkleRoot, String blockHash, int txCount) {
    }

    private static final class PartialMerkleTree {
        private final List<byte[]> hashes;
        private final byte[] flags;
        private int hashIndex;
        private int flagBit;
        private final List<String> matched = new ArrayList<>();
        private final byte[] root;

        private PartialMerkleTree(int txCount, List<byte[]> hashes, byte[] flags) {
            this.hashes = hashes;
            this.flags = flags;
            int height = 0;
            while (calcTreeWidth(height, txCount) > 1) height++;
            this.root = traverse(height, 0, txCount);
            if (hashIndex != hashes.size()) throw fail("BITCOIN_PROOF_HASH_CONSUME");
        }

        private byte[] traverse(int height, int pos, int txCount) {
            boolean parentOfMatch = nextFlag();
            if (height == 0 || !parentOfMatch) {
                byte[] hash = nextHash();
                if (height == 0 && parentOfMatch) matched.add(bytesToHexLE(hash));
                return hash;
            }
            byte[] left = traverse(height - 1, pos * 2, txCount);
            byte[] right;
            if (pos * 2 + 1 < calcTreeWidth(height - 1, txCount))
                right = traverse(height - 1, pos * 2 + 1, txCount);
            else right = left;
            return hashChildren(left, right);
        }

        private boolean nextFlag() {
            if (flagBit / 8 >= flags.length) throw fail("BITCOIN_PROOF_FLAG_OVERFLOW");
            boolean value = ((flags[flagBit / 8] >> (flagBit % 8)) & 1) != 0;
            flagBit++;
            return value;
        }

        private byte[] nextHash() {
            if (hashIndex >= hashes.size()) throw fail("BITCOIN_PROOF_HASH_OVERFLOW");
            return hashes.get(hashIndex++);
        }

        private static int calcTreeWidth(int height, int txCount) {
            return (txCount + (1 << height) - 1) >> height;
        }

        private static byte[] hashChildren(byte[] left, byte[] right) {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                byte[] first = digest.digest(concat(left, right));
                return digest.digest(first);
            } catch (Exception error) {
                throw fail("BITCOIN_PROOF_HASH_ERROR");
            }
        }

        private static byte[] concat(byte[] left, byte[] right) {
            byte[] out = Arrays.copyOf(left, left.length + right.length);
            System.arraycopy(right, 0, out, left.length, right.length);
            return out;
        }

        private byte[] root() {
            return root;
        }

        private List<String> matchedTxids() {
            return matched;
        }
    }
}
