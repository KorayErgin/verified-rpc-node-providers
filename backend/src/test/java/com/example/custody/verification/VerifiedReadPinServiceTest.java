package com.example.custody.verification;

import com.example.custody.verification.service.VerifiedReadPinService;
import com.example.custody.verification.service.VerifiedTipSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VerifiedReadPinServiceTest {
    private final VerifiedReadPinService service = new VerifiedReadPinService(new ObjectMapper());
    private final ObjectMapper mapper = new ObjectMapper();
    private final VerifiedTipSnapshot tip = new VerifiedTipSnapshot(
            "ETHEREUM_MAINNET", 100, "0xabc", Instant.now(), 60_000, 3, 3, true,
            "provider-quorum-finalized");

    @Test
    void rewritesEthereumLatestAndFinalizedTagsToTipHeight() throws Exception {
        var pinned = service.pin("ETHEREUM_MAINNET", mapper.readTree(
                "{\"method\":\"eth_getBalance\",\"params\":[\"0xabc\",\"latest\"]}"), tip);
        assertThat(pinned.requiresFreshTip()).isTrue();
        assertThat(pinned.request().path("params").get(1).asText()).isEqualTo("0x64");
    }

    @Test
    void forcesSolanaCommitmentToFinalized() throws Exception {
        var pinned = service.pin("SOLANA_MAINNET", mapper.readTree(
                "{\"method\":\"getTransaction\",\"params\":[\"sig\",{\"commitment\":\"confirmed\"}]}"), tip);
        assertThat(pinned.request().path("params").get(1).path("commitment").asText()).isEqualTo("finalized");
    }

    @Test
    void rejectsVolatileMethods() {
        assertThatThrownBy(() -> service.pin("ETHEREUM_MAINNET", mapper.readTree(
                "{\"method\":\"eth_gasPrice\",\"params\":[]}"), tip))
                .isInstanceOf(VerifiedReadPinService.PinFailure.class)
                .extracting(error -> ((VerifiedReadPinService.PinFailure) error).code())
                .isEqualTo(-32020);
    }

    @Test
    void rejectsUnboundCustodySensitiveMethods() {
        assertThatThrownBy(() -> service.pin("ETHEREUM_MAINNET", mapper.readTree(
                "{\"method\":\"eth_call\",\"params\":[{},\"latest\"]}"), tip))
                .isInstanceOf(VerifiedReadPinService.PinFailure.class)
                .extracting(error -> ((VerifiedReadPinService.PinFailure) error).code())
                .isEqualTo(-32031);
        assertThatThrownBy(() -> service.pin("SOLANA_MAINNET", mapper.readTree(
                "{\"method\":\"getBalance\",\"params\":[\"addr\"]}"), tip))
                .extracting(error -> ((VerifiedReadPinService.PinFailure) error).code())
                .isEqualTo(-32031);
        assertThatThrownBy(() -> service.pin("BITCOIN_MAINNET", mapper.readTree(
                "{\"method\":\"gettxout\",\"params\":[\"txid\",0]}"), tip))
                .extracting(error -> ((VerifiedReadPinService.PinFailure) error).code())
                .isEqualTo(-32031);
        assertThatThrownBy(() -> service.pin("SOLANA_MAINNET", mapper.readTree(
                "{\"method\":\"getSignatureStatuses\",\"params\":[[\"sig\"]]}"), tip))
                .extracting(error -> ((VerifiedReadPinService.PinFailure) error).code())
                .isEqualTo(-32031);
    }
}
