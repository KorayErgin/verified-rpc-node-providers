package com.example.custody.chainsync;

import com.example.custody.chainsync.service.FinalizedChainSyncCoordinator;
import com.example.custody.provider.entity.Provider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InstitutionalQuorumPolicyTest {
    @Test
    void usesStrictMajorityThreshold() {
        assertThat(FinalizedChainSyncCoordinator.requiredAgreement(1)).isEqualTo(2);
        assertThat(FinalizedChainSyncCoordinator.requiredAgreement(2)).isEqualTo(2);
        assertThat(FinalizedChainSyncCoordinator.requiredAgreement(3)).isEqualTo(2);
        assertThat(FinalizedChainSyncCoordinator.requiredAgreement(4)).isEqualTo(3);
        assertThat(FinalizedChainSyncCoordinator.requiredAgreement(5)).isEqualTo(3);
        assertThat(FinalizedChainSyncCoordinator.requiredAgreement(7)).isEqualTo(4);
        assertThat(FinalizedChainSyncCoordinator.requiredAgreement(10)).isEqualTo(6);
    }

    @Test
    void multipleEndpointsFromOneOperatorReceiveOneVote() {
        Provider primary = provider(1, "vendor-a", 1);
        Provider duplicate = provider(2, "VENDOR-A", 2);
        Provider independent = provider(3, "vendor-b", 3);

        assertThat(FinalizedChainSyncCoordinator.onePerOperator(
                List.of(primary, duplicate, independent)))
                .extracting(Provider::getId)
                .containsExactly(1L, 3L);
    }

    private Provider provider(long id, String operator, int priority) {
        Provider provider = new Provider("provider-" + id, "ETHEREUM_MAINNET",
                "https://provider-" + id + ".example", priority);
        provider.setId(id);
        provider.setOperatorKey(operator);
        return provider;
    }
}
