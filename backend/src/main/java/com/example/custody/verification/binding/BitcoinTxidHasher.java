package com.example.custody.verification.binding;

import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

@Component
public class BitcoinTxidHasher {
    public String txidFromRawHex(String rawHex) {
        ParsedTx parsed = parse(rawHex);
        return HexFormat.of().formatHex(reverse(doubleSha256(parsed.txidPreimage())));
    }

    public void requireTxidMatch(String expectedTxid, String rawHex) {
        String actual = txidFromRawHex(rawHex);
        if (!normalize(expectedTxid).equals(actual))
            throw new IllegalArgumentException("BITCOIN_TXID_HASH_MISMATCH");
    }

    public DecodedOutput requireOutput(String rawHex, int vout) {
        ParsedTx parsed = parse(rawHex);
        if (vout < 0 || vout >= parsed.outputs().size())
            throw new IllegalArgumentException("BITCOIN_VOUT_OUT_OF_RANGE");
        return parsed.outputs().get(vout);
    }

    private ParsedTx parse(String rawHex) {
        byte[] raw = parseHex(rawHex);
        ByteBuffer buffer = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        ByteArrayOutputStream txidStream = new ByteArrayOutputStream();
        int version = buffer.getInt();
        writeInt32(txidStream, version);

        boolean segwit = false;
        if (buffer.remaining() >= 2
                && buffer.get(buffer.position()) == 0x00
                && buffer.get(buffer.position() + 1) == 0x01) {
            buffer.get();
            buffer.get();
            segwit = true;
        }

        long vinCount = readVarInt(buffer);
        writeVarInt(txidStream, vinCount);
        for (long i = 0; i < vinCount; i++) {
            byte[] prevout = new byte[36];
            buffer.get(prevout);
            txidStream.writeBytes(prevout);
            long scriptLen = readVarInt(buffer);
            byte[] script = readBytes(buffer, (int) scriptLen);
            writeVarInt(txidStream, scriptLen);
            txidStream.writeBytes(script);
            int sequence = buffer.getInt();
            writeInt32(txidStream, sequence);
        }

        long voutCount = readVarInt(buffer);
        writeVarInt(txidStream, voutCount);
        List<DecodedOutput> outputs = new ArrayList<>();
        for (long i = 0; i < voutCount; i++) {
            long value = buffer.getLong();
            writeInt64(txidStream, value);
            long scriptLen = readVarInt(buffer);
            byte[] script = readBytes(buffer, (int) scriptLen);
            writeVarInt(txidStream, scriptLen);
            txidStream.writeBytes(script);
            outputs.add(new DecodedOutput(value, HexFormat.of().formatHex(script)));
        }

        if (segwit) {
            for (long i = 0; i < vinCount; i++) {
                long items = readVarInt(buffer);
                for (long j = 0; j < items; j++) {
                    long len = readVarInt(buffer);
                    skip(buffer, (int) len);
                }
            }
        }

        if (buffer.remaining() < 4)
            throw new IllegalArgumentException("BITCOIN_TX_TRUNCATED");
        int locktime = buffer.getInt();
        writeInt32(txidStream, locktime);
        if (buffer.remaining() != 0)
            throw new IllegalArgumentException("BITCOIN_TX_TRAILING_BYTES");
        return new ParsedTx(txidStream.toByteArray(), outputs);
    }

    private byte[] doubleSha256(byte[] input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return digest.digest(digest.digest(input));
        } catch (Exception error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }

    private byte[] parseHex(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("0x")) normalized = normalized.substring(2);
        if (normalized.isBlank() || (normalized.length() & 1) == 1)
            throw new IllegalArgumentException("BITCOIN_TX_HEX_INVALID");
        return HexFormat.of().parseHex(normalized);
    }

    private String normalize(String txid) {
        String normalized = txid == null ? "" : txid.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("0x")) normalized = normalized.substring(2);
        if (normalized.length() != 64) throw new IllegalArgumentException("BITCOIN_TXID_INVALID");
        return normalized;
    }

    private long readVarInt(ByteBuffer buffer) {
        int first = Byte.toUnsignedInt(buffer.get());
        if (first < 0xfd) return first;
        if (first == 0xfd) return Short.toUnsignedInt(buffer.getShort());
        if (first == 0xfe) return Integer.toUnsignedLong(buffer.getInt());
        return buffer.getLong();
    }

    private byte[] readBytes(ByteBuffer buffer, int length) {
        if (length < 0 || buffer.remaining() < length)
            throw new IllegalArgumentException("BITCOIN_TX_TRUNCATED");
        byte[] value = new byte[length];
        buffer.get(value);
        return value;
    }

    private void skip(ByteBuffer buffer, int length) {
        if (length < 0 || buffer.remaining() < length)
            throw new IllegalArgumentException("BITCOIN_TX_TRUNCATED");
        buffer.position(buffer.position() + length);
    }

    private void writeVarInt(ByteArrayOutputStream out, long value) {
        if (value < 0xfd) {
            out.write((int) value);
        } else if (value <= 0xffff) {
            out.write(0xfd);
            out.write((int) (value & 0xff));
            out.write((int) ((value >> 8) & 0xff));
        } else if (value <= 0xffffffffL) {
            out.write(0xfe);
            writeInt32(out, (int) value);
        } else {
            out.write(0xff);
            writeInt64(out, value);
        }
    }

    private void writeInt32(ByteArrayOutputStream out, int value) {
        out.write(value & 0xff);
        out.write((value >> 8) & 0xff);
        out.write((value >> 16) & 0xff);
        out.write((value >> 24) & 0xff);
    }

    private void writeInt64(ByteArrayOutputStream out, long value) {
        for (int i = 0; i < 8; i++) out.write((int) ((value >> (8 * i)) & 0xff));
    }

    private byte[] reverse(byte[] input) {
        byte[] out = Arrays.copyOf(input, input.length);
        for (int i = 0; i < out.length / 2; i++) {
            byte tmp = out[i];
            out[i] = out[out.length - 1 - i];
            out[out.length - 1 - i] = tmp;
        }
        return out;
    }

    public record DecodedOutput(long valueSats, String scriptHex) {
    }

    private record ParsedTx(byte[] txidPreimage, List<DecodedOutput> outputs) {
    }
}
