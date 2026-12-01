package com.example.custody.client;

import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;

/**
 * Performs a real Bitcoin-family P2P version/verack handshake and reads the peer-advertised height.
 */
@Component
public class UtxoP2pPollingClient {
    private static final int PROTOCOL_VERSION = 70016;
    private static final int MAX_MESSAGE_SIZE = 2 * 1024 * 1024;

    public PeerSnapshot poll(String networkCode, String host, int port) throws IOException {
        return poll(networkCode, host, port, 0);
    }

    public PeerSnapshot pollAndHold(String networkCode, String host, int port, long holdAfterHandshakeMs) throws IOException {
        return poll(networkCode, host, port, Math.max(0, holdAfterHandshakeMs));
    }

    /** Opens a peer session and keeps servicing it until the returned handle is closed or the peer disconnects. */
    public PersistentSession connectPersistent(String networkCode, String host, int port) throws IOException {
        byte[] magic = messageMagic(networkCode);
        long started = System.nanoTime();
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), 4000);
            socket.setSoTimeout(1000);
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            output.write(message(magic, "version", versionPayload()));
            output.flush();

            boolean receivedVersion = false;
            boolean receivedVerack = false;
            long peerHeight = -1;
            int peerVersion = -1;
            long deadline = System.nanoTime() + 8_000_000_000L;
            while ((!receivedVersion || !receivedVerack) && System.nanoTime() < deadline) {
                try {
                    P2pMessage incoming = readMessage(socket.getInputStream(), magic);
                    if ("version".equals(incoming.command())) {
                        VersionInfo info = parseVersion(incoming.payload());
                        peerHeight = info.startHeight();
                        peerVersion = info.protocolVersion();
                        receivedVersion = true;
                        output.write(message(magic, "verack", new byte[0]));
                        output.flush();
                    } else if ("verack".equals(incoming.command())) {
                        receivedVerack = true;
                    } else if ("ping".equals(incoming.command())) {
                        output.write(message(magic, "pong", incoming.payload()));
                        output.flush();
                    }
                } catch (java.net.SocketTimeoutException ignored) {
                    // Keep waiting until both sides have completed the handshake.
                }
            }
            if (!receivedVersion || !receivedVerack || peerHeight < 0) {
                throw new IOException("Peer did not complete a valid version/verack handshake");
            }
            PeerSnapshot snapshot = new PeerSnapshot(peerHeight, peerVersion,
                    (System.nanoTime() - started) / 1_000_000, Instant.now());
            PersistentSession session = new PersistentSession(socket, output, magic, snapshot);
            session.start();
            return session;
        } catch (IOException | RuntimeException error) {
            try { socket.close(); } catch (IOException ignored) { }
            throw error;
        }
    }

    public final class PersistentSession implements AutoCloseable {
        private final Socket socket;
        private final DataOutputStream output;
        private final byte[] magic;
        private final PeerSnapshot snapshot;
        private volatile IOException failure;
        private volatile boolean closed;

        private PersistentSession(Socket socket, DataOutputStream output, byte[] magic, PeerSnapshot snapshot) {
            this.socket = socket;
            this.output = output;
            this.magic = magic;
            this.snapshot = snapshot;
        }

        private void start() {
            Thread worker = new Thread(this::maintain, "utxo-p2p-smoke-session");
            worker.setDaemon(true);
            worker.start();
        }

        private void maintain() {
            long nextPingAt = System.nanoTime() + 30_000_000_000L;
            try {
                while (!closed && !socket.isClosed()) {
                    if (System.nanoTime() >= nextPingAt) {
                        byte[] nonce = new byte[8];
                        long value = java.util.concurrent.ThreadLocalRandom.current().nextLong();
                        for (int index = 0; index < nonce.length; index++) nonce[index] = (byte) (value >>> (8 * index));
                        write("ping", nonce);
                        nextPingAt = System.nanoTime() + 30_000_000_000L;
                    }
                    try {
                        P2pMessage incoming = readMessage(socket.getInputStream(), magic);
                        if ("ping".equals(incoming.command())) write("pong", incoming.payload());
                    } catch (java.net.SocketTimeoutException ignored) {
                        // Periodically wake to send a keepalive ping and check shutdown.
                    }
                }
            } catch (IOException error) {
                failure = error;
                closed = true;
                try { socket.close(); } catch (IOException ignored) { }
            }
        }

        private synchronized void write(String command, byte[] payload) throws IOException {
            output.write(message(magic, command, payload));
            output.flush();
        }

        public PeerSnapshot snapshot() { return snapshot; }
        public boolean isConnected() { return !closed && socket.isConnected() && !socket.isClosed(); }
        public String failureMessage() { return failure == null ? null : failure.getMessage(); }

        @Override
        public void close() {
            closed = true;
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    private PeerSnapshot poll(String networkCode, String host, int port, long holdAfterHandshakeMs) throws IOException {
        byte[] magic = messageMagic(networkCode);
        long started = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 4000);
            socket.setSoTimeout(5000);
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            output.write(message(magic, "version", versionPayload()));
            output.flush();

            boolean receivedVersion = false;
            boolean receivedVerack = false;
            long peerHeight = -1;
            int peerVersion = -1;
            long deadline = System.nanoTime() + 8_000_000_000L;
            while ((!receivedVersion || !receivedVerack) && System.nanoTime() < deadline) {
                int remainingMillis = (int) Math.max(1, (deadline - System.nanoTime()) / 1_000_000);
                socket.setSoTimeout(Math.min(5000, remainingMillis));
                P2pMessage incoming = readMessage(socket.getInputStream(), magic);
                if ("version".equals(incoming.command())) {
                    VersionInfo info = parseVersion(incoming.payload());
                    peerHeight = info.startHeight();
                    peerVersion = info.protocolVersion();
                    receivedVersion = true;
                    output.write(message(magic, "verack", new byte[0]));
                    output.flush();
                } else if ("verack".equals(incoming.command())) {
                    receivedVerack = true;
                }
            }
            if (!receivedVersion || !receivedVerack || peerHeight < 0) {
                throw new IOException("Peer did not complete a valid version/verack handshake");
            }
            long latencyMs = (System.nanoTime() - started) / 1_000_000;
            if (holdAfterHandshakeMs > 0) {
                keepSessionAlive(output, magic, holdAfterHandshakeMs);
            }
            return new PeerSnapshot(peerHeight, peerVersion, latencyMs, Instant.now());
        } catch (java.net.SocketTimeoutException timeout) {
            throw new IOException("P2P peer handshake timed out", timeout);
        }
    }

    private void keepSessionAlive(DataOutputStream output, byte[] magic, long holdMs) throws IOException {
        long deadline = System.nanoTime() + holdMs * 1_000_000;
        while (System.nanoTime() < deadline) {
            long remainingMs = Math.max(1, (deadline - System.nanoTime()) / 1_000_000);
            try {
                Thread.sleep(Math.min(5000, remainingMs));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("P2P probe was interrupted", interrupted);
            }
            byte[] nonce = new byte[8];
            long value = java.util.concurrent.ThreadLocalRandom.current().nextLong();
            for (int index = 0; index < nonce.length; index++) nonce[index] = (byte) (value >>> (8 * index));
            output.write(message(magic, "ping", nonce));
            output.flush();
        }
    }

    private byte[] versionPayload() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(128);
        DataOutputStream payload = new DataOutputStream(bytes);
        writeIntLE(payload, PROTOCOL_VERSION);
        writeLongLE(payload, 0); // services
        writeLongLE(payload, Instant.now().getEpochSecond());
        writeNetworkAddress(payload); // receiver
        writeNetworkAddress(payload); // sender
        writeLongLE(payload, java.util.concurrent.ThreadLocalRandom.current().nextLong());
        byte[] userAgent = "/unified-custody:1.0/".getBytes(StandardCharsets.US_ASCII);
        writeCompactSize(payload, userAgent.length);
        payload.write(userAgent);
        writeIntLE(payload, 0); // local starting height
        payload.writeByte(0); // do not request transaction relay
        payload.flush();
        return bytes.toByteArray();
    }

    private void writeNetworkAddress(DataOutputStream output) throws IOException {
        writeLongLE(output, 0); // services
        byte[] ipv6 = new byte[16];
        ipv6[10] = (byte) 0xff;
        ipv6[11] = (byte) 0xff;
        output.write(ipv6); // IPv4-mapped unspecified address
        output.writeShort(0); // network-byte-order port
    }

    private VersionInfo parseVersion(byte[] payload) throws IOException {
        if (payload.length < 85) throw new IOException("Peer returned a truncated version message");
        ByteBuffer input = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
        int peerVersion = input.getInt();
        input.position(80); // version, services, timestamp, two network addresses, and nonce
        long userAgentLength = readCompactSize(input);
        if (userAgentLength > 256 || input.remaining() < userAgentLength + 4) {
            throw new IOException("Peer returned an invalid version user-agent field");
        }
        input.position(input.position() + (int) userAgentLength);
        int height = input.getInt();
        return new VersionInfo(peerVersion, height);
    }

    private P2pMessage readMessage(java.io.InputStream input, byte[] expectedMagic) throws IOException {
        byte[] header = readFully(input, 24);
        if (!Arrays.equals(Arrays.copyOfRange(header, 0, 4), expectedMagic)) {
            throw new IOException("Peer responded with a different network magic");
        }
        int commandEnd = 4;
        while (commandEnd < 16 && header[commandEnd] != 0) commandEnd++;
        String command = new String(header, 4, commandEnd - 4, StandardCharsets.US_ASCII);
        long length = Integer.toUnsignedLong(ByteBuffer.wrap(header, 16, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
        if (length > MAX_MESSAGE_SIZE) throw new IOException("Peer P2P message exceeds the allowed size");
        byte[] payload = readFully(input, (int) length);
        byte[] checksum = Arrays.copyOf(doubleSha256(payload), 4);
        if (!Arrays.equals(checksum, Arrays.copyOfRange(header, 20, 24))) {
            throw new IOException("Peer P2P message checksum is invalid");
        }
        return new P2pMessage(command, payload);
    }

    private byte[] message(byte[] magic, String command, byte[] payload) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(24 + payload.length);
        DataOutputStream output = new DataOutputStream(bytes);
        output.write(magic);
        byte[] commandBytes = command.getBytes(StandardCharsets.US_ASCII);
        output.write(commandBytes);
        output.write(new byte[12 - commandBytes.length]);
        writeIntLE(output, payload.length);
        output.write(doubleSha256(payload), 0, 4);
        output.write(payload);
        output.flush();
        return bytes.toByteArray();
    }

    private byte[] messageMagic(String networkCode) throws IOException {
        return switch (networkCode.toUpperCase(Locale.ROOT)) {
            case "BITCOIN_MAINNET" -> hex("f9beb4d9");
            case "BITCOIN_SIGNET" -> hex("0a03cf40"); // Default Bitcoin Core Signet challenge.
            case "DOGECOIN_MAINNET" -> hex("c0c0c0c0");
            case "LITECOIN_MAINNET" -> hex("fbc0b6db");
            default -> throw new IOException("P2P handshake is not supported for " + networkCode);
        };
    }

    private byte[] doubleSha256(byte[] input) throws IOException {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return sha256.digest(sha256.digest(input));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IOException("SHA-256 is unavailable", impossible);
        }
    }

    private byte[] readFully(java.io.InputStream input, int length) throws IOException {
        byte[] bytes = input.readNBytes(length);
        if (bytes.length != length) throw new EOFException("Peer closed the connection during a P2P message");
        return bytes;
    }

    private long readCompactSize(ByteBuffer input) throws IOException {
        if (!input.hasRemaining()) throw new IOException("Missing compact size value");
        int first = Byte.toUnsignedInt(input.get());
        if (first < 253) return first;
        int size = first == 253 ? 2 : first == 254 ? 4 : 8;
        if (input.remaining() < size) throw new IOException("Truncated compact size value");
        long value = 0;
        for (int index = 0; index < size; index++) value |= (long) Byte.toUnsignedInt(input.get()) << (8 * index);
        return value;
    }

    private void writeCompactSize(DataOutputStream output, long value) throws IOException {
        if (value < 253) output.writeByte((int) value);
        else if (value <= 0xffff) {
            output.writeByte(253);
            output.writeByte((int) value);
            output.writeByte((int) (value >>> 8));
        } else throw new IOException("User-agent is too long");
    }

    private void writeIntLE(DataOutputStream output, int value) throws IOException {
        output.writeByte(value);
        output.writeByte(value >>> 8);
        output.writeByte(value >>> 16);
        output.writeByte(value >>> 24);
    }

    private void writeLongLE(DataOutputStream output, long value) throws IOException {
        for (int index = 0; index < 8; index++) output.writeByte((int) (value >>> (8 * index)));
    }

    private byte[] hex(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int index = 0; index < result.length; index++)
            result[index] = (byte) Integer.parseInt(value.substring(index * 2, index * 2 + 2), 16);
        return result;
    }

    public record PeerSnapshot(long height, int protocolVersion, long latencyMs, Instant checkedAt) {
    }

    private record VersionInfo(int protocolVersion, long startHeight) {
    }

    private record P2pMessage(String command, byte[] payload) {
    }
}
