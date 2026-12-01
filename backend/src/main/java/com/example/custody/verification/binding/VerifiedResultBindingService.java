package com.example.custody.verification.binding;

import com.example.custody.chainsync.entity.ChainCheckpoint;
import com.example.custody.chainsync.entity.ChainSyncPolicy;
import com.example.custody.chainsync.repository.ChainCheckpointRepository;
import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.example.custody.network.RpcMethodClass;
import com.example.custody.network.RpcRequestDescriptor;
import com.example.custody.utxosync.entity.UtxoBlockHeader;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.repository.UtxoBlockHeaderRepository;
import com.example.custody.verification.dto.VerificationResponse;
import com.example.custody.verification.service.VerificationContext;
import com.example.custody.verification.service.VerificationService;
import com.example.custody.verification.service.VerifiedTipSnapshot;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.bouncycastle.jcajce.provider.digest.Keccak;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class VerifiedResultBindingService {
    private static final Set<String> ETH_STATE_METHODS = Set.of(
            "eth_getBalance", "eth_getCode", "eth_getStorageAt",
            "eth_getTransactionCount", "eth_getProof");
    private static final Set<String> ETH_TX_METHODS = Set.of(
            "eth_getTransactionReceipt", "eth_getTransactionByHash",
            "eth_getTransactionByBlockHashAndIndex", "eth_getTransactionByBlockNumberAndIndex");
    private static final Set<String> UNBOUND_DENIED = Set.of(
            "eth_call", "eth_estimateGas", "eth_getLogs",
            "web3_clientVersion",
            "gettxout",
            "getBalance", "getAccountInfo", "getTokenAccountBalance", "getMultipleAccounts",
            "getProgramAccounts", "getTokenAccountsByOwner", "getTokenAccountsByDelegate",
            "getSignatureStatuses", "getSignaturesForAddress", "simulateTransaction",
            "getVersion", "getEpochInfo");

    private final ObjectMapper mapper;
    private final VerificationService verificationService;
    private final BitcoinMerkleProofVerifier bitcoinProofs;
    private final BitcoinTxidHasher bitcoinTxids;
    private final EthereumAccountProofVerifier ethereumProofs;
    private final EthereumBlockTrieVerifier ethereumTries;
    private final EthereumHeaderSealVerifier ethereumHeaderSeal;
    private final EthereumTransactionDecoder ethereumTxDecoder;
    private final SolanaSignaturesCommitment solanaSignatures;
    private final UtxoBlockHeaderRepository bitcoinHeaders;
    private final ChainCheckpointRepository checkpoints;
    private final NetworkRpcAdapterRegistry networkAdapters;

    public JsonNode bind(String network, JsonNode request, JsonNode result, VerifiedTipSnapshot tip,
                         VerificationContext context, String requestId, Long deadlineEpochMs) {
        if (request == null || !request.path("method").isTextual()) return result;
        String method = request.path("method").asText();
        if (UNBOUND_DENIED.contains(method)) throw fail("UNBOUND_METHOD_NOT_ALLOWED");
        if (UtxoSyncPolicy.SUPPORTED_NETWORKS.contains(network))
            return bindBitcoin(network, method, request, result, context, requestId, deadlineEpochMs);
        if (ChainSyncPolicy.SUPPORTED_NETWORKS.contains(network) && network.startsWith("ETHEREUM"))
            return bindEthereum(network, method, request, result, tip, context, requestId, deadlineEpochMs);
        if (ChainSyncPolicy.SUPPORTED_NETWORKS.contains(network) && network.startsWith("SOLANA"))
            return bindSolana(network, method, request, result, tip, context, requestId, deadlineEpochMs);
        throw fail("UNBOUND_NETWORK_NOT_ALLOWED");
    }

    private JsonNode bindBitcoin(String network, String method, JsonNode request, JsonNode result,
                                 VerificationContext context, String requestId, Long deadline) {
        String normalized = method.toLowerCase(Locale.ROOT);
        if ("gettxoutproof".equals(normalized)) {
            if (!result.isTextual()) throw fail("BITCOIN_PROOF_RESULT_INVALID");
            String txid = firstTxid(request.path("params"));
            bindBitcoinProof(network, result.asText(), txid);
            return result;
        }
        if ("getrawtransaction".equals(normalized)) {
            String txid = request.path("params").isArray() && !request.path("params").isEmpty()
                    ? request.path("params").get(0).asText() : null;
            if (txid == null || txid.isBlank()) throw fail("BITCOIN_TXID_MISSING");
            String rawHex = extractRawTxHex(result);
            try {
                bitcoinTxids.requireTxidMatch(txid, rawHex);
            } catch (IllegalArgumentException error) {
                throw fail(error.getMessage());
            }
            JsonNode proofResult = secondary(network, getTxOutProofRequest(txid), context,
                    requestId + ":proof", deadline);
            if (!proofResult.isTextual()) throw fail("BITCOIN_PROOF_RESULT_INVALID");
            bindBitcoinProof(network, proofResult.asText(), txid);
            if (result.isObject()) return bindBitcoinVerboseRawTx(result, rawHex);
            return result;
        }
        if ("getblockcount".equals(normalized) || "getbestblockhash".equals(normalized)
                || "getblockhash".equals(normalized) || "getblockheader".equals(normalized))
            return result;
        if ("getblock".equals(normalized)) {
            bindBitcoinBlock(network, result);
            return result;
        }
        throw fail("UNBOUND_METHOD_NOT_ALLOWED");
    }

    private void bindBitcoinBlock(String network, JsonNode result) {
        if (result == null || result.isNull()) return;
        if (result.isTextual())
            throw fail("BITCOIN_GETBLOCK_REQUIRES_VERBOSE");
        if (!result.isObject()) throw fail("BITCOIN_BLOCK_RESULT_INVALID");
        String hash = textOrNull(result, "hash");
        if (hash == null || hash.isBlank()) throw fail("BITCOIN_BLOCK_HASH_MISSING");
        UtxoBlockHeader header = bitcoinHeaders
                .findByNetworkCodeAndBlockHashAndCanonicalTrue(network, hash.toLowerCase(Locale.ROOT))
                .orElseThrow(() -> fail("BITCOIN_HEADER_NOT_CANONICAL"));
        String merkle = textOrNull(result, "merkleroot");
        if (merkle == null || !header.getMerkleRoot().equalsIgnoreCase(merkle))
            throw fail("BITCOIN_BLOCK_MERKLE_MISMATCH");
        JsonNode txs = result.get("tx");
        if (txs == null || !txs.isArray() || txs.isEmpty())
            throw fail("BITCOIN_BLOCK_TXIDS_MISSING");
        List<String> txids = new ArrayList<>();
        for (JsonNode tx : txs) {
            if (tx.isTextual()) txids.add(tx.asText());
            else if (tx.isObject() && tx.path("txid").isTextual()) {
                String itemTxid = tx.path("txid").asText();
                if (tx.path("hex").isTextual()) {
                    try {
                        bitcoinTxids.requireTxidMatch(itemTxid, tx.path("hex").asText());
                    } catch (IllegalArgumentException error) {
                        throw fail(error.getMessage());
                    }
                } else {
                    throw fail("BITCOIN_GETBLOCK_FULL_TX_REQUIRES_HEX");
                }
                txids.add(itemTxid);
            } else throw fail("BITCOIN_BLOCK_TXID_INVALID");
        }
        try {
            String computed = bitcoinProofs.merkleRootFromTxids(txids);
            if (!header.getMerkleRoot().equalsIgnoreCase(computed))
                throw fail("BITCOIN_BLOCK_TX_MERKLE_MISMATCH");
        } catch (IllegalArgumentException error) {
            throw fail(error.getMessage());
        }
    }

    private JsonNode bindBitcoinVerboseRawTx(JsonNode result, String rawHex) {
        if (!result.isObject()) throw fail("BITCOIN_RAWTX_RESULT_INVALID");
        JsonNode vouts = result.get("vout");
        if (vouts == null || !vouts.isArray()) throw fail("BITCOIN_RAWTX_VOUT_MISSING");
        ObjectNode clean = result.deepCopy();
        // vin / fee / decoded addresses are unbound — strip after verifying sealed hex fields.
        clean.remove("vin");
        clean.remove("fee");
        ArrayNode cleanVouts = mapper.createArrayNode();
        for (int i = 0; i < vouts.size(); i++) {
            JsonNode vout = vouts.get(i);
            BitcoinTxidHasher.DecodedOutput decoded;
            try {
                decoded = bitcoinTxids.requireOutput(rawHex, i);
            } catch (IllegalArgumentException error) {
                throw fail(error.getMessage());
            }
            String scriptHex = null;
            if (vout.path("scriptPubKey").path("hex").isTextual())
                scriptHex = vout.path("scriptPubKey").path("hex").asText();
            if (scriptHex == null || !decoded.scriptHex().equalsIgnoreCase(strip0x(scriptHex)))
                throw fail("BITCOIN_RAWTX_SCRIPT_MISMATCH");
            if (vout.has("value")) {
                long sats = parseBtcValueToSats(vout.get("value"));
                if (sats != decoded.valueSats()) throw fail("BITCOIN_RAWTX_VALUE_MISMATCH");
            }
            ObjectNode out = mapper.createObjectNode();
            out.put("n", i);
            out.put("value", satsToBtcString(decoded.valueSats()));
            out.putObject("scriptPubKey").put("hex", decoded.scriptHex());
            cleanVouts.add(out);
        }
        clean.set("vout", cleanVouts);
        return clean;
    }

    private long parseBtcValueToSats(JsonNode value) {
        try {
            if (value == null || value.isNull()) throw fail("BITCOIN_RAWTX_VALUE_MISSING");
            BigDecimal btc = new BigDecimal(value.asText());
            return btc.movePointRight(8).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
        } catch (BindingException error) {
            throw error;
        } catch (Exception error) {
            throw fail("BITCOIN_RAWTX_VALUE_INVALID");
        }
    }

    private String satsToBtcString(long sats) {
        return BigDecimal.valueOf(sats, 8).stripTrailingZeros().toPlainString();
    }

    private String strip0x(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith("0x") ? normalized.substring(2) : normalized;
    }

    private JsonNode sanitizeEthReceipt(JsonNode receipt) {
        if (receipt == null || !receipt.isObject()) return receipt;
        ObjectNode clean = receipt.deepCopy();
        clean.remove("gasUsed");
        clean.remove("from");
        clean.remove("to");
        clean.remove("contractAddress");
        clean.remove("effectiveGasPrice");
        clean.remove("blobGasUsed");
        clean.remove("blobGasPrice");
        return clean;
    }

    private void bindBitcoinProof(String network, String proofHex, String txid) {
        String headerMerkle = extractMerkleFromHeader(proofHex);
        var inclusion = bitcoinProofs.verifyTxOutProof(proofHex, headerMerkle, txid);
        UtxoBlockHeader header = bitcoinHeaders
                .findByNetworkCodeAndBlockHashAndCanonicalTrue(
                        network, inclusion.blockHash().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> fail("BITCOIN_HEADER_NOT_CANONICAL"));
        if (!header.getMerkleRoot().equalsIgnoreCase(inclusion.merkleRoot()))
            throw fail("BITCOIN_CANONICAL_MERKLE_MISMATCH");
    }

    private JsonNode bindEthereum(String network, String method, JsonNode request, JsonNode result,
                                  VerifiedTipSnapshot tip, VerificationContext context,
                                  String requestId, Long deadline) {
        if (ETH_TX_METHODS.contains(method)) {
            if (result == null || result.isNull()) return result;
            if (!result.isObject()) throw fail("ETH_TX_RESULT_INVALID");
            String blockHash = textOrNull(result, "blockHash");
            if (blockHash == null) throw fail("ETH_TX_UNCONFIRMED");
            ChainCheckpoint checkpoint = checkpoints
                    .findByNetworkCodeAndCheckpointHash(network, blockHash.toLowerCase(Locale.ROOT))
                    .orElseThrow(() -> fail("ETH_TX_BLOCK_NOT_FINALIZED"));
            if (tip != null && checkpoint.getCheckpointHeight() > tip.tipHeight())
                throw fail("ETH_TX_ABOVE_VERIFIED_TIP");
            String expectedTxHash = ethRequestedTxHash(method, request);
            String actualTxHash = textOrNull(result, "transactionHash");
            if (actualTxHash == null) actualTxHash = textOrNull(result, "hash");
            if (expectedTxHash != null) {
                if (actualTxHash == null || !expectedTxHash.equalsIgnoreCase(actualTxHash))
                    throw fail("ETH_TX_HASH_MISMATCH");
            } else if (actualTxHash == null) {
                throw fail("ETH_TX_HASH_MISSING");
            }
            Integer requestedIndex = ethRequestedTxIndex(method, request);
            String receiptsRoot = requiredMetadata(checkpoint, "receiptsRoot");
            List<JsonNode> receipts = loadBlockReceipts(network, blockHash, context, requestId, deadline);
            try {
                ethereumTries.requireReceiptsRoot(receiptsRoot, receipts);
                JsonNode canonicalReceipt = ethereumTries.requireReceipt(receipts, actualTxHash);
                if (requestedIndex != null) {
                    int receiptIndex = parseEthIndex(textOrNull(canonicalReceipt, "transactionIndex"));
                    if (receiptIndex != requestedIndex)
                        throw fail("ETH_TX_INDEX_RECEIPT_MISMATCH");
                    String resultIndex = textOrNull(result, "transactionIndex");
                    if (resultIndex != null && parseEthIndex(resultIndex) != requestedIndex)
                        throw fail("ETH_TX_INDEX_MISMATCH");
                }
                if ("eth_getTransactionReceipt".equals(method)) {
                    ethereumTries.requireReceiptMatches(result, canonicalReceipt);
                    return sanitizeEthReceipt(result);
                }
                if (!blockHash.equalsIgnoreCase(textOrNull(canonicalReceipt, "blockHash")))
                    throw fail("ETH_TX_RECEIPT_BLOCK_MISMATCH");
                bindEthereumRawTransaction(network, actualTxHash, result, context, requestId, deadline);
            } catch (IllegalArgumentException error) {
                throw fail(error.getMessage());
            }
            return result;
        }
        if (ETH_STATE_METHODS.contains(method)) {
            if (tip == null || !tip.fresh()) throw fail("ETH_STATE_REQUIRES_FRESH_TIP");
            String blockTag = ethStateBlockTag(method, request, tip);
            ChainCheckpoint stateCheckpoint = resolveEthCheckpoint(network, blockTag, tip);
            if (stateCheckpoint.getCheckpointHeight() > tip.tipHeight())
                throw fail("ETH_STATE_ABOVE_VERIFIED_TIP");
            String stateRoot = requiredMetadata(stateCheckpoint, "stateRoot");
            String address = extractEthAddress(method, request);
            String storageKey = "eth_getStorageAt".equals(method)
                    ? request.path("params").path(1).asText(null) : null;
            if ("eth_getStorageAt".equals(method) && (storageKey == null || storageKey.isBlank()))
                throw fail("ETH_STORAGE_KEY_MISSING");
            String proofBlockTag = "0x" + Long.toHexString(stateCheckpoint.getCheckpointHeight());
            JsonNode proof = "eth_getProof".equals(method)
                    ? result
                    : secondary(network, ethGetProofRequest(address, proofBlockTag,
                    storageKey == null ? List.of() : List.of(storageKey)), context,
                    requestId + ":account-proof", deadline);
            var account = ethereumProofs.verifyAccountProof(stateRoot, address, proof);
            if ("eth_getBalance".equals(method)) {
                if (!parseQuantity(result.asText()).equals(account.balance()))
                    throw fail("ETH_BALANCE_PROOF_MISMATCH");
            }
            if ("eth_getTransactionCount".equals(method)) {
                if (!parseQuantity(result.asText()).equals(account.nonce()))
                    throw fail("ETH_NONCE_PROOF_MISMATCH");
            }
            if ("eth_getCode".equals(method)) {
                try {
                    ethereumProofs.verifyCodeMatches(account.codeHash(), result.asText());
                } catch (IllegalArgumentException error) {
                    throw fail(error.getMessage());
                }
            }
            if ("eth_getStorageAt".equals(method)) {
                BigInteger proven;
                try {
                    proven = ethereumProofs.verifyStorageProof(account.storageRoot(), storageKey, proof);
                } catch (IllegalArgumentException error) {
                    throw fail(error.getMessage());
                }
                if (!parseQuantity(result.asText()).equals(proven))
                    throw fail("ETH_STORAGE_VALUE_MISMATCH");
            }
            if ("eth_getProof".equals(method)) {
                JsonNode storageProofs = result.get("storageProof");
                if (storageProofs != null && storageProofs.isArray()) {
                    for (JsonNode entry : storageProofs) {
                        if (entry == null || !entry.isObject() || !entry.path("key").isTextual())
                            throw fail("ETH_STORAGE_PROOF_ENTRY_INVALID");
                        try {
                            ethereumProofs.verifyStorageProof(account.storageRoot(),
                                    entry.path("key").asText(), result);
                        } catch (IllegalArgumentException error) {
                            throw fail(error.getMessage());
                        }
                    }
                }
                JsonNode requestedKeys = request.path("params").path(1);
                if (requestedKeys.isArray()) {
                    for (JsonNode keyNode : requestedKeys) {
                        if (!keyNode.isTextual()) throw fail("ETH_STORAGE_KEY_MISSING");
                        try {
                            ethereumProofs.verifyStorageProof(account.storageRoot(), keyNode.asText(), result);
                        } catch (IllegalArgumentException error) {
                            throw fail(error.getMessage());
                        }
                    }
                }
            }
            return result;
        }
        if ("eth_getBlockByHash".equals(method) || "eth_getBlockByNumber".equals(method)) {
            if (result == null || result.isNull()) return result;
            if (!result.isObject()) throw fail("ETH_BLOCK_RESULT_INVALID");
            String hash = textOrNull(result, "hash");
            if (hash == null) throw fail("ETH_BLOCK_HASH_MISSING");
            ChainCheckpoint checkpoint = checkpoints
                    .findByNetworkCodeAndCheckpointHash(network, hash.toLowerCase(Locale.ROOT))
                    .orElseThrow(() -> fail("ETH_BLOCK_NOT_IN_VERIFIED_STORE"));
            try {
                ethereumHeaderSeal.verify(result);
            } catch (IllegalArgumentException error) {
                throw fail(error.getMessage());
            }
            if (!hash.equalsIgnoreCase(checkpoint.getCheckpointHash()))
                throw fail("ETH_BLOCK_HASH_MISMATCH");
            if (!requiredMetadata(checkpoint, "stateRoot")
                    .equalsIgnoreCase(textOrNull(result, "stateRoot")))
                throw fail("ETH_BLOCK_STATE_ROOT_MISMATCH");
            if (!requiredMetadata(checkpoint, "receiptsRoot")
                    .equalsIgnoreCase(textOrNull(result, "receiptsRoot")))
                throw fail("ETH_BLOCK_RECEIPTS_ROOT_MISMATCH");
            if (!requiredMetadata(checkpoint, "transactionsRoot")
                    .equalsIgnoreCase(textOrNull(result, "transactionsRoot")))
                throw fail("ETH_BLOCK_TX_ROOT_MISMATCH");
            JsonNode transactions = result.get("transactions");
            if (transactions != null && transactions.isArray()) {
                for (JsonNode tx : transactions) {
                    if (tx != null && tx.isObject())
                        throw fail("ETH_BLOCK_FULL_TX_UNBOUND");
                }
            }
            return result;
        }
        if ("eth_blockNumber".equals(method))
            return result;
        if ("eth_chainId".equals(method) || "net_version".equals(method))
            return bindEthIdentity(network, method, result);
        throw fail("UNBOUND_METHOD_NOT_ALLOWED");
    }

    private JsonNode bindEthIdentity(String network, String method, JsonNode result) {
        String expected = networkAdapters.canonicalIdentity(network);
        if (expected == null || expected.isBlank()) throw fail("ETH_IDENTITY_UNKNOWN");
        if (result == null || !result.isTextual()) throw fail("ETH_IDENTITY_RESULT_INVALID");
        String actual = result.asText().trim();
        if ("eth_chainId".equals(method)) {
            if (!normalizeHexQuantity(expected).equalsIgnoreCase(normalizeHexQuantity(actual)))
                throw fail("ETH_CHAIN_ID_MISMATCH");
            return result;
        }
        // net_version is typically decimal chain id
        String expectedDecimal = hexQuantityToDecimal(expected);
        String actualNormalized = actual.startsWith("0x") || actual.startsWith("0X")
                ? hexQuantityToDecimal(actual) : actual.replaceFirst("^0+(?!$)", "");
        if (!expectedDecimal.equals(actualNormalized))
            throw fail("ETH_NET_VERSION_MISMATCH");
        return result;
    }

    private String normalizeHexQuantity(String value) {
        String normalized = strip0x(value);
        if (normalized.isBlank()) return "0x0";
        normalized = normalized.replaceFirst("^0+(?!$)", "");
        return "0x" + normalized.toLowerCase(Locale.ROOT);
    }

    private String hexQuantityToDecimal(String value) {
        return new BigInteger(strip0x(value).isBlank() ? "0" : strip0x(value), 16).toString();
    }

    private JsonNode bindSolana(String network, String method, JsonNode request, JsonNode result,
                                VerifiedTipSnapshot tip, VerificationContext context,
                                String requestId, Long deadline) {
        if ("getTransaction".equals(method)) {
            if (result == null || result.isNull()) return result;
            if (!result.isObject()) throw fail("SOLANA_TX_RESULT_INVALID");
            if (!result.has("slot") || !result.get("slot").canConvertToLong())
                throw fail("SOLANA_TX_SLOT_MISSING");
            long slot = result.get("slot").longValue();
            if (tip == null || slot > tip.tipHeight()) throw fail("SOLANA_TX_ABOVE_VERIFIED_TIP");
            ChainCheckpoint checkpoint = checkpoints.findByNetworkCodeAndCheckpointHeight(network, slot)
                    .orElseThrow(() -> fail("SOLANA_TX_SLOT_NOT_FINALIZED"));
            String signature = request.path("params").path(0).asText(null);
            if (signature == null || signature.isBlank()) throw fail("SOLANA_TX_SIGNATURE_MISSING");
            JsonNode block = secondary(network, solanaGetBlockRequest(slot), context,
                    requestId + ":block", deadline);
            if (block == null || !block.isObject()) throw fail("SOLANA_BLOCK_RESULT_INVALID");
            requireSolanaBlockCommitment(checkpoint, block);
            JsonNode blockTx;
            try {
                blockTx = solanaSignatures.requireTransaction(block, signature);
            } catch (IllegalArgumentException error) {
                throw fail(error.getMessage());
            }
            bindSolanaTransactionToBlock(result, blockTx, slot, checkpoint.getCheckpointHash());
            try {
                solanaSignatures.requireMessageMatch(result, blockTx);
            } catch (IllegalArgumentException error) {
                throw fail(error.getMessage());
            }
            bindSolanaExecutionMeta(result, blockTx);
            return result;
        }
        if ("getBlock".equals(method)) {
            if (result == null || result.isNull()) return result;
            long slot = result.path("slot").canConvertToLong() ? result.path("slot").longValue() : -1;
            if (slot < 0 && request.path("params").path(0).canConvertToLong())
                slot = request.path("params").path(0).longValue();
            if (slot < 0) throw fail("SOLANA_BLOCK_SLOT_MISSING");
            ChainCheckpoint checkpoint = checkpoints.findByNetworkCodeAndCheckpointHeight(network, slot)
                    .orElseThrow(() -> fail("SOLANA_BLOCK_NOT_IN_VERIFIED_STORE"));
            requireSolanaBlockCommitment(checkpoint, result);
            return result;
        }
        if ("getSlot".equals(method)) {
            if (tip == null) throw fail("SOLANA_TIP_MISSING");
            if (result == null || !result.canConvertToLong()) throw fail("SOLANA_SLOT_RESULT_INVALID");
            if (result.longValue() != tip.tipHeight()) throw fail("SOLANA_SLOT_TIP_MISMATCH");
            return result;
        }
        if ("getBlockHeight".equals(method)) {
            if (tip == null) throw fail("SOLANA_TIP_MISSING");
            ChainCheckpoint tipCheckpoint = checkpoints
                    .findByNetworkCodeAndCheckpointHash(network, tip.tipHash())
                    .or(() -> checkpoints.findByNetworkCodeAndCheckpointHeight(network, tip.tipHeight()))
                    .orElseThrow(() -> fail("SOLANA_TIP_CHECKPOINT_MISSING"));
            if (tipCheckpoint.getBlockHeight() == null)
                throw fail("SOLANA_BLOCK_HEIGHT_UNAVAILABLE");
            if (result == null || !result.canConvertToLong())
                throw fail("SOLANA_BLOCK_HEIGHT_RESULT_INVALID");
            if (result.longValue() != tipCheckpoint.getBlockHeight())
                throw fail("SOLANA_BLOCK_HEIGHT_MISMATCH");
            return result;
        }
        if ("getGenesisHash".equals(method)) {
            String expected = networkAdapters.canonicalIdentity(network);
            if (expected == null || expected.isBlank()) throw fail("SOLANA_GENESIS_UNKNOWN");
            if (result == null || !result.isTextual()) throw fail("SOLANA_GENESIS_RESULT_INVALID");
            if (!expected.equals(result.asText())) throw fail("SOLANA_GENESIS_MISMATCH");
            return result;
        }
        throw fail("UNBOUND_METHOD_NOT_ALLOWED");
    }

    private void requireSolanaBlockCommitment(ChainCheckpoint checkpoint, JsonNode block) {
        String blockhash = textOrNull(block, "blockhash");
        if (blockhash == null || blockhash.isBlank())
            throw fail("SOLANA_BLOCKHASH_MISSING");
        if (!checkpoint.getCheckpointHash().equals(blockhash))
            throw fail("SOLANA_BLOCKHASH_MISMATCH");
        String expected = requiredMetadata(checkpoint, "signaturesCommitment",
                "SOLANA_SIGNATURES_COMMITMENT_MISSING");
        try {
            String actual = solanaSignatures.fromBlock(block);
            if (!expected.equalsIgnoreCase(actual))
                throw fail("SOLANA_SIGNATURES_COMMITMENT_MISMATCH");
            String expectedTx = optionalMetadata(checkpoint, "transactionsCommitment");
            if (expectedTx != null && !expectedTx.isBlank()) {
                String actualTx = solanaSignatures.transactionsCommitmentFromBlock(block);
                if (!expectedTx.equalsIgnoreCase(actualTx))
                    throw fail("SOLANA_TRANSACTIONS_COMMITMENT_MISMATCH");
            }
        } catch (BindingException error) {
            throw error;
        } catch (IllegalArgumentException error) {
            throw fail(error.getMessage());
        }
    }

    private String optionalMetadata(ChainCheckpoint checkpoint, String field) {
        try {
            JsonNode metadata = mapper.readTree(checkpoint.getMetadataJson());
            if (metadata == null || !metadata.has(field) || metadata.get(field).isNull())
                return null;
            return metadata.get(field).asText(null);
        } catch (Exception error) {
            return null;
        }
    }

    private void bindSolanaTransactionToBlock(JsonNode result, JsonNode blockTx, long slot, String blockhash) {
        if (result.path("slot").longValue() != slot)
            throw fail("SOLANA_TX_SLOT_MISMATCH");
        if (result.has("blockhash") && result.path("blockhash").isTextual()
                && !blockhash.equals(result.path("blockhash").asText()))
            throw fail("SOLANA_TX_BLOCKHASH_MISMATCH");
        JsonNode resultSigs = result.path("transaction").path("signatures");
        if (resultSigs.isArray() && !resultSigs.isEmpty()) {
            List<String> fromResult = new ArrayList<>();
            resultSigs.forEach(sig -> {
                if (sig.isTextual()) fromResult.add(sig.asText());
            });
            List<String> fromBlock = new ArrayList<>();
            JsonNode blockSigs = blockTx.path("transaction").path("signatures");
            if (blockSigs.isArray()) blockSigs.forEach(sig -> {
                if (sig.isTextual()) fromBlock.add(sig.asText());
            });
            if (blockSigs.isMissingNode() || blockSigs.isEmpty()) {
                if (blockTx.isArray()) blockTx.forEach(sig -> {
                    if (sig.isTextual()) fromBlock.add(sig.asText());
                });
                else if (blockTx.path("signatures").isArray())
                    blockTx.path("signatures").forEach(sig -> {
                        if (sig.isTextual()) fromBlock.add(sig.asText());
                    });
            }
            if (fromBlock.isEmpty() || !fromResult.equals(fromBlock))
                throw fail("SOLANA_TX_SIGNATURES_MISMATCH");
        }
    }

    private void bindSolanaExecutionMeta(JsonNode result, JsonNode blockTx) {
        JsonNode resultMeta = result.get("meta");
        JsonNode blockMeta = blockTx.get("meta");
        if (resultMeta == null || resultMeta.isNull()) {
            if (blockMeta != null && !blockMeta.isNull())
                throw fail("SOLANA_TX_META_MISSING");
            return;
        }
        if (blockMeta == null || blockMeta.isNull())
            throw fail("SOLANA_TX_META_NOT_IN_BLOCK");
        if (!solanaErrEqual(resultMeta.get("err"), blockMeta.get("err")))
            throw fail("SOLANA_TX_ERR_MISMATCH");
        if (resultMeta.has("status") || blockMeta.has("status")) {
            if (!resultMeta.path("status").equals(blockMeta.path("status")))
                throw fail("SOLANA_TX_STATUS_MISMATCH");
        }
        if (resultMeta.has("fee") && blockMeta.has("fee")
                && resultMeta.get("fee").canConvertToLong() && blockMeta.get("fee").canConvertToLong()
                && resultMeta.get("fee").longValue() != blockMeta.get("fee").longValue())
            throw fail("SOLANA_TX_FEE_MISMATCH");
        for (String field : List.of("preBalances", "postBalances", "preTokenBalances",
                "postTokenBalances", "innerInstructions", "logMessages", "loadedAddresses",
                "computeUnitsConsumed")) {
            if ((resultMeta.has(field) || blockMeta.has(field))
                    && !resultMeta.path(field).equals(blockMeta.path(field)))
                throw fail("SOLANA_TX_META_FIELD_MISMATCH");
        }
    }

    private boolean solanaErrEqual(JsonNode left, JsonNode right) {
        boolean leftNull = left == null || left.isNull();
        boolean rightNull = right == null || right.isNull();
        if (leftNull && rightNull) return true;
        if (leftNull || rightNull) return false;
        return left.equals(right);
    }

    private List<JsonNode> loadBlockReceipts(String network, String blockHash, VerificationContext context,
                                             String requestId, Long deadline) {
        try {
            return toList(secondary(network, ethBlockReceiptsRequest(blockHash), context,
                    requestId + ":receipts", deadline));
        } catch (BindingException primary) {
            JsonNode block = secondary(network, ethGetBlockByHashRequest(blockHash, true), context,
                    requestId + ":block-txs", deadline);
            JsonNode txs = block.path("transactions");
            if (!txs.isArray() || txs.isEmpty()) throw fail("ETH_RECEIPTS_FALLBACK_EMPTY");
            List<JsonNode> receipts = new ArrayList<>();
            for (JsonNode tx : txs) {
                String txHash = tx.isTextual() ? tx.asText() : textOrNull(tx, "hash");
                if (txHash == null) throw fail("ETH_RECEIPTS_FALLBACK_TX_HASH");
                receipts.add(secondary(network, ethGetTransactionReceiptRequest(txHash), context,
                        requestId + ":receipt:" + txHash, deadline));
            }
            return receipts;
        }
    }

    private void bindEthereumRawTransaction(String network, String txHash, JsonNode result,
                                            VerificationContext context, String requestId, Long deadline) {
        JsonNode raw = secondary(network, ethGetRawTransactionRequest(txHash), context,
                requestId + ":rawtx", deadline);
        if (raw == null || !raw.isTextual()) throw fail("ETH_RAWTX_RESULT_INVALID");
        String actual = "0x" + HexFormat.of().formatHex(keccak(hexBytes(raw.asText())));
        if (!actual.equalsIgnoreCase(txHash)) throw fail("ETH_TX_RAW_HASH_MISMATCH");
        if (result.has("hash") && !txHash.equalsIgnoreCase(result.path("hash").asText()))
            throw fail("ETH_TX_HASH_MISMATCH");
        try {
            var decoded = ethereumTxDecoder.decode(raw.asText());
            ethereumTxDecoder.requireMatches(new EthereumTransactionDecoder.JsonNodeFields(
                    textOrNull(result, "from"),
                    textOrNull(result, "to"),
                    textOrNull(result, "value"),
                    textOrNull(result, "input") != null ? textOrNull(result, "input")
                            : textOrNull(result, "data"),
                    textOrNull(result, "nonce"),
                    textOrNull(result, "gas"),
                    textOrNull(result, "gasPrice"),
                    textOrNull(result, "maxFeePerGas"),
                    textOrNull(result, "maxPriorityFeePerGas"),
                    textOrNull(result, "chainId"),
                    textOrNull(result, "type")), decoded);
        } catch (IllegalArgumentException error) {
            throw fail(error.getMessage());
        }
    }

    private Integer ethRequestedTxIndex(String method, JsonNode request) {
        if (!"eth_getTransactionByBlockHashAndIndex".equals(method)
                && !"eth_getTransactionByBlockNumberAndIndex".equals(method))
            return null;
        JsonNode params = request.path("params");
        if (!params.isArray() || params.size() < 2)
            throw fail("ETH_TX_INDEX_MISSING");
        return parseEthIndex(params.get(1).asText(null));
    }

    private int parseEthIndex(String value) {
        if (value == null || value.isBlank())
            throw fail("ETH_TX_INDEX_MISSING");
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("0x"))
            return new BigInteger(normalized.substring(2), 16).intValueExact();
        return Integer.parseInt(normalized);
    }

    private String ethStateBlockTag(String method, JsonNode request, VerifiedTipSnapshot tip) {
        JsonNode params = request.path("params");
        int index = "eth_getStorageAt".equals(method) || "eth_getProof".equals(method) ? 2 : 1;
        if (!params.isArray() || params.size() <= index || !params.get(index).isTextual())
            return tip.tipHeightHex();
        return params.get(index).asText();
    }

    private ChainCheckpoint resolveEthCheckpoint(String network, String blockTag, VerifiedTipSnapshot tip) {
        if (blockTag == null || blockTag.isBlank())
            throw fail("ETH_BLOCK_TAG_MISSING");
        String tag = blockTag.trim().toLowerCase(Locale.ROOT);
        if ("latest".equals(tag) || "safe".equals(tag) || "pending".equals(tag) || "finalized".equals(tag))
            return checkpoints.findByNetworkCodeAndCheckpointHash(network, tip.tipHash().toLowerCase(Locale.ROOT))
                    .or(() -> checkpoints.findByNetworkCodeAndCheckpointHeight(network, tip.tipHeight()))
                    .orElseThrow(() -> fail("ETH_TIP_CHECKPOINT_MISSING"));
        if (tag.startsWith("0x") && tag.length() == 66)
            return checkpoints.findByNetworkCodeAndCheckpointHash(network, tag)
                    .orElseThrow(() -> fail("ETH_STATE_BLOCK_NOT_FINALIZED"));
        if (tag.startsWith("0x")) {
            long height = Long.parseUnsignedLong(tag.substring(2), 16);
            return checkpoints.findByNetworkCodeAndCheckpointHeight(network, height)
                    .orElseThrow(() -> fail("ETH_STATE_BLOCK_NOT_FINALIZED"));
        }
        throw fail("ETH_BLOCK_TAG_INVALID");
    }

    private JsonNode secondary(String network, String payload, VerificationContext context,
                               String requestId, Long deadline) {
        try {
            JsonNode request = mapper.readTree(payload);
            RpcRequestDescriptor descriptor = new RpcRequestDescriptor(
                    List.of(request.path("method").asText()),
                    RpcMethodClass.READ_STABLE, false, true, false, false);
            VerificationResponse verified = verificationService.verify(
                    network, payload, descriptor, requestId, deadline, context);
            if (!"VERIFIED".equals(verified.status()) || verified.result() == null)
                throw fail("SECONDARY_PROOF_QUORUM_FAILED");
            return verified.result();
        } catch (BindingException error) {
            throw error;
        } catch (Exception error) {
            throw fail("SECONDARY_PROOF_QUORUM_FAILED");
        }
    }

    private String extractMerkleFromHeader(String proofHex) {
        byte[] proof = HexFormat.of().parseHex(proofHex);
        if (proof.length < 80) throw fail("BITCOIN_PROOF_TRUNCATED");
        byte[] merkle = Arrays.copyOfRange(proof, 36, 68);
        byte[] reversed = new byte[32];
        for (int i = 0; i < 32; i++) reversed[i] = merkle[31 - i];
        return HexFormat.of().formatHex(reversed);
    }

    private String firstTxid(JsonNode params) {
        if (!params.isArray() || params.isEmpty()) throw fail("BITCOIN_TXID_MISSING");
        JsonNode first = params.get(0);
        if (first.isArray() && !first.isEmpty() && first.get(0).isTextual()) return first.get(0).asText();
        if (first.isTextual()) return first.asText();
        throw fail("BITCOIN_TXID_MISSING");
    }

    private String getTxOutProofRequest(String txid) {
        try {
            ObjectNode request = mapper.createObjectNode();
            request.put("jsonrpc", "2.0");
            request.put("id", "proof");
            request.put("method", "gettxoutproof");
            ArrayNode params = request.putArray("params");
            ArrayNode txids = params.addArray();
            txids.add(txid);
            return mapper.writeValueAsString(request);
        } catch (Exception error) {
            throw fail("BITCOIN_PROOF_REQUEST_INVALID");
        }
    }

    private String ethGetProofRequest(String address, String blockTag) {
        return ethGetProofRequest(address, blockTag, List.of());
    }

    private String ethGetProofRequest(String address, String blockTag, List<String> storageKeys) {
        try {
            ObjectNode request = mapper.createObjectNode();
            request.put("jsonrpc", "2.0");
            request.put("id", "account-proof");
            request.put("method", "eth_getProof");
            ArrayNode params = request.putArray("params");
            params.add(address);
            ArrayNode keys = params.addArray();
            storageKeys.forEach(keys::add);
            params.add(blockTag);
            return mapper.writeValueAsString(request);
        } catch (Exception error) {
            throw fail("ETH_PROOF_REQUEST_INVALID");
        }
    }

    private String extractRawTxHex(JsonNode result) {
        if (result != null && result.isTextual()) return result.asText();
        if (result != null && result.isObject() && result.path("hex").isTextual())
            return result.path("hex").asText();
        throw fail("BITCOIN_RAWTX_RESULT_INVALID");
    }

    private String ethRequestedTxHash(String method, JsonNode request) {
        if (!"eth_getTransactionReceipt".equals(method) && !"eth_getTransactionByHash".equals(method))
            return null;
        JsonNode params = request.path("params");
        if (!params.isArray() || params.isEmpty() || !params.get(0).isTextual())
            throw fail("ETH_TX_HASH_MISSING");
        return params.get(0).asText();
    }

    private String ethBlockReceiptsRequest(String blockHash) {
        try {
            ObjectNode request = mapper.createObjectNode();
            request.put("jsonrpc", "2.0");
            request.put("id", "receipts");
            request.put("method", "eth_getBlockReceipts");
            request.putArray("params").add(blockHash);
            return mapper.writeValueAsString(request);
        } catch (Exception error) {
            throw fail("ETH_RECEIPTS_REQUEST_INVALID");
        }
    }

    private String ethGetBlockByHashRequest(String blockHash, boolean fullTx) {
        try {
            ObjectNode request = mapper.createObjectNode();
            request.put("jsonrpc", "2.0");
            request.put("id", "block");
            request.put("method", "eth_getBlockByHash");
            ArrayNode params = request.putArray("params");
            params.add(blockHash);
            params.add(fullTx);
            return mapper.writeValueAsString(request);
        } catch (Exception error) {
            throw fail("ETH_BLOCK_REQUEST_INVALID");
        }
    }

    private String ethGetTransactionReceiptRequest(String txHash) {
        try {
            ObjectNode request = mapper.createObjectNode();
            request.put("jsonrpc", "2.0");
            request.put("id", "receipt");
            request.put("method", "eth_getTransactionReceipt");
            request.putArray("params").add(txHash);
            return mapper.writeValueAsString(request);
        } catch (Exception error) {
            throw fail("ETH_RECEIPT_REQUEST_INVALID");
        }
    }

    private String ethGetRawTransactionRequest(String txHash) {
        try {
            ObjectNode request = mapper.createObjectNode();
            request.put("jsonrpc", "2.0");
            request.put("id", "rawtx");
            request.put("method", "eth_getRawTransactionByHash");
            request.putArray("params").add(txHash);
            return mapper.writeValueAsString(request);
        } catch (Exception error) {
            throw fail("ETH_RAWTX_REQUEST_INVALID");
        }
    }

    private byte[] hexBytes(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("0x")) normalized = normalized.substring(2);
        if ((normalized.length() & 1) == 1) normalized = "0" + normalized;
        return HexFormat.of().parseHex(normalized);
    }

    private byte[] keccak(byte[] input) {
        return new Keccak.Digest256().digest(input);
    }

    private String solanaGetBlockRequest(long slot) {
        try {
            ObjectNode request = mapper.createObjectNode();
            request.put("jsonrpc", "2.0");
            request.put("id", "block");
            request.put("method", "getBlock");
            ArrayNode params = request.putArray("params");
            params.add(slot);
            ObjectNode config = params.addObject();
            config.put("commitment", "finalized");
            config.put("transactionDetails", "full");
            config.put("rewards", false);
            config.put("maxSupportedTransactionVersion", 0);
            return mapper.writeValueAsString(request);
        } catch (Exception error) {
            throw fail("SOLANA_BLOCK_REQUEST_INVALID");
        }
    }

    private List<JsonNode> toList(JsonNode node) {
        if (node == null || node.isNull()) throw fail("ETH_RECEIPTS_RESULT_INVALID");
        if (!node.isArray()) throw fail("ETH_RECEIPTS_RESULT_INVALID");
        List<JsonNode> values = new java.util.ArrayList<>();
        node.forEach(values::add);
        return values;
    }

    private String extractEthAddress(String method, JsonNode request) {
        JsonNode params = request.path("params");
        if (!params.isArray() || params.isEmpty()) throw fail("ETH_ADDRESS_MISSING");
        return params.get(0).asText();
    }

    private String requiredMetadata(ChainCheckpoint checkpoint, String field) {
        return requiredMetadata(checkpoint, field, "ETH_STATE_ROOT_MISSING");
    }

    private String requiredMetadata(ChainCheckpoint checkpoint, String field, String missingCode) {
        try {
            JsonNode metadata = mapper.readTree(checkpoint.getMetadataJson());
            JsonNode value = metadata.get(field);
            if (value == null || !value.isTextual()) throw fail(missingCode);
            return value.asText();
        } catch (BindingException error) {
            throw error;
        } catch (Exception error) {
            throw fail(missingCode);
        }
    }

    private String textOrNull(JsonNode node, String field) {
        if (node == null || !node.isObject()) return null;
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private BigInteger parseQuantity(String value) {
        String normalized = value == null ? "0x0" : value.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("0x")) normalized = normalized.substring(2);
        if (normalized.isBlank()) return BigInteger.ZERO;
        return new BigInteger(normalized, 16);
    }

    private BindingException fail(String code) {
        return new BindingException(code);
    }

    public static class BindingException extends RuntimeException {
        public BindingException(String code) {
            super(code);
        }
    }
}
