package com.example.custody.verification.binding;

import com.fasterxml.jackson.databind.JsonNode;
import org.bouncycastle.jcajce.provider.digest.Keccak;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

@Component
public class EthereumAccountProofVerifier {
    public AccountView verifyAccountProof(String stateRoot, String address, JsonNode proofNode) {
        if (proofNode == null || !proofNode.isObject()) throw fail("ETH_PROOF_MISSING");
        String proofAddress = text(proofNode, "address");
        if (!normalizeAddress(address).equals(normalizeAddress(proofAddress)))
            throw fail("ETH_PROOF_ADDRESS_MISMATCH");
        JsonNode accountProof = proofNode.get("accountProof");
        if (accountProof == null || !accountProof.isArray() || accountProof.isEmpty())
            throw fail("ETH_PROOF_NODES_MISSING");

        byte[] expectedRoot = hexToBytes(stateRoot);
        byte[] key = keccak(hexToBytes(normalizeAddress(address)));
        byte[] value = verifyTrie(expectedRoot, key, toHexList(accountProof));
        if (value == null || value.length == 0)
            throw fail("ETH_ACCOUNT_ABSENT");
        List<byte[]> decoded = Rlp.decodeList(value);
        if (decoded.size() < 4) throw fail("ETH_ACCOUNT_RLP_INVALID");
        BigInteger nonce = new BigInteger(1, emptyToZero(decoded.get(0)));
        BigInteger balance = new BigInteger(1, emptyToZero(decoded.get(1)));
        String storageRoot = "0x" + HexFormat.of().formatHex(decoded.get(2));
        String codeHash = "0x" + HexFormat.of().formatHex(decoded.get(3));
        String reportedBalance = text(proofNode, "balance");
        if (!parseQuantity(reportedBalance).equals(balance))
            throw fail("ETH_PROOF_BALANCE_FIELD_MISMATCH");
        if (proofNode.has("nonce")) {
            if (!parseQuantity(text(proofNode, "nonce")).equals(nonce))
                throw fail("ETH_PROOF_NONCE_FIELD_MISMATCH");
        }
        if (proofNode.has("codeHash")) {
            if (!normalizeBytes32(text(proofNode, "codeHash")).equalsIgnoreCase(normalizeBytes32(codeHash)))
                throw fail("ETH_PROOF_CODEHASH_FIELD_MISMATCH");
        }
        if (proofNode.has("storageHash")) {
            if (!normalizeBytes32(text(proofNode, "storageHash"))
                    .equalsIgnoreCase(normalizeBytes32(storageRoot)))
                throw fail("ETH_PROOF_STORAGEHASH_FIELD_MISMATCH");
        }
        return new AccountView(normalizeAddress(address), balance, nonce, storageRoot, codeHash);
    }

    public void verifyCodeMatches(String codeHash, String codeHex) {
        byte[] code = hexToBytes(codeHex == null ? "0x" : codeHex);
        String actual = "0x" + HexFormat.of().formatHex(keccak(code));
        if (!actual.equalsIgnoreCase(normalizeBytes32(codeHash)))
            throw fail("ETH_CODE_HASH_MISMATCH");
    }

    public BigInteger verifyStorageProof(String storageRoot, String storageKey, JsonNode proofNode) {
        if (proofNode == null || !proofNode.isObject()) throw fail("ETH_PROOF_MISSING");
        JsonNode storageProofs = proofNode.get("storageProof");
        if (storageProofs == null || !storageProofs.isArray() || storageProofs.isEmpty())
            throw fail("ETH_STORAGE_PROOF_MISSING");
        String wantedKey = normalizeBytes32(storageKey);
        JsonNode entry = null;
        for (JsonNode item : storageProofs) {
            if (item != null && item.isObject()
                    && wantedKey.equalsIgnoreCase(normalizeBytes32(text(item, "key")))) {
                entry = item;
                break;
            }
        }
        if (entry == null) throw fail("ETH_STORAGE_KEY_MISSING");
        JsonNode proof = entry.get("proof");
        if (proof == null || !proof.isArray()) throw fail("ETH_STORAGE_PROOF_NODES_MISSING");
        List<String> nodes = toHexList(proof);
        if (nodes.isEmpty()) {
            if (isEmptyRoot(storageRoot)) return BigInteger.ZERO;
            throw fail("ETH_STORAGE_PROOF_EMPTY");
        }
        byte[] value = verifyTrie(hexToBytes(storageRoot), keccak(hexToBytes(wantedKey)), nodes);
        BigInteger proven = value == null || value.length == 0
                ? BigInteger.ZERO
                : new BigInteger(1, emptyToZero(decodeStorageValue(value)));
        String reported = entry.has("value") && entry.get("value").isTextual()
                ? entry.get("value").asText() : null;
        if (reported != null && !parseQuantity(reported).equals(proven))
            throw fail("ETH_STORAGE_PROOF_VALUE_MISMATCH");
        return proven;
    }

    private byte[] decodeStorageValue(byte[] rlpOrRaw) {
        // Storage trie leaf values are RLP-encoded byte strings.
        if (rlpOrRaw == null || rlpOrRaw.length == 0) return new byte[]{0};
        int prefix = Byte.toUnsignedInt(rlpOrRaw[0]);
        if (prefix <= 0x7f) return rlpOrRaw;
        if (prefix <= 0xb7) {
            int len = prefix - 0x80;
            return Arrays.copyOfRange(rlpOrRaw, 1, 1 + len);
        }
        if (prefix <= 0xbf) {
            int lenOfLen = prefix - 0xb7;
            int len = 0;
            for (int i = 0; i < lenOfLen; i++) len = (len << 8) + Byte.toUnsignedInt(rlpOrRaw[1 + i]);
            int start = 1 + lenOfLen;
            return Arrays.copyOfRange(rlpOrRaw, start, start + len);
        }
        List<byte[]> decoded = Rlp.decodeList(rlpOrRaw);
        return decoded.isEmpty() ? new byte[]{0} : emptyToZero(decoded.get(0));
    }

    private boolean isEmptyRoot(String root) {
        String normalized = normalizeBytes32(root);
        return ("0x" + "0".repeat(64)).equals(normalized);
    }

    private String normalizeBytes32(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (!normalized.startsWith("0x")) normalized = "0x" + normalized;
        String hex = normalized.substring(2);
        if (hex.length() > 64) throw fail("ETH_BYTES32_INVALID");
        if (hex.length() < 64) hex = "0".repeat(64 - hex.length()) + hex;
        return "0x" + hex;
    }

    private byte[] verifyTrie(byte[] root, byte[] key, List<String> nodes) {
        byte[] wanted = root;
        int keyPos = 0;
        for (int i = 0; i < nodes.size(); i++) {
            byte[] node = hexToBytes(nodes.get(i));
            byte[] nodeHash = keccak(node);
            if (!Arrays.equals(nodeHash, wanted)) throw fail("ETH_PROOF_NODE_HASH_MISMATCH");
            List<byte[]> items = Rlp.decodeList(node);
            if (items.size() == 17) {
                if (keyPos >= key.length * 2) throw fail("ETH_PROOF_BRANCH_KEY");
                int nibble = nibbleAt(key, keyPos);
                byte[] next = items.get(nibble);
                if (next.length == 0) return null;
                wanted = next.length == 32 ? next : keccak(next);
                keyPos++;
                if (i == nodes.size() - 1 && next.length != 32) {
                    // embedded value in final branch child is uncommon for accounts; treat as absent/invalid
                    throw fail("ETH_PROOF_EMBEDDED_UNSUPPORTED");
                }
            } else if (items.size() == 2) {
                NibblePath path = hexPrefixDecode(items.get(0));
                if (!pathMatches(key, keyPos, path.nibbles())) throw fail("ETH_PROOF_PATH_MISMATCH");
                keyPos += path.nibbles().length;
                if (path.terminal()) {
                    if (keyPos != key.length * 2) throw fail("ETH_PROOF_KEY_LENGTH");
                    return Rlp.isList(items.get(1)) ? items.get(1) : items.get(1);
                }
                byte[] next = items.get(1);
                wanted = next.length == 32 ? next : keccak(next);
            } else throw fail("ETH_PROOF_NODE_SHAPE");
        }
        throw fail("ETH_PROOF_INCOMPLETE");
    }

    private boolean pathMatches(byte[] key, int keyPos, int[] nibbles) {
        for (int i = 0; i < nibbles.length; i++) {
            if (keyPos + i >= key.length * 2 || nibbleAt(key, keyPos + i) != nibbles[i]) return false;
        }
        return true;
    }

    private int nibbleAt(byte[] key, int index) {
        int b = Byte.toUnsignedInt(key[index / 2]);
        return (index & 1) == 0 ? (b >>> 4) : (b & 0x0f);
    }

    private NibblePath hexPrefixDecode(byte[] value) {
        if (value.length == 0) throw fail("ETH_PROOF_PATH_EMPTY");
        int flag = Byte.toUnsignedInt(value[0]) >>> 4;
        boolean terminal = flag == 2 || flag == 3;
        boolean odd = flag == 1 || flag == 3;
        List<Integer> nibbles = new ArrayList<>();
        if (odd) nibbles.add(Byte.toUnsignedInt(value[0]) & 0x0f);
        for (int i = 1; i < value.length; i++) {
            int b = Byte.toUnsignedInt(value[i]);
            nibbles.add(b >>> 4);
            nibbles.add(b & 0x0f);
        }
        return new NibblePath(nibbles.stream().mapToInt(Integer::intValue).toArray(), terminal);
    }

    private List<String> toHexList(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(item -> values.add(item.asText()));
        return values;
    }

    private byte[] keccak(byte[] input) {
        Keccak.Digest256 digest = new Keccak.Digest256();
        return digest.digest(input);
    }

    private byte[] hexToBytes(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("0x")) normalized = normalized.substring(2);
        if ((normalized.length() & 1) == 1) normalized = "0" + normalized;
        return HexFormat.of().parseHex(normalized);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) throw fail("ETH_PROOF_FIELD_MISSING");
        return value.asText();
    }

    private String normalizeAddress(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (!normalized.startsWith("0x")) normalized = "0x" + normalized;
        if (normalized.length() != 42) throw fail("ETH_ADDRESS_INVALID");
        return normalized;
    }

    private BigInteger parseQuantity(String value) {
        String normalized = value == null ? "0x0" : value.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("0x")) normalized = normalized.substring(2);
        if (normalized.isBlank()) return BigInteger.ZERO;
        return new BigInteger(normalized, 16);
    }

    private byte[] emptyToZero(byte[] value) {
        return value == null || value.length == 0 ? new byte[]{0} : value;
    }

    private static IllegalArgumentException fail(String code) {
        return new IllegalArgumentException(code);
    }

    public record AccountView(String address, BigInteger balance, BigInteger nonce,
                              String storageRoot, String codeHash) {
    }

    private record NibblePath(int[] nibbles, boolean terminal) {
    }

    static final class Rlp {
        static boolean isList(byte[] input) {
            return input != null && input.length > 0 && Byte.toUnsignedInt(input[0]) >= 0xc0;
        }

        static List<byte[]> decodeList(byte[] input) {
            if (input == null || input.length == 0) throw fail("ETH_RLP_EMPTY");
            int prefix = Byte.toUnsignedInt(input[0]);
            if (prefix < 0xc0) throw fail("ETH_RLP_NOT_LIST");
            int offset;
            int listLen;
            if (prefix <= 0xf7) {
                listLen = prefix - 0xc0;
                offset = 1;
            } else {
                int lenOfLen = prefix - 0xf7;
                listLen = 0;
                for (int i = 0; i < lenOfLen; i++) listLen = (listLen << 8) + Byte.toUnsignedInt(input[1 + i]);
                offset = 1 + lenOfLen;
            }
            if (offset + listLen > input.length) throw fail("ETH_RLP_TRUNCATED");
            List<byte[]> items = new ArrayList<>();
            int cursor = offset;
            int end = offset + listLen;
            while (cursor < end) {
                Decoded item = decode(input, cursor);
                items.add(item.value());
                cursor = item.next();
            }
            if (cursor != end) throw fail("ETH_RLP_LIST_BOUNDS");
            return items;
        }

        private static Decoded decode(byte[] input, int offset) {
            int prefix = Byte.toUnsignedInt(input[offset]);
            if (prefix <= 0x7f) return new Decoded(new byte[]{(byte) prefix}, offset + 1);
            if (prefix <= 0xb7) {
                int len = prefix - 0x80;
                return new Decoded(Arrays.copyOfRange(input, offset + 1, offset + 1 + len), offset + 1 + len);
            }
            if (prefix <= 0xbf) {
                int lenOfLen = prefix - 0xb7;
                int len = 0;
                for (int i = 0; i < lenOfLen; i++) len = (len << 8) + Byte.toUnsignedInt(input[offset + 1 + i]);
                int start = offset + 1 + lenOfLen;
                return new Decoded(Arrays.copyOfRange(input, start, start + len), start + len);
            }
            if (prefix <= 0xf7) {
                int len = prefix - 0xc0;
                int start = offset + 1;
                return new Decoded(Arrays.copyOfRange(input, offset, start + len), start + len);
            }
            int lenOfLen = prefix - 0xf7;
            int len = 0;
            for (int i = 0; i < lenOfLen; i++) len = (len << 8) + Byte.toUnsignedInt(input[offset + 1 + i]);
            int start = offset + 1 + lenOfLen;
            return new Decoded(Arrays.copyOfRange(input, offset, start + len), start + len);
        }

        private record Decoded(byte[] value, int next) {
        }
    }
}
