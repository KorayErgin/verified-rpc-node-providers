package com.example.custody.client;

import com.example.custody.network.NetworkRpcAdapterRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

/** Standalone smoke-test process that exercises the running backend's RPC and P2P gateways. */
public class GatewaySmokeTestClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final NetworkRpcAdapterRegistry RPC_ADAPTERS = new NetworkRpcAdapterRegistry(JSON);
    private static final UtxoP2pPollingClient P2P_CLIENT = new UtxoP2pPollingClient();
    private final Map<String, P2pConnection> p2pSessions = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String, Integer> DEFAULT_P2P_PORTS = Map.of(
            "BITCOIN_MAINNET", 18333,
            "BITCOIN_SIGNET", 13833,
            "DOGECOIN_MAINNET", 22556,
            "LITECOIN_MAINNET", 19333);
    private static final Map<String, Integer> BACKEND_P2P_PORTS = Map.of(
            "BITCOIN_MAINNET", 8333,
            "BITCOIN_SIGNET", 38333,
            "DOGECOIN_MAINNET", 22556,
            "LITECOIN_MAINNET", 9333);

    private final String backendUrl = trimTrailingSlash(env("CUSTODY_BACKEND_URL", "http://localhost:8080"));
    private final String p2pHost = env("CUSTODY_P2P_HOST", "localhost");
    private final String username = env("CUSTODY_USERNAME", "admin");
    private final String password = env("CUSTODY_PASSWORD", "Admin123!ChangeMe");
    private final long intervalMs = Long.parseLong(env("CUSTODY_POLL_INTERVAL_MS", "15000"));
    private String token;

    public static void main(String[] args) throws Exception {
        new GatewaySmokeTestClient().run();
    }

    private void run() throws Exception {
        Runtime.getRuntime().addShutdownHook(new Thread(this::closeP2pSessions, "gateway-smoke-shutdown"));
        System.out.printf("Gateway smoke client connected to %s; polling every %d ms. Stop with Ctrl+C.%n", backendUrl, intervalMs);
        while (!Thread.currentThread().isInterrupted()) {
            long started = System.nanoTime();
            try {
                pollOnce();
            } catch (Exception error) {
                System.err.printf("Polling cycle failed: %s%n", safeMessage(error));
                token = null;
            }
            long elapsed = (System.nanoTime() - started) / 1_000_000;
            Thread.sleep(Math.max(1000, intervalMs - elapsed));
        }
    }

    private void pollOnce() throws Exception {
        ensureAuthenticated();
        JsonNode providers = get("/api/v1/providers");
        int rpcChecked = 0;
        for (JsonNode provider : providers) {
            if (!provider.path("enabled").asBoolean(false)) continue;
            String network = provider.path("networkCode").asText();
            String name = provider.path("name").asText(network);
            try {
                String payload = RPC_ADAPTERS.latestHeightRequest(network);
                HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(backendUrl + "/rpc/" + network))
                        .timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer " + token)
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload)).build());
                if (response.statusCode() / 100 != 2) throw new IllegalStateException("HTTP " + response.statusCode() + ": " + response.body());
                JsonNode body = JSON.readTree(response.body());
                if (body.has("error")) throw new IllegalStateException(body.path("error").toString());
                long height = RPC_ADAPTERS.extractHeight(network, body);
                System.out.printf("RPC OK  %-28s %-30s latest=%d%n", network, name, height);
            } catch (Exception error) {
                System.out.printf("RPC ERR %-28s %-30s %s%n", network, name, safeMessage(error));
            }
            rpcChecked++;
        }

        JsonNode nodes = get("/api/v1/p2p/nodes");
        Set<String> activeP2pNetworks = new java.util.HashSet<>();
        for (JsonNode node : nodes) {
            if (node.path("enabled").asBoolean(false)) activeP2pNetworks.add(node.path("networkCode").asText());
        }
        for (String connectedNetwork : p2pSessions.keySet()) {
            if (!activeP2pNetworks.contains(connectedNetwork)) closeP2pSession(connectedNetwork);
        }
        int p2pChecked = 0;
        for (String network : activeP2pNetworks) {
            Integer defaultPort = DEFAULT_P2P_PORTS.get(network);
            if (defaultPort == null) {
                System.out.printf("P2P SKIP %-28s unsupported network%n", network);
                continue;
            }
            P2pConnection existing = p2pSessions.get(network);
            if (existing != null && existing.session().isConnected()) {
                UtxoP2pPollingClient.PeerSnapshot peer = existing.session().snapshot();
                System.out.printf("P2P OK  %-28s %s:%d peer-height=%d protocol=%d SESSION=CONNECTED%n",
                        network, p2pHost, existing.port(), peer.height(), peer.protocolVersion());
                p2pChecked++;
                continue;
            }
            if (existing != null) closeP2pSession(network);
            int port = Integer.parseInt(env("CUSTODY_P2P_PORT_" + network, defaultPort.toString()));
            try {
                UtxoP2pPollingClient.PersistentSession session;
                try {
                    session = P2P_CLIENT.connectPersistent(network, p2pHost, port);
                } catch (java.net.ConnectException refused) {
                    int backendPort = BACKEND_P2P_PORTS.get(network);
                    if (port == backendPort || System.getenv("CUSTODY_P2P_PORT_" + network) != null) throw refused;
                    System.out.printf("P2P INFO %-28s localhost:%d refused; trying direct-backend port %d%n", network, port, backendPort);
                    session = P2P_CLIENT.connectPersistent(network, p2pHost, backendPort);
                    port = backendPort;
                }
                p2pSessions.put(network, new P2pConnection(session, port));
                UtxoP2pPollingClient.PeerSnapshot peer = session.snapshot();
                System.out.printf("P2P OK  %-28s %s:%d peer-height=%d protocol=%d latency=%dms SESSION=CONNECTED%n",
                        network, p2pHost, port, peer.height(), peer.protocolVersion(), peer.latencyMs());
            } catch (Exception error) {
                String detail = error instanceof java.net.ConnectException
                        ? safeMessage(error) + "; enable P2P_GATEWAY_ENABLED and restart the backend, then confirm the published/listener port"
                        : safeMessage(error);
                System.out.printf("P2P ERR %-28s %s:%d %s%n", network, p2pHost, port, detail);
            }
            p2pChecked++;
        }
        System.out.printf("Cycle complete: %d enabled RPC providers checked; %d active P2P networks checked.%n", rpcChecked, p2pChecked);
    }

    private void closeP2pSession(String network) {
        P2pConnection connection = p2pSessions.remove(network);
        if (connection != null) connection.session().close();
    }

    private void closeP2pSessions() {
        p2pSessions.keySet().forEach(this::closeP2pSession);
    }

    private record P2pConnection(UtxoP2pPollingClient.PersistentSession session, int port) { }

    private void ensureAuthenticated() throws Exception {
        if (token != null) return;
        ObjectNode request = JSON.createObjectNode().put("username", username).put("password", password);
        HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(backendUrl + "/api/v1/auth/login"))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(request))).build());
        if (response.statusCode() / 100 != 2) throw new IllegalStateException("Login failed with HTTP " + response.statusCode());
        token = JSON.readTree(response.body()).path("accessToken").asText(null);
        if (token == null || token.isBlank()) throw new IllegalStateException("Login response did not contain an access token");
    }

    private JsonNode get(String path) throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(backendUrl + path))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + token).GET().build());
        if (response.statusCode() == 401) {
            token = null;
            ensureAuthenticated();
            return get(path);
        }
        if (response.statusCode() / 100 != 2) throw new IllegalStateException("GET " + path + " returned HTTP " + response.statusCode());
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String trimTrailingSlash(String value) {
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }

    private static String safeMessage(Exception error) {
        return error.getClass().getSimpleName();
    }
}
