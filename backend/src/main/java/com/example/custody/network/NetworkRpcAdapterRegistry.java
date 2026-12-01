package com.example.custody.network;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Network-specific RPC behavior used by health checks and gateway authorization.
 */
@Component
@RequiredArgsConstructor
public class NetworkRpcAdapterRegistry {
    private static final List<NetworkDefinition> NETWORKS = List.of(
            new NetworkDefinition("BITCOIN_MAINNET", "Bitcoin", "BITCOIN_JSON_RPC"),
            new NetworkDefinition("BITCOIN_TESTNET3", "Bitcoin Testnet3", "BITCOIN_JSON_RPC"),
            new NetworkDefinition("BITCOIN_TESTNET4", "Bitcoin Testnet4", "BITCOIN_JSON_RPC"),
            new NetworkDefinition("BITCOIN_SIGNET", "Bitcoin Signet", "BITCOIN_JSON_RPC"),
            new NetworkDefinition("DOGECOIN_MAINNET", "Dogecoin", "BITCOIN_JSON_RPC"),
            new NetworkDefinition("LITECOIN_MAINNET", "Litecoin", "BITCOIN_JSON_RPC"),
            new NetworkDefinition("ETHEREUM_MAINNET", "Ethereum", "EVM_JSON_RPC"),
            new NetworkDefinition("ETHEREUM_SEPOLIA", "Ethereum Sepolia", "EVM_JSON_RPC"),
            new NetworkDefinition("ETHEREUM_HOODI", "Ethereum Hoodi", "EVM_JSON_RPC"),
            new NetworkDefinition("BASE_MAINNET", "Base", "EVM_JSON_RPC"),
            new NetworkDefinition("AVALANCHE_C_MAINNET", "Avalanche C-Chain", "EVM_JSON_RPC"),
            new NetworkDefinition("SOLANA_MAINNET", "Solana", "SOLANA_JSON_RPC"),
            new NetworkDefinition("SOLANA_DEVNET", "Solana Devnet", "SOLANA_JSON_RPC"),
            new NetworkDefinition("XRPL_MAINNET", "XRP Ledger", "XRPL_JSON_RPC"),
            new NetworkDefinition("CARDANO_MAINNET", "Cardano via Ogmios", "OGMIOS_JSON_RPC"),
            new NetworkDefinition("POLKADOT_MAINNET", "Polkadot / Substrate", "SUBSTRATE_JSON_RPC")
    );
    private static final Map<String, String> CANONICAL_IDENTITIES = Map.ofEntries(
            Map.entry("ETHEREUM_MAINNET", "0x1"),
            Map.entry("ETHEREUM_SEPOLIA", "0xaa36a7"),
            Map.entry("ETHEREUM_HOODI", "0x88bb0"),
            Map.entry("BASE_MAINNET", "0x2105"),
            Map.entry("AVALANCHE_C_MAINNET", "0xa86a"),
            Map.entry("BITCOIN_MAINNET", "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f"),
            Map.entry("BITCOIN_TESTNET3", "000000000933ea01ad0ee984209779baaec3ced90fa3f408719526f8d77f4943"),
            Map.entry("BITCOIN_TESTNET4", "00000000da84f2bafbbc53dee25a72ae507ff4914b867c565be350b0da8bf043"),
            Map.entry("DOGECOIN_MAINNET", "1a91e3dace36e2be3bf030a65679fe821aa1d6ef92e7c9902eb318182c355691"),
            Map.entry("LITECOIN_MAINNET", "12a765e31ffd4059bada1e25190f6e98c99d9714d334efa41a195a7e7e04bfe2"),
            Map.entry("SOLANA_MAINNET", "5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d"),
            Map.entry("SOLANA_DEVNET", "EtWTRABZaYq6iMfeYKouRu166VU2xqa1")
    );

    private final ObjectMapper objectMapper;

    public List<NetworkDefinition> networks() {
        return NETWORKS;
    }

    public boolean supports(String networkCode) {
        return networkCode != null && NETWORKS.stream().anyMatch(network -> network.code().equalsIgnoreCase(networkCode.trim()));
    }

    public String canonicalCode(String networkCode) {
        String normalized = normalize(networkCode == null ? "" : networkCode.trim());
        return NETWORKS.stream().map(NetworkDefinition::code).filter(normalized::equals)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unsupported network code"));
    }

    public String canonicalIdentity(String networkCode) {
        return CANONICAL_IDENTITIES.get(canonicalCode(networkCode));
    }

    public String chainIdentityRequest(String networkCode) {
        String code = canonicalCode(networkCode);
        if (isEvm(code)) return rpc("eth_chainId", "[]");
        if (isBitcoinFamily(code)) return rpc("getblockhash", "[0]");
        if (code.startsWith("SOLANA")) return rpc("getGenesisHash", "[]");
        if (code.startsWith("POLKADOT") || code.startsWith("SUBSTRATE")) return rpc("chain_getBlockHash", "[0]");
        return null;
    }

    public String extractChainIdentity(String networkCode, JsonNode response) {
        JsonNode result = response.path("result");
        if (result.isMissingNode() || result.isNull() || result.isContainerNode()) {
            throw new IllegalStateException("RPC result did not contain a chain identity");
        }
        String identity = result.asText();
        return isEvm(canonicalCode(networkCode)) ? identity.toLowerCase(Locale.ROOT) : identity;
    }

    public boolean heightRepresentsFinality(String networkCode) {
        String code = canonicalCode(networkCode);
        return code.startsWith("SOLANA") || code.startsWith("XRPL") || code.startsWith("CARDANO");
    }

    public String finalizedHeadRequest(String networkCode) {
        String code = canonicalCode(networkCode);
        if (isEvm(code)) return rpc("eth_getBlockByNumber", "[\"finalized\",false]");
        if (code.startsWith("POLKADOT") || code.startsWith("SUBSTRATE"))
            return rpc("chain_getFinalizedHead", "[]");
        return null;
    }

    public String finalizedHeaderRequest(String networkCode, JsonNode finalizedHeadResponse) {
        String code = canonicalCode(networkCode);
        if (code.startsWith("POLKADOT") || code.startsWith("SUBSTRATE")) {
            JsonNode hash = finalizedHeadResponse.path("result");
            if (!hash.isTextual()) throw new IllegalStateException("Finalized head did not contain a hash");
            try {
                return rpc("chain_getHeader", "[" + objectMapper.writeValueAsString(hash.asText()) + "]");
            } catch (Exception error) {
                throw new IllegalStateException("Could not build finalized header request", error);
            }
        }
        return null;
    }

    public Long extractFinalizedHeight(String networkCode, JsonNode finalizedHeadResponse, JsonNode headerResponse) {
        String code = canonicalCode(networkCode);
        JsonNode number = code.startsWith("POLKADOT") || code.startsWith("SUBSTRATE")
                ? headerResponse.path("result").path("number")
                : finalizedHeadResponse.path("result").path("number");
        return parseRpcLong(number);
    }

    public String extractFinalizedHash(String networkCode, JsonNode finalizedHeadResponse) {
        String code = canonicalCode(networkCode);
        JsonNode value = code.startsWith("POLKADOT") || code.startsWith("SUBSTRATE")
                ? finalizedHeadResponse.path("result")
                : finalizedHeadResponse.path("result").path("hash");
        return value.isTextual() ? value.asText() : null;
    }

    public Long extractHeadAgeSeconds(String networkCode, JsonNode finalizedHeadResponse) {
        String code = canonicalCode(networkCode);
        if (!isEvm(code)) return null;
        JsonNode timestamp = finalizedHeadResponse.path("result").path("timestamp");
        Long epochSeconds = parseRpcLong(timestamp);
        return epochSeconds == null ? null : Math.max(0, java.time.Instant.now().getEpochSecond() - epochSeconds);
    }

    public String transactionStatusRequest(String networkCode, String transactionHash) {
        String code = canonicalCode(networkCode);
        String quotedHash;
        try {
            quotedHash = objectMapper.writeValueAsString(transactionHash);
        } catch (Exception error) {
            throw new IllegalArgumentException("Invalid transaction hash", error);
        }
        if (isEvm(code)) return rpc("eth_getTransactionByHash", "[" + quotedHash + "]");
        if (isBitcoinFamily(code)) return rpc("getrawtransaction", "[" + quotedHash + ",false]");
        if (code.startsWith("SOLANA"))
            return rpc("getSignatureStatuses", "[[" + quotedHash + "],{\"searchTransactionHistory\":true}]");
        if (code.startsWith("XRPL"))
            return "{\"method\":\"tx\",\"params\":[{\"transaction\":" + quotedHash + "}]}";
        if (code.startsWith("CARDANO"))
            return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"hasTransaction\",\"params\":{\"id\":" + quotedHash + "}}";
        return null;
    }

    public boolean transactionFound(String networkCode, JsonNode response) {
        if (response == null || response.has("error")) return false;
        JsonNode result = response.path("result");
        String code = canonicalCode(networkCode);
        if (code.startsWith("SOLANA")) return !result.path("value").path(0).isMissingNode()
                && !result.path("value").path(0).isNull();
        if (code.startsWith("CARDANO") && result.isBoolean()) return result.asBoolean();
        return !result.isMissingNode() && !result.isNull();
    }

    public boolean usesHeightQuorum(String networkCode, RpcRequestDescriptor descriptor) {
        if (descriptor.batch() || descriptor.methods().size() != 1) return false;
        String method = descriptor.methods().get(0);
        String code = canonicalCode(networkCode);
        if (isEvm(code)) return method.equals("eth_blockNumber");
        if (isBitcoinFamily(code)) return method.equalsIgnoreCase("getblockcount");
        if (code.startsWith("SOLANA")) return method.equals("getSlot") || method.equals("getBlockHeight");
        if (code.startsWith("XRPL")) return method.equals("ledger");
        if (code.startsWith("POLKADOT") || code.startsWith("SUBSTRATE")) return method.equals("chain_getHeader");
        if (code.startsWith("CARDANO")) return method.equals("queryNetwork/blockHeight");
        return false;
    }

    public Long extractVerificationHeight(String networkCode, JsonNode response) {
        String code = canonicalCode(networkCode);
        JsonNode result = response.path("result");
        JsonNode value;
        if (code.startsWith("XRPL")) value = result.path("ledger_index");
        else if (code.startsWith("POLKADOT") || code.startsWith("SUBSTRATE")) value = result.path("number");
        else if (code.startsWith("CARDANO") && result.isObject()) value = result.path("blockHeight");
        else value = result;
        return parseRpcLong(value);
    }

    public String latestHeightRequest(String networkCode) {
        String code = normalize(networkCode);
        if (isEvm(code)) return rpc("eth_blockNumber", "[]");
        if (isBitcoinFamily(code)) return rpc("getblockcount", "[]");
        if (code.startsWith("SOLANA"))
            return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getSlot\",\"params\":[{\"commitment\":\"finalized\"}]}";
        if (code.startsWith("XRPL"))
            return "{\"method\":\"ledger\",\"params\":[{\"ledger_index\":\"validated\",\"transactions\":false,\"expand\":false}]}";
        if (code.startsWith("POLKADOT") || code.startsWith("SUBSTRATE")) return rpc("chain_getHeader", "[]");
        if (code.startsWith("CARDANO")) return rpc("queryNetwork/blockHeight", "{}");
        throw new IllegalArgumentException("No network adapter for " + networkCode);
    }

    public Long extractHeight(String networkCode, JsonNode response) {
        JsonNode value;
        String code = normalize(networkCode);
        if (code.startsWith("XRPL")) value = response.path("result").path("ledger_index");
        else if (code.startsWith("POLKADOT") || code.startsWith("SUBSTRATE"))
            value = response.path("result").path("number");
        else if (code.startsWith("CARDANO")) {
            value = response.path("result");
            if (value.isObject()) value = value.path("blockHeight");
        } else value = response.path("result");

        if (value.isMissingNode() || value.isNull() || value.isContainerNode())
            throw new IllegalStateException("RPC result did not contain a block height");
        if (value.isIntegralNumber()) return value.longValue();
        String text = value.asText();
        if (text.startsWith("0x")) return Long.parseUnsignedLong(text.substring(2), 16);
        return Long.parseLong(text);
    }

    public RpcRequestDescriptor classify(String networkCode, String payload) {
        try {
            JsonNode root = objectMapper.readTree(payload);
            boolean batch = root.isArray();
            if (!batch && !root.isObject()) throw new IllegalArgumentException("JSON-RPC payload must be an object or array");
            if (batch && root.isEmpty()) throw new IllegalArgumentException("JSON-RPC batch cannot be empty");

            List<String> methods = new ArrayList<>();
            List<RpcMethodClass> classes = new ArrayList<>();
            Iterable<JsonNode> requests = batch ? root : List.of(root);
            for (JsonNode request : requests) {
                JsonNode methodNode = request.path("method");
                if (!request.isObject() || !methodNode.isTextual() || methodNode.asText().isBlank())
                    throw new IllegalArgumentException("Each JSON-RPC request must contain a method");
                String method = methodNode.asText();
                methods.add(method);
                classes.add(classifyMethod(networkCode, method));
            }
            RpcMethodClass methodClass = classes.get(0);
            if (classes.stream().anyMatch(value -> value != methodClass))
                throw new IllegalArgumentException("Mixed RPC method classes are not supported in one batch");
            boolean debug = methods.stream().anyMatch(method -> method.startsWith("debug_") || method.startsWith("trace_"));
            boolean archive = methods.stream().anyMatch(this::requiresArchiveCapability);
            boolean webSocket = methodClass == RpcMethodClass.SUBSCRIPTION;
            return new RpcRequestDescriptor(List.copyOf(methods), methodClass, batch, archive, debug, webSocket);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (Exception error) {
            throw new IllegalArgumentException("Invalid JSON-RPC payload", error);
        }
    }

    public boolean isReadOnly(String networkCode, String payload) {
        return classify(networkCode, payload).methodClass().isReadOnly();
    }

    private RpcMethodClass classifyMethod(String networkCode, String method) {
        String code = normalize(networkCode);
        if (isEvm(code)) return classifyEvm(method);
        if (isBitcoinFamily(code)) return classifyBitcoin(method.toLowerCase(Locale.ROOT));
        if (code.startsWith("SOLANA")) return classifySolana(method);
        if (code.startsWith("XRPL")) return classifyXrpl(method);
        if (code.startsWith("POLKADOT") || code.startsWith("SUBSTRATE")) return classifySubstrate(method);
        if (code.startsWith("CARDANO")) return classifyCardano(method);
        return RpcMethodClass.UNSUPPORTED;
    }

    private RpcMethodClass classifyEvm(String method) {
        if (Set.of("eth_sendRawTransaction", "eth_sendTransaction").contains(method)) return RpcMethodClass.BROADCAST;
        if (Set.of("eth_subscribe", "eth_unsubscribe").contains(method)) return RpcMethodClass.SUBSCRIPTION;
        if (method.startsWith("admin_") || method.startsWith("personal_") || method.startsWith("miner_"))
            return RpcMethodClass.NODE_ADMIN;
        if (method.startsWith("debug_") || method.startsWith("trace_") || method.equals("eth_getLogs"))
            return RpcMethodClass.EXPENSIVE_READ;
        if (Set.of("eth_blockNumber", "eth_gasPrice", "eth_maxPriorityFeePerGas", "eth_syncing",
                "net_peerCount", "net_listening").contains(method)) return RpcMethodClass.READ_VOLATILE;
        if (method.startsWith("eth_get") || Set.of("eth_chainId", "eth_estimateGas", "eth_call",
                "eth_feeHistory", "web3_clientVersion", "net_version").contains(method))
            return RpcMethodClass.READ_STABLE;
        return RpcMethodClass.UNSUPPORTED;
    }

    private RpcMethodClass classifyBitcoin(String method) {
        if (method.equals("sendrawtransaction")) return RpcMethodClass.BROADCAST;
        if (Set.of("stop", "addnode", "disconnectnode", "setban", "clearbanned").contains(method)
                || method.startsWith("wallet") || method.startsWith("import") || method.startsWith("createwallet"))
            return RpcMethodClass.NODE_ADMIN;
        if (Set.of("gettxoutsetinfo", "scantxoutset", "scanblocks").contains(method))
            return RpcMethodClass.EXPENSIVE_READ;
        if (Set.of("getblockcount", "getbestblockhash", "getchaintips", "getmempoolinfo", "getpeerinfo",
                "getnetworkinfo", "getmininginfo").contains(method)) return RpcMethodClass.READ_VOLATILE;
        if (Set.of("getblockhash", "getblock", "getblockheader", "getblockchaininfo", "getdifficulty",
                "getrawtransaction", "gettxout", "gettxoutproof", "getindexinfo").contains(method))
            return RpcMethodClass.READ_STABLE;
        return RpcMethodClass.UNSUPPORTED;
    }

    private RpcMethodClass classifySolana(String method) {
        if (Set.of("sendTransaction", "requestAirdrop").contains(method)) return RpcMethodClass.BROADCAST;
        if (method.endsWith("Subscribe") || method.endsWith("Unsubscribe")) return RpcMethodClass.SUBSCRIPTION;
        if (Set.of("getProgramAccounts", "getSignaturesForAddress", "getBlocks").contains(method))
            return RpcMethodClass.EXPENSIVE_READ;
        if (Set.of("getSlot", "getBlockHeight", "getLatestBlockhash", "getRecentPerformanceSamples",
                "getTransactionCount", "getHealth").contains(method)) return RpcMethodClass.READ_VOLATILE;
        if (method.startsWith("get") || method.equals("simulateTransaction")) return RpcMethodClass.READ_STABLE;
        return RpcMethodClass.UNSUPPORTED;
    }

    private RpcMethodClass classifyXrpl(String method) {
        if (Set.of("submit", "submit_multisigned").contains(method)) return RpcMethodClass.BROADCAST;
        if (Set.of("subscribe", "unsubscribe").contains(method)) return RpcMethodClass.SUBSCRIPTION;
        if (Set.of("sign", "sign_for", "wallet_propose").contains(method)) return RpcMethodClass.NODE_ADMIN;
        if (Set.of("ledger_data", "account_tx").contains(method)) return RpcMethodClass.EXPENSIVE_READ;
        if (Set.of("fee", "ledger", "server_info", "server_state").contains(method)) return RpcMethodClass.READ_VOLATILE;
        if (Set.of("account_info", "account_lines", "account_objects", "account_nfts", "book_offers",
                "tx", "transaction_entry", "vault_info").contains(method)) return RpcMethodClass.READ_STABLE;
        return RpcMethodClass.UNSUPPORTED;
    }

    private RpcMethodClass classifySubstrate(String method) {
        if (method.equals("author_submitExtrinsic")) return RpcMethodClass.BROADCAST;
        if (method.contains("_subscribe") || method.contains("_unsubscribe")) return RpcMethodClass.SUBSCRIPTION;
        if (Set.of("system_addReservedPeer", "system_removeReservedPeer", "author_insertKey",
                "author_rotateKeys").contains(method)) return RpcMethodClass.NODE_ADMIN;
        if (Set.of("state_getKeys", "state_getKeysPaged", "state_queryStorage").contains(method))
            return RpcMethodClass.EXPENSIVE_READ;
        if (Set.of("chain_getHeader", "chain_getFinalizedHead", "system_health", "system_syncState",
                "system_peers").contains(method)) return RpcMethodClass.READ_VOLATILE;
        if (method.startsWith("chain_") || method.startsWith("state_") || method.startsWith("payment_")
                || Set.of("system_chain", "system_chainType", "system_name", "system_version",
                "system_properties").contains(method)) return RpcMethodClass.READ_STABLE;
        return RpcMethodClass.UNSUPPORTED;
    }

    private RpcMethodClass classifyCardano(String method) {
        if (method.equals("submitTransaction")) return RpcMethodClass.BROADCAST;
        if (Set.of("acquireLedgerState", "releaseLedgerState").contains(method)) return RpcMethodClass.SUBSCRIPTION;
        if (method.equals("queryNetwork/blockHeight")) return RpcMethodClass.READ_VOLATILE;
        if (method.startsWith("query") || method.equals("hasTransaction")) return RpcMethodClass.READ_STABLE;
        return RpcMethodClass.UNSUPPORTED;
    }

    private boolean requiresArchiveCapability(String method) {
        String normalized = method == null ? "" : method;
        String bitcoin = normalized.toLowerCase(Locale.ROOT);
        return normalized.equals("eth_getProof")
                || normalized.equals("eth_getLogs")
                || normalized.equals("eth_getStorageAt")
                || normalized.startsWith("debug_")
                || normalized.startsWith("trace_")
                || Set.of("gettxoutsetinfo", "scantxoutset", "scanblocks").contains(bitcoin)
                || Set.of("getProgramAccounts", "getSignaturesForAddress", "getBlocks",
                "getTransaction", "getBlock").contains(normalized);
    }

    private boolean isEvm(String code) {
        return code.startsWith("ETHEREUM") || code.startsWith("BASE") || code.startsWith("AVALANCHE_C");
    }

    private boolean isBitcoinFamily(String code) {
        return code.startsWith("BITCOIN") || code.startsWith("DOGECOIN") || code.startsWith("LITECOIN");
    }

    private String normalize(String code) {
        return code.toUpperCase(Locale.ROOT);
    }

    private String rpc(String method, String params) {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}";
    }

    private Long parseRpcLong(JsonNode value) {
        if (value == null || value.isMissingNode() || value.isNull()) return null;
        if (value.isIntegralNumber()) return value.longValue();
        String text = value.asText();
        if (text == null || text.isBlank()) return null;
        return text.startsWith("0x") ? Long.parseUnsignedLong(text.substring(2), 16) : Long.parseLong(text);
    }
}
