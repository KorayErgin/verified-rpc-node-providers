package com.example.custody.utxosync;

import com.example.custody.utxosync.bitcoin.BitcoinHeader;
import com.example.custody.utxosync.bitcoin.BitcoinHeaderValidator;
import com.example.custody.utxosync.entity.UtxoBlockHeader;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.repository.UtxoBlockHeaderRepository;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BitcoinHeaderValidatorTest {
    private static final String GENESIS =
            "010000000000000000000000000000000000000000000000000000000000000000000000"
                    + "3ba3edfd7a7b12b27ac72c3e67768f617fc81bc3888a51323a9fb8aa4b1e5e4a"
                    + "29ab5f49ffff001d1dac2b7c";
    private static final String BLOCK_ONE =
            "010000006fe28c0ab6f1b372c1a6a246ae63f74f931e8365e15a089c68d6190000000000"
                    + "982051fd1e4ba744bbbe680e1fee14677ba1a3c3540bf7b1cdb606e857233e0e"
                    + "61bc6649ffff001d01e36299";
    private static final String TESTNET3_GENESIS =
            "010000000000000000000000000000000000000000000000000000000000000000000000"
                    + "3ba3edfd7a7b12b27ac72c3e67768f617fc81bc3888a51323a9fb8aa4b1e5e4a"
                    + "dae5494dffff001d1aa4ae18";
    private static final String TESTNET3_BLOCK_ONE =
            "0100000043497fd7f826957108f4a30fd9cec3aeba79972084e90ead01ea330900000000"
                    + "bac8b0fa927c0ac8234287e33c5f74d38d354820e24756ad709d7038fc5f31f"
                    + "020e7494dffff001d03e4b672";
    private static final String TESTNET4_GENESIS =
            "010000000000000000000000000000000000000000000000000000000000000000000000"
                    + "4e7b2b9128fe0291db0693af2ae418b767e657cd407e80cb1434221eaea7a07a"
                    + "046f3566ffff001dbb0c7817";
    private static final String TESTNET4_BLOCK_ONE =
            "0000002043f08bdab050e35b567c864b91f47f50ae725ae2de53bcfbbaf284da00000000"
                    + "5c78b286f0d46ba2b8b104b6f7aec904fa0e93259e5637aaaac87d59b89d9c61"
                    + "60d63866ffff001da680f8ad";
    private final UtxoBlockHeaderRepository repository = mock(UtxoBlockHeaderRepository.class);
    private final BitcoinHeaderValidator validator = new BitcoinHeaderValidator(repository);

    @Test
    void parsesAndValidatesBitcoinMainnetGenesis() {
        BitcoinHeader header = validator.parse(GENESIS);

        assertThat(header.hash()).isEqualTo(UtxoSyncPolicy.GENESIS_HASH);
        assertThat(header.previousHash()).isEqualTo("0".repeat(64));
        assertThat(header.bitsHex()).isEqualTo("1d00ffff");
        assertThat(header.nonce()).isEqualTo(2_083_236_893L);
        assertThat(validator.validate(0, header, null)).isEqualTo(header.work());
    }

    @Test
    void rejectsMalformedAndInvalidProofOfWork() {
        assertThatThrownBy(() -> validator.parse("00")).isInstanceOf(IllegalArgumentException.class);
        String changedNonce = GENESIS.substring(0, GENESIS.length() - 2) + "7d";
        assertThatThrownBy(() -> validator.parse(changedNonce))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("proof of work");
    }

    @Test
    void compactTargetRoundTripsAtMainnetPowLimit() {
        BigInteger target = BitcoinHeaderValidator.compactToTarget(0x1d00ffffL);
        assertThat(BitcoinHeaderValidator.targetToCompact(target)).isEqualTo(0x1d00ffffL);
    }

    @Test
    void validatesKnownBlockOneAgainstGenesisContinuityAndMedianTime() {
        BitcoinHeader genesis = validator.parse(GENESIS);
        UtxoBlockHeader storedGenesis = new UtxoBlockHeader(UtxoSyncPolicy.BITCOIN_MAINNET, 0,
                genesis.hash(), genesis.previousHash(), genesis.merkleRoot(), genesis.rawHex(), genesis.version(),
                genesis.time(), genesis.bitsHex(), genesis.nonce(), genesis.work().toString(), 1);
        when(repository.findTop11ByNetworkCodeAndCanonicalTrueAndBlockHeightLessThanOrderByBlockHeightDesc(
                UtxoSyncPolicy.BITCOIN_MAINNET, 1)).thenReturn(List.of(storedGenesis));

        BitcoinHeader blockOne = validator.parse(BLOCK_ONE);
        BigInteger chainWork = validator.validate(1, blockOne, storedGenesis);

        assertThat(blockOne.previousHash()).isEqualTo(genesis.hash());
        assertThat(chainWork).isEqualTo(genesis.work().add(blockOne.work()));
    }

    @Test
    void validatesKnownTestnet3GenesisAndBlockOne() {
        BitcoinHeader genesis = validator.parse(TESTNET3_GENESIS);
        assertThat(genesis.hash()).isEqualTo(UtxoSyncPolicy.TESTNET3_GENESIS_HASH);
        UtxoBlockHeader storedGenesis = new UtxoBlockHeader(UtxoSyncPolicy.BITCOIN_TESTNET3, 0,
                genesis.hash(), genesis.previousHash(), genesis.merkleRoot(), genesis.rawHex(), genesis.version(),
                genesis.time(), genesis.bitsHex(), genesis.nonce(), genesis.work().toString(), 1);
        when(repository.findTop11ByNetworkCodeAndCanonicalTrueAndBlockHeightLessThanOrderByBlockHeightDesc(
                UtxoSyncPolicy.BITCOIN_TESTNET3, 1)).thenReturn(List.of(storedGenesis));

        BitcoinHeader blockOne = validator.parse(TESTNET3_BLOCK_ONE);
        BigInteger chainWork = validator.validate(
                UtxoSyncPolicy.BITCOIN_TESTNET3, 1, blockOne, storedGenesis);

        assertThat(blockOne.hash()).isEqualTo(
                "00000000b873e79784647a6c82962c70d228557d24a747ea4d1b8bbe878e1206");
        assertThat(chainWork).isEqualTo(genesis.work().add(blockOne.work()));
    }

    @Test
    void validatesKnownTestnet4GenesisAndMinimumDifficultyBlockOne() {
        BitcoinHeader genesis = validator.parse(TESTNET4_GENESIS);
        assertThat(genesis.hash()).isEqualTo(UtxoSyncPolicy.TESTNET4_GENESIS_HASH);
        UtxoBlockHeader storedGenesis = new UtxoBlockHeader(UtxoSyncPolicy.BITCOIN_TESTNET4, 0,
                genesis.hash(), genesis.previousHash(), genesis.merkleRoot(), genesis.rawHex(), genesis.version(),
                genesis.time(), genesis.bitsHex(), genesis.nonce(), genesis.work().toString(), 1);
        when(repository.findTop11ByNetworkCodeAndCanonicalTrueAndBlockHeightLessThanOrderByBlockHeightDesc(
                UtxoSyncPolicy.BITCOIN_TESTNET4, 1)).thenReturn(List.of(storedGenesis));

        BitcoinHeader blockOne = validator.parse(TESTNET4_BLOCK_ONE);
        BigInteger chainWork = validator.validate(
                UtxoSyncPolicy.BITCOIN_TESTNET4, 1, blockOne, storedGenesis);

        assertThat(blockOne.hash()).isEqualTo(
                "0000000012982b6d5f621229286b880e909984df669c2afabb102ce311b13f28");
        assertThat(chainWork).isEqualTo(genesis.work().add(blockOne.work()));
    }
}
