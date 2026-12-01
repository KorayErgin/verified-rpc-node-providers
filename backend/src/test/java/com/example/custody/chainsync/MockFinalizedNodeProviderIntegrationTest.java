package com.example.custody.chainsync;

import com.example.custody.chainsync.entity.ChainSyncPolicy;
import com.example.custody.chainsync.repository.ChainCheckpointObservationRepository;
import com.example.custody.chainsync.repository.ChainSyncPolicyRepository;
import com.example.custody.chainsync.repository.ChainSyncStateRepository;
import com.example.custody.chainsync.service.FinalizedChainSyncCoordinator;
import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.repository.HealthSampleRepository;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.repository.ProviderRepository;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.verification.binding.EthereumHeaderSealVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.task.scheduling.enabled=false")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MockFinalizedNodeProviderIntegrationTest {
    private static final String ETH_PARENT = "0x" + "1".repeat(64);
    private static final EthereumHeaderSealVerifier ETH_SEAL = new EthereumHeaderSealVerifier();
    private String ethHash100;
    private String ethHashOther;
    private static final String SOL_PARENT = "A".repeat(44);
    private static final String SOL_HASH_100 = "B".repeat(44);
    private static final String SOL_HASH_102 = "C".repeat(44);
    private static final String SOL_OTHER = "D".repeat(44);
    private static final String SOL_VALIDATOR_IDENTITY = "E".repeat(44);

    @Autowired ProviderRepository providers;
    @Autowired ProviderService providerService;
    @Autowired HealthSampleRepository healthSamples;
    @Autowired ChainSyncPolicyRepository policies;
    @Autowired ChainSyncStateRepository states;
    @Autowired ChainCheckpointObservationRepository observations;
    @Autowired FinalizedChainSyncCoordinator coordinator;
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper mapper;

    @Test
    void rejectsBootstrapWhenFinalizedHashDoesNotMatchConfiguredBootstrap() throws Exception {
        try (MockFinalizedNode a = MockFinalizedNode.ethereum(mapper);
             MockFinalizedNode b = MockFinalizedNode.ethereum(mapper);
             MockFinalizedNode c = MockFinalizedNode.ethereum(mapper)) {
            ethHashOther = a.ethereumBlock(100, ETH_PARENT, "0x" + "3".repeat(64));
            b.ethereumBlock(100, ETH_PARENT, "0x" + "3".repeat(64));
            c.ethereumBlock(100, ETH_PARENT, "0x" + "3".repeat(64));
            ethHash100 = sealedHash(100, ETH_PARENT, "0x" + "a".repeat(64));
            resetTip(ChainSyncPolicy.ETHEREUM_HOODI);
            ChainSyncPolicy policy = enable(ChainSyncPolicy.ETHEREUM_HOODI,
                    saveProviders(ChainSyncPolicy.ETHEREUM_HOODI, a, b, c), 10, ethHash100);
            // bootstrap expects ethHash100, nodes advertise ethHashOther
            coordinator.syncOnce(policy);
            var after = states.findByNetworkCode(policy.getNetworkCode()).orElseThrow();
            assertThat(after.getTipHeight()).isEqualTo(-1);
            assertThat(after.getLastError()).isEqualTo("BOOTSTRAP_CHECKPOINT_HASH_MISMATCH");
        }
    }

    @Test
    void ethereumUsesMajorityQuorumAndFailsClosedWithoutMajority() throws Exception {
        try (MockFinalizedNode a = MockFinalizedNode.ethereum(mapper);
             MockFinalizedNode b = MockFinalizedNode.ethereum(mapper);
             MockFinalizedNode c = MockFinalizedNode.ethereum(mapper);
             MockFinalizedNode d = MockFinalizedNode.ethereum(mapper);
             MockFinalizedNode e = MockFinalizedNode.ethereum(mapper)) {
            ethHash100 = a.ethereumBlock(100, ETH_PARENT, "0x" + "a".repeat(64));
            b.ethereumBlock(100, ETH_PARENT, "0x" + "a".repeat(64));
            c.ethereumBlock(100, ETH_PARENT, "0x" + "a".repeat(64));
            d.ethereumBlock(100, ETH_PARENT, "0x" + "a".repeat(64));
            e.ethereumBlock(100, ETH_PARENT, "0x" + "3".repeat(64));
            resetTip(ChainSyncPolicy.ETHEREUM_MAINNET);
            List<Provider> saved = saveProviders(ChainSyncPolicy.ETHEREUM_MAINNET, a, b, c, d, e);
            ChainSyncPolicy policy = enable(ChainSyncPolicy.ETHEREUM_MAINNET, saved, 10, ethHash100);

            coordinator.syncOnce(policy);

            assertThat(states.findByNetworkCode(policy.getNetworkCode()).orElseThrow().getTipHeight()).isEqualTo(100);
            verified(policy.getNetworkCode(),
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_blockNumber\",\"params\":[]}",
                    "$.result", "0x64", "3/5");

            a.ethereumBlock(101, ethHash100, "0x" + "4".repeat(64));
            b.ethereumBlock(101, ethHash100, "0x" + "4".repeat(64));
            c.ethereumBlock(101, ethHash100, "0x" + "5".repeat(64));
            d.ethereumBlock(101, ethHash100, "0x" + "5".repeat(64));
            e.ethereumBlock(101, ethHash100, "0x" + "6".repeat(64));
            coordinator.syncOnce(policy);

            var stopped = states.findByNetworkCode(policy.getNetworkCode()).orElseThrow();
            assertThat(stopped.getTipHeight()).isEqualTo(100);
            assertThat(stopped.getLastError()).isEqualTo("FINALIZED_HEAD_DISAGREEMENT");
            assertThat(observations.findAll()).anyMatch(item -> "DISAGREEMENT".equals(item.getVerdict()));
        }
    }

    @Test
    void solanaFollowsParentSlotAcrossSkippedSlotsAndServesOnlyStoredFinalizedData() throws Exception {
        try (MockFinalizedNode a = MockFinalizedNode.solana(mapper);
             MockFinalizedNode b = MockFinalizedNode.solana(mapper);
             MockFinalizedNode c = MockFinalizedNode.solana(mapper);
             MockFinalizedNode d = MockFinalizedNode.solana(mapper)) {
            a.solanaBlock(100, SOL_HASH_100, SOL_PARENT, 99);
            b.solanaBlock(100, SOL_HASH_100, SOL_PARENT, 99);
            c.solanaBlock(100, SOL_HASH_100, SOL_PARENT, 99);
            d.solanaBlock(100, SOL_OTHER, SOL_PARENT, 99);
            List<Provider> saved = saveProviders(ChainSyncPolicy.SOLANA_MAINNET, a, b, c, d);
            ChainSyncPolicy policy = enable(ChainSyncPolicy.SOLANA_MAINNET, saved, 10, SOL_HASH_100);
            coordinator.syncOnce(policy);
            assertThat(states.findByNetworkCode(policy.getNetworkCode()).orElseThrow().getTipHeight()).isEqualTo(100);

            a.skip(101); b.skip(101); c.skip(101); d.skip(101);
            a.solanaBlock(102, SOL_HASH_102, SOL_HASH_100, 100);
            b.solanaBlock(102, SOL_HASH_102, SOL_HASH_100, 100);
            c.solanaBlock(102, SOL_HASH_102, SOL_HASH_100, 100);
            d.solanaBlock(102, SOL_OTHER, SOL_HASH_100, 100);
            coordinator.syncOnce(policy);

            var state = states.findByNetworkCode(policy.getNetworkCode()).orElseThrow();
            assertThat(state.getCursorHeight()).isEqualTo(102);
            assertThat(state.getTipHeight()).isEqualTo(102);
            verified(policy.getNetworkCode(),
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getSlot\",\"params\":[{\"commitment\":\"finalized\"}]}",
                    "$.result", 102, "3/4");
        }
    }

    @Test
    void ethereumContinuesWithTwoOfTwoWhenOneConfiguredOperatorIsUnhealthy() throws Exception {
        try (MockFinalizedNode a = MockFinalizedNode.ethereum(mapper);
             MockFinalizedNode b = MockFinalizedNode.ethereum(mapper);
             MockFinalizedNode c = MockFinalizedNode.ethereum(mapper)) {
            ethHash100 = a.ethereumBlock(100, ETH_PARENT, "0x" + "a".repeat(64));
            b.ethereumBlock(100, ETH_PARENT, "0x" + "a".repeat(64));
            c.ethereumBlock(100, ETH_PARENT, "0x" + "a".repeat(64));
            resetTip(ChainSyncPolicy.ETHEREUM_MAINNET);
            List<Provider> saved = saveProviders(ChainSyncPolicy.ETHEREUM_MAINNET, a, b, c);
            ChainSyncPolicy policy = enable(ChainSyncPolicy.ETHEREUM_MAINNET, saved, 10, ethHash100);
            coordinator.syncOnce(policy);
            assertThat(states.findByNetworkCode(policy.getNetworkCode()).orElseThrow().getTipHeight()).isEqualTo(100);

            HealthSample down = HealthSample.startProbe(saved.get(2).getId(), saved.get(2).getName(),
                    saved.get(2).getNetworkCode(), Instant.now());
            down.setStatus("UNHEALTHY");
            healthSamples.save(down);
            providerService.invalidateEnabledCache(ChainSyncPolicy.ETHEREUM_MAINNET);

            String next = a.ethereumBlock(101, ethHash100, "0x" + "4".repeat(64));
            b.ethereumBlock(101, ethHash100, "0x" + "4".repeat(64));
            c.ethereumBlock(101, ethHash100, "0x" + "9".repeat(64));
            coordinator.syncOnce(policy);

            var state = states.findByNetworkCode(policy.getNetworkCode()).orElseThrow();
            assertThat(state.getLastError()).isNull();
            assertThat(state.getTipHeight()).isEqualTo(101);
            assertThat(state.getTipHash()).isEqualToIgnoringCase(next);
            assertThat(state.getActiveProviderCount()).isEqualTo(2);
            assertThat(state.getRequiredAgreement()).isEqualTo(2);
            verified(policy.getNetworkCode(),
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"eth_blockNumber\",\"params\":[]}",
                    "$.result", "0x65", "2/2");
        }
    }

    @Test
    void sepoliaHoodiAndSolanaDevnetReachTwoOfTwoTrustedAnchorQuorum() throws Exception {
        verifyEthereumTestNetwork(ChainSyncPolicy.ETHEREUM_SEPOLIA, "0xaa36a7");
        verifyEthereumTestNetwork(ChainSyncPolicy.ETHEREUM_HOODI, "0x88bb0");
        try (MockFinalizedNode a = MockFinalizedNode.solana(mapper, "EtWTRABZaYq6iMfeYKouRu166VU2xqa1");
             MockFinalizedNode b = MockFinalizedNode.solana(mapper, "EtWTRABZaYq6iMfeYKouRu166VU2xqa1");
             MockFinalizedNode c = MockFinalizedNode.solana(mapper, "EtWTRABZaYq6iMfeYKouRu166VU2xqa1");
             MockFinalizedNode d = MockFinalizedNode.solana(mapper, "EtWTRABZaYq6iMfeYKouRu166VU2xqa1")) {
            a.solanaBlock(100, SOL_HASH_100, SOL_PARENT, 99);
            b.solanaBlock(100, SOL_HASH_100, SOL_PARENT, 99);
            c.solanaBlock(100, SOL_HASH_100, SOL_PARENT, 99);
            d.solanaBlock(100, SOL_HASH_100, SOL_PARENT, 99);
            ChainSyncPolicy policy = enable(ChainSyncPolicy.SOLANA_DEVNET,
                    saveProviders(ChainSyncPolicy.SOLANA_DEVNET, a, b, c, d), 10, SOL_HASH_100);
            coordinator.syncOnce(policy);
            assertThat(states.findByNetworkCode(policy.getNetworkCode()).orElseThrow().getTipHeight()).isEqualTo(100);
        }
    }

    private void verifyEthereumTestNetwork(String network, String chainId) throws Exception {
        try (MockFinalizedNode a = MockFinalizedNode.ethereum(mapper, chainId);
             MockFinalizedNode b = MockFinalizedNode.ethereum(mapper, chainId);
             MockFinalizedNode c = MockFinalizedNode.ethereum(mapper, chainId)) {
            ethHash100 = a.ethereumBlock(100, ETH_PARENT, "0x" + "a".repeat(64));
            b.ethereumBlock(100, ETH_PARENT, "0x" + "a".repeat(64));
            c.ethereumBlock(100, ETH_PARENT, "0x" + "a".repeat(64));
            resetTip(network);
            ChainSyncPolicy policy = enable(network, saveProviders(network, a, b, c), 10, ethHash100);
            assertThat(policy.getBootstrapCheckpointHash()).isEqualToIgnoringCase(ethHash100);
            coordinator.syncOnce(policy);
            var state = states.findByNetworkCode(network).orElseThrow();
            assertThat(state.getLastError()).as("sync error for %s", network).isNull();
            assertThat(state.getTipHeight()).isEqualTo(100);
            assertThat(state.getActiveProviderCount()).isEqualTo(3);
            assertThat(state.getRequiredAgreement()).isEqualTo(2);
        }
    }

    private void resetTip(String network) {
        var state = states.findByNetworkCode(network).orElseThrow();
        state.setTipHeight(-1);
        state.setCursorHeight(-1);
        state.setTipHash(null);
        state.setLastError(null);
        state.setStatus("BOOTSTRAPPING");
        states.saveAndFlush(state);
    }

    private List<Provider> saveProviders(String network, MockFinalizedNode... nodes) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        List<Provider> values = new ArrayList<>();
        for (int i = 0; i < nodes.length; i++) {
            Provider provider = new Provider(network + "-mock-" + suffix + "-" + i, network, nodes[i].url(), i + 1);
            provider.setOperatorKey("operator-" + suffix + "-" + i);
            values.add(provider);
        }
        List<Provider> saved = providers.saveAll(values);
        saved.forEach(this::healthy);
        providerService.invalidateEnabledCache(network);
        return saved;
    }

    private ChainSyncPolicy enable(String network, List<Provider> selected, int batch, String bootstrapHash) {
        ChainSyncPolicy policy = policies.findByNetworkCode(network).orElseThrow();
        policy.setEnabled(true);
        policy.setBatchSize(batch);
        policy.setPollIntervalMs(1_000);
        policy.setStaleAfterMs(60_000);
        policy.setBootstrapCheckpointHash(bootstrapHash);
        policy.getProviderIds().clear();
        selected.stream().map(Provider::getId).forEach(policy.getProviderIds()::add);
        return policies.saveAndFlush(policy);
    }

    private static String sealedHash(long number, String parent, String stateRoot) {
        ObjectNode block = sealedBlockNode(number, parent, stateRoot);
        return ETH_SEAL.computeHash(block);
    }

    private static ObjectNode sealedBlockNode(long number, String parent, String stateRoot) {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode block = mapper.createObjectNode();
        block.put("parentHash", parent);
        block.put("sha3Uncles", EthereumHeaderSealVerifier.EMPTY_UNCLE_HASH);
        block.put("miner", "0x" + "0".repeat(40));
        block.put("stateRoot", stateRoot);
        block.put("transactionsRoot", EthereumHeaderSealVerifier.EMPTY_TRIE_ROOT);
        block.put("receiptsRoot", EthereumHeaderSealVerifier.EMPTY_TRIE_ROOT);
        block.put("logsBloom", EthereumHeaderSealVerifier.EMPTY_BLOOM);
        block.put("difficulty", "0x0");
        block.put("number", "0x" + Long.toHexString(number));
        block.put("gasLimit", "0x1c9c380");
        block.put("gasUsed", "0x0");
        block.put("timestamp", "0x" + Long.toHexString(1_700_000_000L + number));
        block.put("extraData", "0x");
        block.put("mixHash", "0x" + "0".repeat(64));
        block.put("nonce", "0x0000000000000000");
        block.put("baseFeePerGas", "0x7");
        block.put("withdrawalsRoot", "0x" + "d".repeat(64));
        block.put("hash", ETH_SEAL.computeHash(block));
        return block;
    }

    private void healthy(Provider provider) {
        HealthSample sample = HealthSample.startProbe(provider.getId(), provider.getName(),
                provider.getNetworkCode(), Instant.now());
        sample.setStatus("HEALTHY");
        sample.setBlockHeight(102L);
        sample.setLatencyMs(1L);
        sample.setHealthScore(100);
        healthSamples.save(sample);
    }

    private void verified(String network, String request, String path, Object result, String quorum) throws Exception {
        mockMvc.perform(post("/verified-rpc/" + network)
                        .with(jwt().jwt(token -> token.subject("finalized-client")
                                        .claim("scopes", List.of("rpc:*:verify")))
                                .authorities(new SimpleGrantedAuthority("ROLE_SERVICE")))
                        .contentType("application/json").content(request))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Verified-Quorum", quorum))
                .andExpect(header().string("X-Verified-Finality", "provider-quorum-finalized"))
                .andExpect(jsonPath(path).value(result));
    }

    private static final class MockFinalizedNode implements AutoCloseable {
        private final HttpServer server;
        private final ObjectMapper mapper;
        private final String protocol;
        private final String chainIdentity;
        private final Map<Long, Map<String, Object>> blocks = new ConcurrentHashMap<>();
        private final Set<Long> skipped = ConcurrentHashMap.newKeySet();
        private volatile long latest;

        private MockFinalizedNode(ObjectMapper mapper, String protocol, String chainIdentity) throws IOException {
            this.mapper = mapper;
            this.protocol = protocol;
            this.chainIdentity = chainIdentity;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        static MockFinalizedNode ethereum(ObjectMapper mapper) throws IOException {
            return ethereum(mapper, "0x1");
        }

        static MockFinalizedNode ethereum(ObjectMapper mapper, String chainId) throws IOException {
            return new MockFinalizedNode(mapper, "ETHEREUM", chainId);
        }

        static MockFinalizedNode solana(ObjectMapper mapper) throws IOException {
            return solana(mapper, "5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d");
        }

        static MockFinalizedNode solana(ObjectMapper mapper, String genesisHash) throws IOException {
            return new MockFinalizedNode(mapper, "SOLANA", genesisHash);
        }

        String ethereumBlock(long number, String parent, String stateRoot) {
            ObjectNode block = sealedBlockNode(number, parent, stateRoot);
            Map<String, Object> stored = new LinkedHashMap<>();
            block.fields().forEachRemaining(entry -> stored.put(entry.getKey(),
                    entry.getValue().isNull() ? null : entry.getValue().asText()));
            blocks.put(number, stored);
            latest = Math.max(latest, number);
            return block.get("hash").asText();
        }

        void solanaBlock(long slot, String hash, String previous, long parentSlot) {
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("blockhash", hash);
            block.put("previousBlockhash", previous);
            block.put("parentSlot", parentSlot);
            block.put("blockHeight", 1_000 + slot);
            block.put("blockTime", 1_700_000_000L + slot);
            block.put("transactions", List.of());
            blocks.put(slot, block);
            skipped.remove(slot);
            latest = Math.max(latest, slot);
        }

        void skip(long slot) {
            skipped.add(slot);
            latest = Math.max(latest, slot);
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private void handle(HttpExchange exchange) throws IOException {
            JsonNode request = mapper.readTree(exchange.getRequestBody());
            String method = request.path("method").asText();
            Object result = null;
            if ("ETHEREUM".equals(protocol) && "eth_getBlockByNumber".equals(method)) {
                String number = request.path("params").path(0).asText();
                long height = "finalized".equals(number) ? latest : Long.parseLong(number.substring(2), 16);
                result = blocks.get(height);
            } else if ("ETHEREUM".equals(protocol) && "eth_chainId".equals(method)) {
                result = chainIdentity;
            } else if ("ETHEREUM".equals(protocol) && "web3_clientVersion".equals(method)) {
                result = "helios/mock-light-client";
            } else if ("SOLANA".equals(protocol) && "getGenesisHash".equals(method)) {
                result = chainIdentity;
            } else if ("SOLANA".equals(protocol) && "getIdentity".equals(method)) {
                result = Map.of("identity", SOL_VALIDATOR_IDENTITY);
            } else if ("SOLANA".equals(protocol) && "getSlot".equals(method)) {
                result = latest;
            } else if ("SOLANA".equals(protocol) && "getBlock".equals(method)) {
                long slot = request.path("params").path(0).asLong();
                if (!skipped.contains(slot)) result = blocks.get(slot);
            }
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("jsonrpc", "2.0");
            response.put("id", request.get("id"));
            response.put("result", result);
            byte[] body = mapper.writeValueAsBytes(response);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
