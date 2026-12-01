package com.example.custody.verification.binding;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class EthereumRlp {
    private EthereumRlp() {
    }

    /** Encodes a list of raw byte-string values (each value is RLP-string-encoded). */
    static byte[] encodeList(List<byte[]> rawValues) {
        List<byte[]> encoded = new ArrayList<>();
        for (byte[] value : rawValues) encoded.add(encode(value));
        return concatList(encoded);
    }

    /** Concatenates already-RLP-encoded items into a list. */
    static byte[] concatList(List<byte[]> rlpItems) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        for (byte[] item : rlpItems) payload.writeBytes(item);
        return encodeLength(payload.toByteArray(), 0xc0);
    }

    static byte[] encode(byte[] value) {
        if (value == null) value = new byte[0];
        if (value.length == 1 && Byte.toUnsignedInt(value[0]) < 0x80) return value;
        return encodeLength(value, 0x80);
    }

    static byte[] encodeQuantity(BigInteger value) {
        if (value == null || value.signum() == 0) return new byte[0];
        if (value.signum() < 0) throw new IllegalArgumentException("ETH_RLP_NEGATIVE");
        byte[] raw = value.toByteArray();
        if (raw[0] == 0) raw = Arrays.copyOfRange(raw, 1, raw.length);
        return encode(raw);
    }

    static byte[] encodeQuantity(long value) {
        return encodeQuantity(BigInteger.valueOf(value));
    }

    static List<byte[]> decodeList(byte[] input) {
        if (input == null || input.length == 0) throw new IllegalArgumentException("ETH_RLP_EMPTY");
        int prefix = Byte.toUnsignedInt(input[0]);
        if (prefix < 0xc0) throw new IllegalArgumentException("ETH_RLP_NOT_LIST");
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
        if (offset + listLen > input.length) throw new IllegalArgumentException("ETH_RLP_TRUNCATED");
        List<byte[]> items = new ArrayList<>();
        int cursor = offset;
        int end = offset + listLen;
        while (cursor < end) {
            Decoded item = decode(input, cursor);
            items.add(item.value());
            cursor = item.next();
        }
        if (cursor != end) throw new IllegalArgumentException("ETH_RLP_LIST_BOUNDS");
        return items;
    }

    static boolean isList(byte[] input) {
        return input != null && input.length > 0 && Byte.toUnsignedInt(input[0]) >= 0xc0;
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

    private static byte[] encodeLength(byte[] value, int offset) {
        if (value.length < 56) {
            byte[] out = new byte[1 + value.length];
            out[0] = (byte) (offset + value.length);
            System.arraycopy(value, 0, out, 1, value.length);
            return out;
        }
        byte[] lenBytes = BigInteger.valueOf(value.length).toByteArray();
        if (lenBytes[0] == 0) lenBytes = Arrays.copyOfRange(lenBytes, 1, lenBytes.length);
        byte[] out = new byte[1 + lenBytes.length + value.length];
        out[0] = (byte) (offset + 55 + lenBytes.length);
        System.arraycopy(lenBytes, 0, out, 1, lenBytes.length);
        System.arraycopy(value, 0, out, 1 + lenBytes.length, value.length);
        return out;
    }

    private record Decoded(byte[] value, int next) {
    }
}
