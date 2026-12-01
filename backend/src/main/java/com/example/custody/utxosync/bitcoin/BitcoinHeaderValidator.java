package com.example.custody.utxosync.bitcoin;

import com.example.custody.utxosync.entity.UtxoBlockHeader;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.repository.UtxoBlockHeaderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

@Component
@RequiredArgsConstructor
public class BitcoinHeaderValidator {
    static final BigInteger POW_LIMIT = compactToTarget(0x1d00ffffL);
    private static final BigInteger TWO_256 = BigInteger.ONE.shiftLeft(256);
    private static final long TARGET_TIMESPAN = 14L * 24 * 60 * 60;
    private static final int RETARGET_INTERVAL = 2016;
    private static final long MAX_FUTURE_SECONDS = 2 * 60 * 60;

    private final UtxoBlockHeaderRepository headers;

    public BitcoinHeader parse(String rawHex) {
        if (rawHex == null || !rawHex.matches("(?i)[0-9a-f]{160}"))
            throw new IllegalArgumentException("Raw Bitcoin header must contain exactly 80 bytes");
        byte[] raw = HexFormat.of().parseHex(rawHex);
        ByteBuffer buffer = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        long version = Integer.toUnsignedLong(buffer.getInt());
        byte[] previous = new byte[32];
        byte[] merkle = new byte[32];
        buffer.get(previous);
        buffer.get(merkle);
        long time = Integer.toUnsignedLong(buffer.getInt());
        long bits = Integer.toUnsignedLong(buffer.getInt());
        long nonce = Integer.toUnsignedLong(buffer.getInt());
        BigInteger target = compactToTarget(bits);
        if (target.signum() <= 0 || target.compareTo(POW_LIMIT) > 0)
            throw new IllegalArgumentException("Header target is outside Bitcoin Mainnet limits");
        String hash = hash(raw);
        BigInteger hashValue = new BigInteger(1, HexFormat.of().parseHex(hash));
        if (hashValue.compareTo(target) > 0) throw new IllegalArgumentException("Header proof of work is invalid");
        return new BitcoinHeader(version, displayHash(previous), displayHash(merkle), time, bits, nonce,
                rawHex.toLowerCase(), hash, target, TWO_256.divide(target.add(BigInteger.ONE)));
    }

    public BigInteger validate(long height, BitcoinHeader candidate, UtxoBlockHeader previous) {
        return validate(UtxoSyncPolicy.BITCOIN_MAINNET, height, candidate, previous);
    }

    public BigInteger validate(String networkCode, long height, BitcoinHeader candidate, UtxoBlockHeader previous) {
        BitcoinNetworkParameters parameters = BitcoinNetworkParameters.forNetwork(networkCode);
        if (height == 0) {
            if (!candidate.hash().equals(parameters.genesisHash()))
                throw new IllegalArgumentException("Bitcoin genesis hash mismatch");
            return candidate.work();
        }
        if (previous == null || previous.getBlockHeight() != height - 1)
            throw new IllegalArgumentException("Previous canonical header is unavailable");
        if (!candidate.previousHash().equals(previous.getBlockHash()))
            throw new IllegalArgumentException("Header does not extend the canonical tip");
        if (candidate.time() > Instant.now().getEpochSecond() + MAX_FUTURE_SECONDS)
            throw new IllegalArgumentException("Header timestamp is too far in the future");

        List<UtxoBlockHeader> prior = headers
                .findTop11ByNetworkCodeAndCanonicalTrueAndBlockHeightLessThanOrderByBlockHeightDesc(
                        networkCode, height);
        if (!prior.isEmpty()) {
            long[] times = prior.stream().mapToLong(UtxoBlockHeader::getBlockTime).sorted().toArray();
            if (candidate.time() <= times[times.length / 2])
                throw new IllegalArgumentException("Header timestamp does not exceed median-time-past");
        }

        long expectedBits = expectedBits(parameters, height, candidate, previous);
        if (candidate.bits() != expectedBits)
            throw new IllegalArgumentException("Header difficulty target does not match Bitcoin retarget rules");
        return new BigInteger(previous.getChainWork()).add(candidate.work());
    }

    private long expectedBits(BitcoinNetworkParameters parameters, long height,
                              BitcoinHeader candidate, UtxoBlockHeader previous) {
        long previousBits = Long.parseUnsignedLong(previous.getBits(), 16);
        if (height % RETARGET_INTERVAL != 0) {
            if (!parameters.allowMinimumDifficultyBlocks()) return previousBits;
            if (candidate.time() > previous.getBlockTime() + 20 * 60) return 0x1d00ffffL;
            UtxoBlockHeader cursor = previous;
            while (cursor.getBlockHeight() % RETARGET_INTERVAL != 0
                    && Long.parseUnsignedLong(cursor.getBits(), 16) == 0x1d00ffffL
                    && cursor.getBlockHeight() > 0) {
                long priorHeight = cursor.getBlockHeight() - 1;
                cursor = headers.findByNetworkCodeAndBlockHeightAndCanonicalTrue(
                                parameters.networkCode(), priorHeight)
                        .orElseThrow(() -> new IllegalArgumentException(
                                "Testnet minimum-difficulty history is unavailable"));
            }
            return Long.parseUnsignedLong(cursor.getBits(), 16);
        }
        long firstHeight = height - RETARGET_INTERVAL;
        UtxoBlockHeader first = headers
                .findByNetworkCodeAndBlockHeightAndCanonicalTrue(parameters.networkCode(), firstHeight)
                .orElseThrow(() -> new IllegalArgumentException("Retarget boundary history is unavailable"));
        long elapsed = previous.getBlockTime() - first.getBlockTime();
        elapsed = Math.max(TARGET_TIMESPAN / 4, Math.min(elapsed, TARGET_TIMESPAN * 4));
        long retargetBaseBits = parameters.enforceBip94()
                ? Long.parseUnsignedLong(first.getBits(), 16) : previousBits;
        BigInteger target = compactToTarget(retargetBaseBits)
                .multiply(BigInteger.valueOf(elapsed))
                .divide(BigInteger.valueOf(TARGET_TIMESPAN))
                .min(POW_LIMIT);
        return targetToCompact(target);
    }

    public static BigInteger compactToTarget(long compact) {
        int exponent = (int) (compact >>> 24);
        long mantissa = compact & 0x007fffffL;
        if ((compact & 0x00800000L) != 0 || mantissa == 0) return BigInteger.ZERO;
        BigInteger value = BigInteger.valueOf(mantissa);
        return exponent <= 3 ? value.shiftRight(8 * (3 - exponent)) : value.shiftLeft(8 * (exponent - 3));
    }

    public static long targetToCompact(BigInteger target) {
        int size = (target.bitLength() + 7) / 8;
        long compact;
        if (size <= 3) compact = target.longValue() << (8 * (3 - size));
        else compact = target.shiftRight(8 * (size - 3)).longValue();
        if ((compact & 0x00800000L) != 0) {
            compact >>= 8;
            size++;
        }
        return ((long) size << 24) | (compact & 0x007fffffL);
    }

    private static String hash(byte[] raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(reverse(digest.digest(digest.digest(raw))));
        } catch (Exception error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    private static String displayHash(byte[] littleEndian) {
        return HexFormat.of().formatHex(reverse(littleEndian));
    }

    private static byte[] reverse(byte[] value) {
        byte[] reversed = Arrays.copyOf(value, value.length);
        for (int left = 0, right = reversed.length - 1; left < right; left++, right--) {
            byte swap = reversed[left];
            reversed[left] = reversed[right];
            reversed[right] = swap;
        }
        return reversed;
    }
}
