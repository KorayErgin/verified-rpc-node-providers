package com.example.custody.verification.binding;

import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.ec.CustomNamedCurves;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.crypto.params.ECPrivateKeyParameters;
import org.bouncycastle.crypto.signers.ECDSASigner;
import org.bouncycastle.jcajce.provider.digest.Keccak;
import org.bouncycastle.math.ec.ECPoint;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EthereumTransactionDecoderTest {
    private final EthereumTransactionDecoder decoder = new EthereumTransactionDecoder();
    private static final X9ECParameters CURVE_PARAMS = CustomNamedCurves.getByName("secp256k1");
    private static final ECDomainParameters CURVE = new ECDomainParameters(
            CURVE_PARAMS.getCurve(), CURVE_PARAMS.getG(), CURVE_PARAMS.getN(), CURVE_PARAMS.getH());

    @Test
    void decodesLegacyTransactionFieldsAndSender() {
        BigInteger privateKey = new BigInteger("1", 16);
        String expectedFrom = addressFromPrivateKey(privateKey);
        String to = "0x" + "11".repeat(20);
        byte[] raw = signedLegacy(privateKey, HexFormat.of().parseHex("11".repeat(20)),
                BigInteger.TEN, new byte[]{0x01, 0x02});

        var decoded = decoder.decode("0x" + HexFormat.of().formatHex(raw));
        assertThat(decoded.type()).isEqualTo(0);
        assertThat(decoded.to()).isEqualToIgnoringCase(to);
        assertThat(decoded.value()).isEqualTo(BigInteger.TEN);
        assertThat(decoded.input()).isEqualTo("0x0102");
        assertThat(decoded.nonce()).isEqualTo(BigInteger.ZERO);
        assertThat(decoded.gas()).isEqualTo(BigInteger.valueOf(0x52));
        assertThat(decoded.gasPrice()).isEqualTo(BigInteger.ONE);
        assertThat(decoded.from()).isEqualToIgnoringCase(expectedFrom);
    }

    @Test
    void rejectsFieldMismatchAgainstDecodedRaw() {
        BigInteger privateKey = new BigInteger("2", 16);
        byte[] raw = signedLegacy(privateKey, HexFormat.of().parseHex("11".repeat(20)),
                BigInteger.TEN, new byte[]{0x01, 0x02});
        var decoded = decoder.decode("0x" + HexFormat.of().formatHex(raw));

        assertThatThrownBy(() -> decoder.requireMatches(
                new EthereumTransactionDecoder.JsonNodeFields(
                        "0x" + "22".repeat(20), "0x" + "11".repeat(20), "0xa", "0x0102",
                        null, null, null, null, null, null, null),
                decoded))
                .hasMessage("ETH_TX_FROM_MISMATCH");
        assertThatThrownBy(() -> decoder.requireMatches(
                new EthereumTransactionDecoder.JsonNodeFields(
                        decoded.from(), "0x" + "11".repeat(20), "0x1", "0x0102",
                        null, null, null, null, null, null, null),
                decoded))
                .hasMessage("ETH_TX_VALUE_MISMATCH");
        assertThatThrownBy(() -> decoder.requireMatches(
                new EthereumTransactionDecoder.JsonNodeFields(
                        decoded.from(), "0x" + "11".repeat(20), "0xa", "0x0102",
                        "0x1", null, null, null, null, null, null),
                decoded))
                .hasMessage("ETH_TX_NONCE_MISMATCH");
        assertThatThrownBy(() -> decoder.requireMatches(
                new EthereumTransactionDecoder.JsonNodeFields(
                        decoded.from(), "0x" + "11".repeat(20), "0xa", "0x0102",
                        null, "0x1", null, null, null, null, null),
                decoded))
                .hasMessage("ETH_TX_GAS_MISMATCH");
    }

    private byte[] signedLegacy(BigInteger privateKey, byte[] to, BigInteger value, byte[] data) {
        List<byte[]> unsigned = List.of(
                new byte[0],
                new byte[]{0x01},
                new byte[]{0x52},
                to,
                rawQuantity(value),
                data);
        byte[] signingBody = EthereumRlp.encodeList(unsigned);
        ECDSASigner signer = new ECDSASigner();
        signer.init(true, new ECPrivateKeyParameters(privateKey, CURVE));
        BigInteger[] rs = signer.generateSignature(keccak(signingBody));
        BigInteger r = rs[0];
        BigInteger s = rs[1];
        BigInteger half = CURVE.getN().shiftRight(1);
        if (s.compareTo(half) > 0) s = CURVE.getN().subtract(s);
        String expectedFrom = addressFromPrivateKey(privateKey);
        for (int recId = 0; recId < 2; recId++) {
            byte[] candidate = EthereumRlp.encodeList(List.of(
                    unsigned.get(0), unsigned.get(1), unsigned.get(2), unsigned.get(3),
                    unsigned.get(4), unsigned.get(5),
                    rawQuantity(BigInteger.valueOf(27 + recId)),
                    rawQuantity(r),
                    rawQuantity(s)));
            try {
                var decoded = decoder.decode("0x" + HexFormat.of().formatHex(candidate));
                if (expectedFrom.equalsIgnoreCase(decoded.from())) return candidate;
            } catch (RuntimeException ignored) {
            }
        }
        throw new IllegalStateException("unable to create recoverable signature");
    }

    private static String addressFromPrivateKey(BigInteger privateKey) {
        ECPoint point = CURVE.getG().multiply(privateKey).normalize();
        byte[] pub = point.getEncoded(false);
        byte[] hash = keccak(Arrays.copyOfRange(pub, 1, pub.length));
        return "0x" + HexFormat.of().formatHex(Arrays.copyOfRange(hash, 12, 32));
    }

    private static byte[] keccak(byte[] input) {
        Keccak.Digest256 digest = new Keccak.Digest256();
        digest.update(input, 0, input.length);
        return digest.digest();
    }

    private static byte[] rawQuantity(BigInteger value) {
        if (value.signum() == 0) return new byte[0];
        byte[] raw = value.toByteArray();
        return raw[0] == 0 ? Arrays.copyOfRange(raw, 1, raw.length) : raw;
    }
}
