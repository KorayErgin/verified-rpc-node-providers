package com.example.custody.utxosync.bitcoin;

import com.example.custody.utxosync.entity.UtxoSyncPolicy;

public record BitcoinNetworkParameters(
        String networkCode,
        String genesisHash,
        String genesisRawHeader,
        boolean allowMinimumDifficultyBlocks,
        boolean enforceBip94
) {
    private static final String MAINNET_GENESIS_RAW =
            "010000000000000000000000000000000000000000000000000000000000000000000000"
                    + "3ba3edfd7a7b12b27ac72c3e67768f617fc81bc3888a51323a9fb8aa4b1e5e4a"
                    + "29ab5f49ffff001d1dac2b7c";
    private static final String TESTNET3_GENESIS_RAW =
            "010000000000000000000000000000000000000000000000000000000000000000000000"
                    + "3ba3edfd7a7b12b27ac72c3e67768f617fc81bc3888a51323a9fb8aa4b1e5e4a"
                    + "dae5494dffff001d1aa4ae18";
    private static final String TESTNET4_GENESIS_RAW =
            "010000000000000000000000000000000000000000000000000000000000000000000000"
                    + "4e7b2b9128fe0291db0693af2ae418b767e657cd407e80cb1434221eaea7a07a"
                    + "046f3566ffff001dbb0c7817";

    public static BitcoinNetworkParameters forNetwork(String networkCode) {
        return switch (networkCode == null ? "" : networkCode.toUpperCase()) {
            case UtxoSyncPolicy.BITCOIN_MAINNET -> new BitcoinNetworkParameters(
                    UtxoSyncPolicy.BITCOIN_MAINNET, UtxoSyncPolicy.GENESIS_HASH,
                    MAINNET_GENESIS_RAW, false, false);
            case UtxoSyncPolicy.BITCOIN_TESTNET3 -> new BitcoinNetworkParameters(
                    UtxoSyncPolicy.BITCOIN_TESTNET3, UtxoSyncPolicy.TESTNET3_GENESIS_HASH,
                    TESTNET3_GENESIS_RAW, true, false);
            case UtxoSyncPolicy.BITCOIN_TESTNET4 -> new BitcoinNetworkParameters(
                    UtxoSyncPolicy.BITCOIN_TESTNET4, UtxoSyncPolicy.TESTNET4_GENESIS_HASH,
                    TESTNET4_GENESIS_RAW, true, true);
            default -> throw new IllegalArgumentException("Unsupported verified Bitcoin network");
        };
    }
}
