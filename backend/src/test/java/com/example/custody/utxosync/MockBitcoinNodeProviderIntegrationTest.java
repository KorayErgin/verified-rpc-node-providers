package com.example.custody.utxosync;

import com.example.custody.health.entity.HealthSample;
import com.example.custody.health.repository.HealthSampleRepository;
import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.repository.ProviderRepository;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import com.example.custody.utxosync.repository.UtxoSyncStateRepository;
import com.example.custody.utxosync.repository.UtxoHeaderObservationRepository;
import com.example.custody.utxosync.service.BitcoinHeaderSyncCoordinator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.nio.charset.StandardCharsets;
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
class MockBitcoinNodeProviderIntegrationTest {
    private static final String BLOCK_1_HASH =
            "00000000839a8e6886ab5951d76f411475428afc90947ee320161bbf18eb6048";
    private static final String BLOCK_1_HEADER =
            "010000006fe28c0ab6f1b372c1a6a246ae63f74f931e8365e15a089c68d6190000000000"
                    + "982051fd1e4ba744bbbe680e1fee14677ba1a3c3540bf7b1cdb606e857233e0e"
                    + "61bc6649ffff001d01e36299";
    private static final String BLOCK_2_HASH =
            "000000006a625f06636b8bb6ac7b960a8d03705d1ace08b1a19da3fdcc99ddbd";
    private static final String BLOCK_2_HEADER =
            "010000004860eb18bf1b1620e37e9490fc8a427514416fd75159ab86688e9a8300000000"
                    + "d5fdcc541e25de1c7a5addedf24858b8bb665c9f36ef744ee42c316022c90f9b"
                    + "b0bc6649ffff001d08d2bd61";
    private static final String TESTNET3_BLOCK_1_HASH =
            "00000000b873e79784647a6c82962c70d228557d24a747ea4d1b8bbe878e1206";
    private static final String TESTNET3_BLOCK_1_HEADER =
            "0100000043497fd7f826957108f4a30fd9cec3aeba79972084e90ead01ea330900000000"
                    + "bac8b0fa927c0ac8234287e33c5f74d38d354820e24756ad709d7038fc5f31f"
                    + "020e7494dffff001d03e4b672";
    private static final String TESTNET4_BLOCK_1_HASH =
            "0000000012982b6d5f621229286b880e909984df669c2afabb102ce311b13f28";
    private static final String TESTNET4_BLOCK_1_HEADER =
            "0000002043f08bdab050e35b567c864b91f47f50ae725ae2de53bcfbbaf284da00000000"
                    + "5c78b286f0d46ba2b8b104b6f7aec904fa0e93259e5637aaaac87d59b89d9c61"
                    + "60d63866ffff001da680f8ad";

    @Autowired ProviderRepository providers;
    @Autowired HealthSampleRepository healthSamples;
    @Autowired UtxoSyncPolicyRepository policies;
    @Autowired UtxoSyncStateRepository states;
    @Autowired UtxoHeaderObservationRepository observations;
    @Autowired BitcoinHeaderSyncCoordinator coordinator;
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void threeMockNodesReachTwoOfThreeQuorumStopOnSplitAndResumeAfterRecovery() throws Exception {
        try (MockBitcoinNode nodeA = new MockBitcoinNode(objectMapper);
             MockBitcoinNode nodeB = new MockBitcoinNode(objectMapper);
             MockBitcoinNode nodeC = new MockBitcoinNode(objectMapper)) {
            nodeA.block(1, BLOCK_1_HASH, BLOCK_1_HEADER);
            nodeB.block(1, BLOCK_1_HASH, BLOCK_1_HEADER);
            nodeC.block(1, "11".repeat(32), "22".repeat(80));

            List<Provider> saved = providers.saveAll(List.of(
                    provider("mock-node-a", nodeA.url(), 1),
                    provider("mock-node-b", nodeB.url(), 2),
                    provider("mock-node-c", nodeC.url(), 3)));
            saved.forEach(this::markHealthy);

            UtxoSyncPolicy policy = policies.findByNetworkCode(UtxoSyncPolicy.BITCOIN_MAINNET).orElseThrow();
            policy.setEnabled(true);
            policy.setRequiredAgreement(2);
            policy.setBatchSize(10);
            policy.setPollIntervalMs(1_000);
            policy.setStaleAfterMs(60_000);
            policy.getProviderIds().clear();
            saved.stream().map(Provider::getId).forEach(policy.getProviderIds()::add);
            policy = policies.saveAndFlush(policy);

            coordinator.syncOnce(policy);
            assertThat(states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_MAINNET).orElseThrow().getTipHeight())
                    .isEqualTo(1);
            verifiedBlockCountIs(UtxoSyncPolicy.BITCOIN_MAINNET, 1, "2/3");

            nodeA.block(2, BLOCK_2_HASH, BLOCK_2_HEADER);
            nodeB.block(2, "33".repeat(32), "44".repeat(80));
            nodeC.block(1, BLOCK_1_HASH, BLOCK_1_HEADER);
            nodeC.block(2, "55".repeat(32), "66".repeat(80));
            coordinator.syncOnce(policy);
            var splitState = states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_MAINNET).orElseThrow();
            assertThat(splitState.getTipHeight()).isEqualTo(1);
            assertThat(splitState.getStatus()).isEqualTo("DEGRADED");
            assertThat(splitState.getLastError()).isEqualTo("BLOCK_HASH_DISAGREEMENT");

            nodeB.block(2, BLOCK_2_HASH, BLOCK_2_HEADER);
            coordinator.syncOnce(policy);
            var recovered = states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_MAINNET).orElseThrow();
            assertThat(recovered.getTipHeight()).isEqualTo(2);
            assertThat(recovered.getStatus()).isEqualTo("SYNCED");
            assertThat(observations.findAll()).anyMatch(item -> "MISMATCH".equals(item.getVerdict())
                    && item.getBlockHeight() == 1);
            assertThat(observations.findAll()).anyMatch(item -> "DISAGREEMENT".equals(item.getVerdict())
                    && item.getBlockHeight() == 2);
            verifiedBlockCountIs(UtxoSyncPolicy.BITCOIN_MAINNET, 2, "2/3");
        }
    }

    @Test
    void testnet3MockNodesReachTwoOfThreeQuorum() throws Exception {
        try (MockBitcoinNode nodeA = new MockBitcoinNode(objectMapper);
             MockBitcoinNode nodeB = new MockBitcoinNode(objectMapper);
             MockBitcoinNode nodeC = new MockBitcoinNode(objectMapper)) {
            nodeA.block(1, TESTNET3_BLOCK_1_HASH, TESTNET3_BLOCK_1_HEADER);
            nodeB.block(1, TESTNET3_BLOCK_1_HASH, TESTNET3_BLOCK_1_HEADER);
            nodeC.block(1, TESTNET3_BLOCK_1_HASH, TESTNET3_BLOCK_1_HEADER);
            List<Provider> saved = providers.saveAll(List.of(
                    provider("testnet-node-a", nodeA.url(), 1, UtxoSyncPolicy.BITCOIN_TESTNET3),
                    provider("testnet-node-b", nodeB.url(), 2, UtxoSyncPolicy.BITCOIN_TESTNET3),
                    provider("testnet-node-c", nodeC.url(), 3, UtxoSyncPolicy.BITCOIN_TESTNET3)));
            saved.forEach(this::markHealthy);
            UtxoSyncPolicy policy = policies.findByNetworkCode(UtxoSyncPolicy.BITCOIN_TESTNET3).orElseThrow();
            policy.setEnabled(true);
            policy.setRequiredAgreement(2);
            policy.getProviderIds().clear();
            saved.stream().map(Provider::getId).forEach(policy.getProviderIds()::add);
            policy = policies.saveAndFlush(policy);

            coordinator.syncOnce(policy);

            assertThat(states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_TESTNET3).orElseThrow().getTipHeight())
                    .isEqualTo(1);
            verifiedBlockCountIs(UtxoSyncPolicy.BITCOIN_TESTNET3, 1, "2/3");
        }
    }

    @Test
    void testnet4MockNodesReachTwoOfThreeQuorum() throws Exception {
        try (MockBitcoinNode nodeA = new MockBitcoinNode(objectMapper);
             MockBitcoinNode nodeB = new MockBitcoinNode(objectMapper);
             MockBitcoinNode nodeC = new MockBitcoinNode(objectMapper)) {
            nodeA.block(1, TESTNET4_BLOCK_1_HASH, TESTNET4_BLOCK_1_HEADER);
            nodeB.block(1, TESTNET4_BLOCK_1_HASH, TESTNET4_BLOCK_1_HEADER);
            nodeC.block(1, TESTNET4_BLOCK_1_HASH, TESTNET4_BLOCK_1_HEADER);
            List<Provider> saved = providers.saveAll(List.of(
                    provider("testnet4-node-a", nodeA.url(), 1, UtxoSyncPolicy.BITCOIN_TESTNET4),
                    provider("testnet4-node-b", nodeB.url(), 2, UtxoSyncPolicy.BITCOIN_TESTNET4),
                    provider("testnet4-node-c", nodeC.url(), 3, UtxoSyncPolicy.BITCOIN_TESTNET4)));
            saved.forEach(this::markHealthy);
            UtxoSyncPolicy policy = policies.findByNetworkCode(UtxoSyncPolicy.BITCOIN_TESTNET4).orElseThrow();
            policy.setEnabled(true);
            policy.setRequiredAgreement(2);
            policy.getProviderIds().clear();
            saved.stream().map(Provider::getId).forEach(policy.getProviderIds()::add);
            policy = policies.saveAndFlush(policy);

            coordinator.syncOnce(policy);

            assertThat(states.findByNetworkCode(UtxoSyncPolicy.BITCOIN_TESTNET4).orElseThrow().getTipHeight())
                    .isEqualTo(1);
            verifiedBlockCountIs(UtxoSyncPolicy.BITCOIN_TESTNET4, 1, "2/3");
        }
    }

    private void verifiedBlockCountIs(String networkCode, long expected, String quorum) throws Exception {
        mockMvc.perform(post("/verified-rpc/" + networkCode)
                        .with(jwt().jwt(token -> token.subject("integration-client")
                                        .claim("scopes", List.of("rpc:*:verify")))
                                .authorities(new SimpleGrantedAuthority("ROLE_SERVICE")))
                        .contentType("application/json")
                        .content("{\"jsonrpc\":\"2.0\",\"id\":\"mock-e2e\",\"method\":\"getblockcount\",\"params\":[]}"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Verified-Height", String.valueOf(expected)))
                .andExpect(header().string("X-Verified-Quorum", quorum))
                .andExpect(jsonPath("$.id").value("mock-e2e"))
                .andExpect(jsonPath("$.result").value(expected))
                .andExpect(jsonPath("$.error").isEmpty());
    }

    private Provider provider(String name, String url, int priority) {
        return provider(name, url, priority, UtxoSyncPolicy.BITCOIN_MAINNET);
    }

    private Provider provider(String name, String url, int priority, String networkCode) {
        Provider provider = new Provider(name, networkCode, url, priority);
        provider.setOperatorKey(name.replace('_', '-').toLowerCase());
        return provider;
    }

    private void markHealthy(Provider provider) {
        HealthSample sample = HealthSample.startProbe(provider.getId(), provider.getName(),
                provider.getNetworkCode(), Instant.now());
        sample.setStatus("HEALTHY");
        sample.setBlockHeight(2L);
        sample.setLatencyMs(1L);
        sample.setHealthScore(100);
        healthSamples.save(sample);
    }

    private static final class MockBitcoinNode implements AutoCloseable {
        private final HttpServer server;
        private final ObjectMapper objectMapper;
        private final Map<Long, String> hashes = new ConcurrentHashMap<>();
        private final Map<String, String> headers = new ConcurrentHashMap<>();

        MockBitcoinNode(ObjectMapper objectMapper) throws IOException {
            this.objectMapper = objectMapper;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        void block(long height, String hash, String rawHeader) {
            hashes.put(height, hash);
            headers.put(hash, rawHeader);
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private void handle(HttpExchange exchange) throws IOException {
            JsonNode request = objectMapper.readTree(exchange.getRequestBody());
            String method = request.path("method").asText();
            Object result = switch (method) {
                case "getblockcount" -> hashes.keySet().stream().mapToLong(Long::longValue).max().orElse(0);
                case "getblockhash" -> hashes.get(request.path("params").path(0).asLong());
                case "getblockheader" -> headers.get(request.path("params").path(0).asText());
                default -> null;
            };
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("jsonrpc", "2.0");
            response.put("id", request.get("id"));
            if (result == null) response.put("error", Map.of("code", -5, "message", "not found"));
            else response.put("result", result);
            byte[] body = objectMapper.writeValueAsBytes(response);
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
