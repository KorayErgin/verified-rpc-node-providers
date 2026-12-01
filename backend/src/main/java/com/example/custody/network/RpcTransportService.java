package com.example.custody.network;

import com.example.custody.provider.entity.Provider;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class RpcTransportService {
    private final RestTemplate restTemplate;
    private final ProviderRateLimitService rateLimits;
    private final HttpClient webSocketHttpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    public String post(String endpoint, String payload) throws Exception {
        return postInternal(endpoint, payload, null);
    }

    public String post(Provider provider, String payload) throws Exception {
        rateLimits.beforeRequest(provider);
        try {
            String response = postInternal(provider.getRpcUrl(), payload, provider);
            rateLimits.success(provider);
            return response;
        } catch (RestClientResponseException error) {
            throw error;
        }
    }

    private String postInternal(String endpoint, String payload, Provider provider) throws Exception {
        URI uri = URI.create(endpoint);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        addBasicAuth(uri, headers);
        String scheme = uri.getScheme().toLowerCase();
        if (scheme.equals("ws") || scheme.equals("wss")) {
            try {
                return webSocket(uri, payload, headers);
            } catch (java.util.concurrent.TimeoutException error) {
                throw new RpcTransportException("UPSTREAM_TIMEOUT", error);
            } catch (Exception error) {
                throw new RpcTransportException("UPSTREAM_CONNECTIVITY", error);
            }
        }
        if (!scheme.equals("http") && !scheme.equals("https"))
            throw new IllegalArgumentException("RPC endpoint must use HTTP(S) or WS(S)");
        URI requestUri = withoutUserInfo(uri);
        try {
            return restTemplate.postForObject(requestUri, new HttpEntity<>(payload, headers), String.class);
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 429 && provider != null)
                rateLimits.upstreamRateLimited(provider, retryAfter(error));
            throw new RpcTransportException(error.getStatusCode().value() == 429
                    ? "UPSTREAM_RATE_LIMITED" : "UPSTREAM_HTTP_ERROR", error);
        } catch (ResourceAccessException error) {
            String code = error.getMessage() != null && error.getMessage().toLowerCase().contains("timed out")
                    ? "UPSTREAM_TIMEOUT" : "UPSTREAM_CONNECTIVITY";
            throw new RpcTransportException(code, error);
        }
    }

    private Duration retryAfter(RestClientResponseException error) {
        if (error.getResponseHeaders() == null) return null;
        String value = error.getResponseHeaders().getFirst("Retry-After");
        if (value == null || value.isBlank()) return null;
        try {
            return Duration.ofSeconds(Math.max(1, Long.parseLong(value.trim())));
        } catch (NumberFormatException ignored) {
            try {
                return Duration.between(Instant.now(),
                        ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            } catch (Exception invalidDate) {
                return null;
            }
        }
    }

    private String webSocket(URI uri, String payload, HttpHeaders headers) throws Exception {
        CompletableFuture<String> response = new CompletableFuture<>();
        StringBuilder message = new StringBuilder();
        WebSocket.Builder builder = webSocketHttpClient.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10));
        headers.forEach((name, values) -> values.forEach(value -> builder.header(name, value)));
        WebSocket socket = builder.buildAsync(withoutUserInfo(uri), new WebSocket.Listener() {
            @Override
            public void onOpen(WebSocket webSocket) {
                webSocket.request(1);
            }

            @Override
            public java.util.concurrent.CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                message.append(data);
                if (last) response.complete(message.toString());
                webSocket.request(1);
                return null;
            }

            @Override
            public java.util.concurrent.CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                if (!response.isDone())
                    response.completeExceptionally(new IllegalStateException("RPC WebSocket closed before a response"));
                return null;
            }

            @Override
            public void onError(WebSocket webSocket, Throwable error) {
                response.completeExceptionally(error);
            }
        }).get(10, TimeUnit.SECONDS);
        socket.sendText(payload, true).get(10, TimeUnit.SECONDS);
        try {
            return response.get(30, TimeUnit.SECONDS);
        } finally {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "request complete");
        }
    }

    private void addBasicAuth(URI uri, HttpHeaders headers) {
        String userInfo = uri.getUserInfo();
        if (userInfo != null && !userInfo.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder()
                    .encodeToString(userInfo.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private URI withoutUserInfo(URI uri) throws Exception {
        if (uri.getUserInfo() == null) return uri;
        return new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(), uri.getPath(), uri.getQuery(), uri.getFragment());
    }
}
