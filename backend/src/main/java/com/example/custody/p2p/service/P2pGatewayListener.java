package com.example.custody.p2p.service;

import com.example.custody.p2p.entity.P2pNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@RequiredArgsConstructor
@Slf4j
public class P2pGatewayListener implements SmartLifecycle {
    private final P2pNodeService nodeService;
    private final P2pConnectionTracker connectionTracker;
    @Value("${app.p2p.enabled:false}")
    private boolean enabled;
    @Value("${app.p2p.listen-address:0.0.0.0}")
    private String listenAddress;
    @Value("${app.p2p.bitcoin-listen-port:8333}")
    private int bitcoinPort;
    @Value("${app.p2p.bitcoin-signet-listen-port:38333}")
    private int bitcoinSignetPort;
    @Value("${app.p2p.dogecoin-listen-port:22556}")
    private int dogecoinPort;
    @Value("${app.p2p.litecoin-listen-port:9333}")
    private int litecoinPort;
    @Value("${app.p2p.max-connections:64}")
    private int maxConnections;

    private volatile boolean running;
    private final List<ServerSocket> listeners = new ArrayList<>();
    private ExecutorService workers;
    private Semaphore connectionSlots;

    @Override
    public synchronized void start() {
        if (running || !enabled) return;
        workers = new ThreadPoolExecutor(16, 128, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(256), runnable -> {
            Thread thread = new Thread(runnable, "p2p-gateway-worker");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
        connectionSlots = new Semaphore(Math.max(1, maxConnections));
        running = true;
        bind("BITCOIN_MAINNET", bitcoinPort);
        bind("BITCOIN_SIGNET", bitcoinSignetPort);
        bind("DOGECOIN_MAINNET", dogecoinPort);
        bind("LITECOIN_MAINNET", litecoinPort);
        if (listeners.isEmpty()) {
            running = false;
            workers.shutdownNow();
            log.error("P2P gateway is enabled but no network listener could be started");
        }
    }

    private void bind(String networkCode, int port) {
        try {
            ServerSocket listener = new ServerSocket();
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(listenAddress, port));
            listeners.add(listener);
            workers.submit(() -> acceptLoop(networkCode, listener));
            log.info("P2P gateway listener started: network={}", networkCode);
        } catch (IOException error) {
            log.error("Could not bind P2P listener: network={}, errorType={}",
                    networkCode, error.getClass().getSimpleName());
        }
    }

    private void acceptLoop(String networkCode, ServerSocket listener) {
        while (running && !listener.isClosed()) {
            try {
                Socket inbound = listener.accept();
                inbound.setTcpNoDelay(true);
                try {
                    workers.submit(() -> routeConnection(networkCode, inbound));
                } catch (RejectedExecutionException overloaded) {
                    close(inbound);
                }
            } catch (IOException error) {
                if (!listener.isClosed()) log.warn("P2P accept failed: network={}, errorType={}",
                        networkCode, error.getClass().getSimpleName());
            }
        }
    }

    private void routeConnection(String networkCode, Socket inbound) {
        if (!connectionSlots.tryAcquire()) {
            close(inbound);
            return;
        }
        List<P2pNode> candidates;
        try {
            candidates = nodeService.candidatesForConnection(networkCode);
        } catch (RuntimeException error) {
            close(inbound);
            connectionSlots.release();
            return;
        }
        if (candidates.isEmpty()) {
            close(inbound);
            connectionSlots.release();
            return;
        }
        P2pNode selected = null;
        Socket upstream = null;
        int selectedIndex = -1;
        for (int index = 0; index < candidates.size(); index++) {
            P2pNode candidate = candidates.get(index);
            Socket attempt = new Socket();
            try {
                attempt.setTcpNoDelay(true);
                attempt.setKeepAlive(true);
                attempt.connect(new InetSocketAddress(candidate.getHost(), candidate.getPort()), 3000);
                selected = candidate;
                upstream = attempt;
                selectedIndex = index;
                break;
            } catch (IOException error) {
                close(attempt);
                try {
                    nodeService.markTransportFailure(candidate.getId(), "P2P_UPSTREAM_CONNECT_FAILED");
                } catch (RuntimeException persistenceError) {
                    log.warn("Could not mark failed P2P upstream {} as unhealthy: {}", candidate.getId(),
                            persistenceError.getClass().getSimpleName());
                }
                log.warn("P2P upstream connection failed: network={}, nodeId={}; trying next candidate",
                        networkCode, candidate.getId());
            }
        }
        if (selected == null) {
            close(inbound);
            connectionSlots.release();
            return;
        }
        final P2pNode target = selected;
        final Socket backend = upstream;
        AtomicBoolean finished = new AtomicBoolean();
        try {
            connectionTracker.opened(target.getId());
            try {
                nodeService.recordGatewaySession(target.getId());
            } catch (RuntimeException persistenceError) {
                log.warn("Could not persist last gateway session for node {}: {}", target.getId(),
                        persistenceError.getClass().getSimpleName());
            }
            if (selectedIndex > 0) {
                log.warn("P2P failover selected a backup upstream: network={}, skippedCandidates={}, nodeId={}",
                        networkCode, selectedIndex, target.getId());
            }
            log.info("P2P peer session routed: network={}, nodeId={}", networkCode, target.getId());
            workers.submit(() -> relay(inbound, backend, target.getId(), networkCode, false, finished));
            workers.submit(() -> relay(backend, inbound, target.getId(), networkCode, true, finished));
        } catch (RejectedExecutionException overloaded) {
            if (finished.compareAndSet(false, true)) {
                close(inbound);
                close(backend);
                connectionTracker.closed(target.getId());
                connectionSlots.release();
            }
        }
    }

    private void relay(Socket source, Socket destination, Long nodeId, String networkCode,
                       boolean upstreamSource, AtomicBoolean finished) {
        InputStream input;
        OutputStream output;
        try {
            input = source.getInputStream();
        } catch (IOException error) {
            if (upstreamSource && !finished.get()) markUpstreamFailure(nodeId, networkCode, error);
            finishRelay(source, destination, nodeId, finished);
            return;
        }
        try {
            output = destination.getOutputStream();
        } catch (IOException error) {
            if (!upstreamSource && !finished.get()) markUpstreamFailure(nodeId, networkCode, error);
            finishRelay(source, destination, nodeId, finished);
            return;
        }
        try {
            byte[] buffer = new byte[16 * 1024];
            while (!finished.get()) {
                int count;
                try {
                    count = input.read(buffer);
                } catch (IOException error) {
                    if (upstreamSource && !finished.get()) markUpstreamFailure(nodeId, networkCode, error);
                    break;
                }
                if (count < 0) {
                    if (upstreamSource && !finished.get()) markUpstreamFailure(nodeId, networkCode, null);
                    break;
                }
                try {
                    output.write(buffer, 0, count);
                    output.flush();
                } catch (IOException error) {
                    if (!upstreamSource && !finished.get()) markUpstreamFailure(nodeId, networkCode, error);
                    break;
                }
            }
        } finally {
            finishRelay(source, destination, nodeId, finished);
        }
    }

    private void finishRelay(Socket source, Socket destination, Long nodeId, AtomicBoolean finished) {
        if (finished.compareAndSet(false, true)) {
            close(source);
            close(destination);
            connectionTracker.closed(nodeId);
            connectionSlots.release();
        }
    }

    private void markUpstreamFailure(Long nodeId, String networkCode, IOException error) {
        String reason = error == null ? "P2P_UPSTREAM_CLOSED" : "P2P_UPSTREAM_TRANSPORT_FAILED";
        try {
            nodeService.markTransportFailure(nodeId, reason);
        } catch (RuntimeException persistenceError) {
            log.warn("Could not mark failed P2P upstream {} as unhealthy: {}", nodeId,
                    persistenceError.getClass().getSimpleName());
        }
        log.warn("P2P upstream session ended: network={}, node={}; reconnecting peers will use an eligible backup node",
                networkCode, nodeId, error);
    }

    private void close(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    @Override
    public synchronized void stop() {
        running = false;
        listeners.forEach(listener -> {
            try {
                listener.close();
            } catch (IOException ignored) {
            }
        });
        listeners.clear();
        if (workers != null) workers.shutdownNow();
    }

    @Override
    public void stop(Runnable callback) {
        stop();
        callback.run();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
