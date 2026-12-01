package com.example.custody.verification.binding;

import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.ec.CustomNamedCurves;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.jcajce.provider.digest.Keccak;
import org.bouncycastle.math.ec.ECAlgorithms;
import org.bouncycastle.math.ec.ECPoint;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Minimal decode of legacy + EIP-2718 typed transactions for custody field binding,
 * including secp256k1 sender recovery for {@code from}.
 */
@Component
public class EthereumTransactionDecoder {
    private static final X9ECParameters CURVE_PARAMS = CustomNamedCurves.getByName("secp256k1");
    private static final ECDomainParameters CURVE = new ECDomainParameters(
            CURVE_PARAMS.getCurve(), CURVE_PARAMS.getG(), CURVE_PARAMS.getN(), CURVE_PARAMS.getH());
    private static final BigInteger HALF_CURVE_ORDER = CURVE_PARAMS.getN().shiftRight(1);

    public DecodedTx decode(String rawHex) {
        byte[] raw = hexBytes(rawHex);
        if (raw.length == 0) throw new IllegalArgumentException("ETH_TX_RAW_EMPTY");
        int first = Byte.toUnsignedInt(raw[0]);
        // EIP-2718 typed envelope: unsigned type byte 0x00..0x7f, then RLP payload.
        if (first <= 0x7f) {
            byte[] payload = Arrays.copyOfRange(raw, 1, raw.length);
            List<byte[]> fields = EthereumRlp.decodeList(payload);
            if (first == 0x01) return decodeAccessList(fields);
            if (first == 0x02) return decodeDynamicFee(fields);
            throw new IllegalArgumentException("ETH_TX_TYPE_UNSUPPORTED");
        }
        List<byte[]> fields = EthereumRlp.decodeList(raw);
        if (fields.size() < 9) throw new IllegalArgumentException("ETH_TX_RLP_INVALID");
        BigInteger nonce = quantity(fields.get(0));
        BigInteger gasPrice = quantity(fields.get(1));
        BigInteger gas = quantity(fields.get(2));
        String to = address(fields.get(3));
        BigInteger value = quantity(fields.get(4));
        String input = data(fields.get(5));
        BigInteger v = quantity(fields.get(6));
        BigInteger r = quantity(fields.get(7));
        BigInteger s = quantity(fields.get(8));
        Long chainId = null;
        byte[] signingBody;
        int recId;
        if (v.equals(BigInteger.valueOf(27)) || v.equals(BigInteger.valueOf(28))) {
            recId = v.intValue() - 27;
            signingBody = EthereumRlp.encodeList(List.of(
                    fields.get(0), fields.get(1), fields.get(2), fields.get(3), fields.get(4), fields.get(5)));
        } else if (v.compareTo(BigInteger.valueOf(35)) >= 0) {
            chainId = v.subtract(BigInteger.valueOf(35)).divide(BigInteger.TWO).longValueExact();
            recId = v.subtract(BigInteger.valueOf(35)).subtract(BigInteger.valueOf(chainId).multiply(BigInteger.TWO))
                    .intValueExact();
            signingBody = EthereumRlp.encodeList(List.of(
                    fields.get(0), fields.get(1), fields.get(2), fields.get(3), fields.get(4), fields.get(5),
                    rawQuantity(BigInteger.valueOf(chainId)), new byte[0], new byte[0]));
        } else {
            throw new IllegalArgumentException("ETH_TX_V_INVALID");
        }
        String from = recoverSender(keccak(signingBody), r, s, recId);
        return new DecodedTx(0, from, to, value, input, nonce, gas, gasPrice, null, chainId);
    }

    public void requireMatches(JsonNodeFields fields, DecodedTx decoded) {
        if (fields.from() != null && !normalizeAddress(fields.from()).equalsIgnoreCase(decoded.from()))
            throw new IllegalArgumentException("ETH_TX_FROM_MISMATCH");
        if (fields.to() != null) {
            String expected = fields.to().isBlank() || "0x".equalsIgnoreCase(fields.to())
                    ? "" : normalizeAddress(fields.to());
            String actual = decoded.to() == null ? "" : decoded.to();
            if (!expected.equalsIgnoreCase(actual))
                throw new IllegalArgumentException("ETH_TX_TO_MISMATCH");
        }
        if (fields.value() != null && !parseQuantity(fields.value()).equals(decoded.value()))
            throw new IllegalArgumentException("ETH_TX_VALUE_MISMATCH");
        if (fields.input() != null && !normalizeHex(fields.input()).equalsIgnoreCase(decoded.input()))
            throw new IllegalArgumentException("ETH_TX_INPUT_MISMATCH");
        if (fields.nonce() != null && !parseQuantity(fields.nonce()).equals(decoded.nonce()))
            throw new IllegalArgumentException("ETH_TX_NONCE_MISMATCH");
        if (fields.gas() != null && !parseQuantity(fields.gas()).equals(decoded.gas()))
            throw new IllegalArgumentException("ETH_TX_GAS_MISMATCH");
        if (fields.gasPrice() != null) {
            if (decoded.gasPrice() == null)
                throw new IllegalArgumentException("ETH_TX_GAS_PRICE_UNEXPECTED");
            if (!parseQuantity(fields.gasPrice()).equals(decoded.gasPrice()))
                throw new IllegalArgumentException("ETH_TX_GAS_PRICE_MISMATCH");
        }
        if (fields.maxFeePerGas() != null) {
            if (decoded.maxFeePerGas() == null)
                throw new IllegalArgumentException("ETH_TX_MAX_FEE_UNEXPECTED");
            if (!parseQuantity(fields.maxFeePerGas()).equals(decoded.maxFeePerGas()))
                throw new IllegalArgumentException("ETH_TX_MAX_FEE_MISMATCH");
        }
        if (fields.maxPriorityFeePerGas() != null) {
            if (decoded.maxPriorityFeePerGas() == null)
                throw new IllegalArgumentException("ETH_TX_MAX_PRIORITY_UNEXPECTED");
            if (!parseQuantity(fields.maxPriorityFeePerGas()).equals(decoded.maxPriorityFeePerGas()))
                throw new IllegalArgumentException("ETH_TX_MAX_PRIORITY_MISMATCH");
        }
        if (fields.chainId() != null) {
            if (decoded.chainId() == null)
                throw new IllegalArgumentException("ETH_TX_CHAIN_ID_UNEXPECTED");
            if (parseQuantity(fields.chainId()).longValueExact() != decoded.chainId())
                throw new IllegalArgumentException("ETH_TX_CHAIN_ID_MISMATCH");
        }
        if (fields.type() != null) {
            long expectedType = parseQuantity(fields.type()).longValueExact();
            if (expectedType != decoded.type())
                throw new IllegalArgumentException("ETH_TX_TYPE_MISMATCH");
        }
    }

    private DecodedTx decodeAccessList(List<byte[]> fields) {
        // [chainId, nonce, gasPrice, gas, to, value, data, accessList, yParity, r, s]
        if (fields.size() < 11) throw new IllegalArgumentException("ETH_TX_RLP_INVALID");
        long chainId = quantity(fields.get(0)).longValueExact();
        BigInteger nonce = quantity(fields.get(1));
        BigInteger gasPrice = quantity(fields.get(2));
        BigInteger gas = quantity(fields.get(3));
        String to = address(fields.get(4));
        BigInteger value = quantity(fields.get(5));
        String input = data(fields.get(6));
        int recId = yParity(fields.get(8));
        BigInteger r = quantity(fields.get(9));
        BigInteger s = quantity(fields.get(10));
        byte[] signingBody = concatType((byte) 0x01, EthereumRlp.concatList(List.of(
                EthereumRlp.encode(fields.get(0)),
                EthereumRlp.encode(fields.get(1)),
                EthereumRlp.encode(fields.get(2)),
                EthereumRlp.encode(fields.get(3)),
                EthereumRlp.encode(fields.get(4)),
                EthereumRlp.encode(fields.get(5)),
                EthereumRlp.encode(fields.get(6)),
                preserveListItem(fields.get(7)))));
        String from = recoverSender(keccak(signingBody), r, s, recId);
        return new DecodedTx(1, from, to, value, input, nonce, gas, gasPrice, null, chainId);
    }

    private DecodedTx decodeDynamicFee(List<byte[]> fields) {
        // [chainId, nonce, maxPriorityFee, maxFee, gas, to, value, data, accessList, yParity, r, s]
        if (fields.size() < 12) throw new IllegalArgumentException("ETH_TX_RLP_INVALID");
        long chainId = quantity(fields.get(0)).longValueExact();
        BigInteger nonce = quantity(fields.get(1));
        BigInteger maxPriority = quantity(fields.get(2));
        BigInteger maxFee = quantity(fields.get(3));
        BigInteger gas = quantity(fields.get(4));
        String to = address(fields.get(5));
        BigInteger value = quantity(fields.get(6));
        String input = data(fields.get(7));
        int recId = yParity(fields.get(9));
        BigInteger r = quantity(fields.get(10));
        BigInteger s = quantity(fields.get(11));
        byte[] signingBody = concatType((byte) 0x02, EthereumRlp.concatList(List.of(
                EthereumRlp.encode(fields.get(0)),
                EthereumRlp.encode(fields.get(1)),
                EthereumRlp.encode(fields.get(2)),
                EthereumRlp.encode(fields.get(3)),
                EthereumRlp.encode(fields.get(4)),
                EthereumRlp.encode(fields.get(5)),
                EthereumRlp.encode(fields.get(6)),
                EthereumRlp.encode(fields.get(7)),
                preserveListItem(fields.get(8)))));
        String from = recoverSender(keccak(signingBody), r, s, recId);
        return new DecodedTx(2, from, to, value, input, nonce, gas, null, maxFee, chainId, maxPriority);
    }

    private byte[] preserveListItem(byte[] item) {
        // Access-list field may be stored as already-decoded list content or raw bytes;
        // decodeList returns the raw list item bytes for nested lists (full RLP item).
        if (item == null) return EthereumRlp.encode(new byte[0]);
        if (item.length > 0 && Byte.toUnsignedInt(item[0]) >= 0xc0) return item;
        return EthereumRlp.encode(item);
    }

    private int yParity(byte[] value) {
        BigInteger parity = quantity(value);
        if (!parity.equals(BigInteger.ZERO) && !parity.equals(BigInteger.ONE))
            throw new IllegalArgumentException("ETH_TX_Y_PARITY_INVALID");
        return parity.intValueExact();
    }

    private byte[] concatType(byte type, byte[] rlp) {
        byte[] out = new byte[1 + rlp.length];
        out[0] = type;
        System.arraycopy(rlp, 0, out, 1, rlp.length);
        return out;
    }

    private byte[] rawQuantity(BigInteger value) {
        if (value == null || value.signum() == 0) return new byte[0];
        byte[] raw = value.toByteArray();
        if (raw[0] == 0) return Arrays.copyOfRange(raw, 1, raw.length);
        return raw;
    }

    private String recoverSender(byte[] hash, BigInteger r, BigInteger s, int recId) {
        if (recId < 0 || recId > 3) throw new IllegalArgumentException("ETH_TX_RECID_INVALID");
        if (r.signum() <= 0 || s.signum() <= 0 || r.compareTo(CURVE.getN()) >= 0
                || s.compareTo(CURVE.getN()) >= 0)
            throw new IllegalArgumentException("ETH_TX_SIGNATURE_INVALID");
        if (s.compareTo(HALF_CURVE_ORDER) > 0)
            throw new IllegalArgumentException("ETH_TX_SIGNATURE_MALLEABLE");
        BigInteger n = CURVE.getN();
        BigInteger i = BigInteger.valueOf((long) recId / 2);
        BigInteger x = r.add(i.multiply(n));
        if (x.compareTo(CURVE.getCurve().getField().getCharacteristic()) >= 0)
            throw new IllegalArgumentException("ETH_TX_SIGNATURE_INVALID");
        byte[] compressed = new byte[33];
        compressed[0] = (byte) (recId % 2 == 0 ? 0x02 : 0x03);
        byte[] xBytes = unsignedBytes(x, 32);
        System.arraycopy(xBytes, 0, compressed, 1, 32);
        ECPoint R;
        try {
            R = CURVE.getCurve().decodePoint(compressed);
        } catch (Exception error) {
            throw new IllegalArgumentException("ETH_TX_SIGNATURE_INVALID");
        }
        if (!R.multiply(n).isInfinity())
            throw new IllegalArgumentException("ETH_TX_SIGNATURE_INVALID");
        BigInteger e = new BigInteger(1, hash);
        BigInteger eInv = BigInteger.ZERO.subtract(e).mod(n);
        BigInteger rInv = r.modInverse(n);
        ECPoint q = ECAlgorithms.sumOfTwoMultiplies(R, s.multiply(rInv).mod(n), CURVE.getG(),
                eInv.multiply(rInv).mod(n)).normalize();
        if (q.isInfinity()) throw new IllegalArgumentException("ETH_TX_SENDER_RECOVERY_FAILED");
        byte[] pub = q.getEncoded(false);
        byte[] address = Arrays.copyOfRange(keccak(Arrays.copyOfRange(pub, 1, pub.length)), 12, 32);
        return "0x" + HexFormat.of().formatHex(address);
    }

    private byte[] unsignedBytes(BigInteger value, int length) {
        byte[] raw = value.toByteArray();
        byte[] out = new byte[length];
        int srcPos = Math.max(0, raw.length - length);
        int destPos = Math.max(0, length - raw.length);
        System.arraycopy(raw, srcPos, out, destPos, length - destPos);
        return out;
    }

    private byte[] keccak(byte[] input) {
        Keccak.Digest256 digest = new Keccak.Digest256();
        digest.update(input, 0, input.length);
        return digest.digest();
    }

    private String address(byte[] value) {
        if (value == null || value.length == 0) return "";
        if (value.length != 20) throw new IllegalArgumentException("ETH_TX_TO_INVALID");
        return "0x" + HexFormat.of().formatHex(value);
    }

    private BigInteger quantity(byte[] value) {
        if (value == null || value.length == 0) return BigInteger.ZERO;
        return new BigInteger(1, value);
    }

    private String data(byte[] value) {
        if (value == null || value.length == 0) return "0x";
        return "0x" + HexFormat.of().formatHex(value);
    }

    private byte[] hexBytes(String value) {
        String normalized = strip0x(value);
        if (normalized.isBlank() || (normalized.length() & 1) == 1)
            throw new IllegalArgumentException("ETH_TX_HEX_INVALID");
        return HexFormat.of().parseHex(normalized);
    }

    private String normalizeAddress(String value) {
        String normalized = strip0x(value);
        if (normalized.length() != 40) throw new IllegalArgumentException("ETH_TX_TO_INVALID");
        return "0x" + normalized.toLowerCase(Locale.ROOT);
    }

    private String normalizeHex(String value) {
        String normalized = strip0x(value == null ? "0x" : value);
        if (normalized.isBlank()) return "0x";
        if ((normalized.length() & 1) == 1) normalized = "0" + normalized;
        return "0x" + normalized.toLowerCase(Locale.ROOT);
    }

    private String strip0x(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith("0x") ? normalized.substring(2) : normalized;
    }

    private BigInteger parseQuantity(String value) {
        String normalized = strip0x(value);
        if (normalized.isBlank()) return BigInteger.ZERO;
        return new BigInteger(normalized, 16);
    }

    public record DecodedTx(int type, String from, String to, BigInteger value, String input,
                            BigInteger nonce, BigInteger gas, BigInteger gasPrice,
                            BigInteger maxFeePerGas, Long chainId, BigInteger maxPriorityFeePerGas) {
        public DecodedTx(int type, String from, String to, BigInteger value, String input,
                         BigInteger nonce, BigInteger gas, BigInteger gasPrice,
                         BigInteger maxFeePerGas, Long chainId) {
            this(type, from, to, value, input, nonce, gas, gasPrice, maxFeePerGas, chainId, null);
        }
    }

    public record JsonNodeFields(String from, String to, String value, String input, String nonce,
                                 String gas, String gasPrice, String maxFeePerGas,
                                 String maxPriorityFeePerGas, String chainId, String type) {
    }
}
