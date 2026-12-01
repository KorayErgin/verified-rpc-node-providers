package com.example.custody.broadcast;

import com.example.custody.broadcast.service.TransactionFingerprintService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionFingerprintServiceTest {
    private final TransactionFingerprintService service = new TransactionFingerprintService(new ObjectMapper());

    @Test
    void producesStableFingerprintForSameSignedTransaction() {
        String first = service.fingerprint("""
                {"jsonrpc":"2.0","id":1,"method":"eth_sendRawTransaction","params":["0xdeadbeef"]}
                """);
        String second = service.fingerprint("""
                {"jsonrpc":"2.0","id":99,"method":"eth_sendRawTransaction","params":["0xdeadbeef"]}
                """);
        assertThat(first).isEqualTo(second).hasSize(64);
    }

    @Test
    void rejectsBroadcastWithoutSignedTransaction() {
        assertThatThrownBy(() -> service.fingerprint("""
                {"jsonrpc":"2.0","id":1,"method":"eth_sendRawTransaction","params":[]}
                """)).isInstanceOf(IllegalArgumentException.class);
    }
}
