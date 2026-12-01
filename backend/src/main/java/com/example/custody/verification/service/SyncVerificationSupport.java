package com.example.custody.verification.service;

import com.example.custody.chainsync.entity.ChainSyncPolicy;
import com.example.custody.chainsync.entity.ChainSyncState;
import com.example.custody.chainsync.repository.ChainSyncPolicyRepository;
import com.example.custody.chainsync.repository.ChainSyncStateRepository;
import com.example.custody.chainsync.service.FinalizedChainSyncCoordinator;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.entity.UtxoSyncState;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import com.example.custody.utxosync.repository.UtxoSyncStateRepository;
import com.example.custody.utxosync.service.BitcoinHeaderSyncCoordinator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class SyncVerificationSupport {
    private final UtxoSyncPolicyRepository bitcoinPolicies;
    private final UtxoSyncStateRepository bitcoinStates;
    private final ChainSyncPolicyRepository chainPolicies;
    private final ChainSyncStateRepository chainStates;

    public Optional<VerifiedTipSnapshot> tip(String network) {
        if (UtxoSyncPolicy.SUPPORTED_NETWORKS.contains(network)) {
            Optional<UtxoSyncPolicy> policy = bitcoinPolicies.findByNetworkCode(network).filter(UtxoSyncPolicy::isEnabled);
            Optional<UtxoSyncState> state = bitcoinStates.findByNetworkCode(network);
            if (policy.isEmpty() || state.isEmpty()) return Optional.empty();
            UtxoSyncState tip = state.get();
            return Optional.of(new VerifiedTipSnapshot(
                    network, tip.getTipHeight(), tip.getTipHash(), tip.getLastQuorumAt(),
                    policy.get().getStaleAfterMs(), tip.getActiveProviderCount(),
                    tip.getRequiredAgreement() > 0
                            ? tip.getRequiredAgreement()
                            : BitcoinHeaderSyncCoordinator.requiredAgreement(
                            Math.max(1, policy.get().getProviderIds().size())),
                    false, null));
        }
        if (ChainSyncPolicy.SUPPORTED_NETWORKS.contains(network)) {
            Optional<ChainSyncPolicy> policy = chainPolicies.findByNetworkCode(network).filter(ChainSyncPolicy::isEnabled);
            Optional<ChainSyncState> state = chainStates.findByNetworkCode(network);
            if (policy.isEmpty() || state.isEmpty()) return Optional.empty();
            ChainSyncState tip = state.get();
            return Optional.of(new VerifiedTipSnapshot(
                    network, tip.getTipHeight(), tip.getTipHash(), tip.getLastQuorumAt(),
                    policy.get().getStaleAfterMs(), tip.getActiveProviderCount(),
                    tip.getRequiredAgreement() > 0
                            ? tip.getRequiredAgreement()
                            : FinalizedChainSyncCoordinator.requiredAgreement(
                            Math.max(1, policy.get().getProviderIds().size())),
                    true, "provider-quorum-finalized"));
        }
        return Optional.empty();
    }

    public VerificationContext context(String network) {
        if (UtxoSyncPolicy.SUPPORTED_NETWORKS.contains(network)) {
            return bitcoinPolicies.findByNetworkCode(network)
                    .filter(UtxoSyncPolicy::isEnabled)
                    .filter(policy -> policy.getProviderIds() != null && !policy.getProviderIds().isEmpty())
                    .map(policy -> new VerificationContext(
                            Set.copyOf(policy.getProviderIds()),
                            null,
                            true,
                            true))
                    .orElse(null);
        }
        if (ChainSyncPolicy.SUPPORTED_NETWORKS.contains(network)) {
            return chainPolicies.findByNetworkCode(network)
                    .filter(ChainSyncPolicy::isEnabled)
                    .filter(policy -> policy.getProviderIds() != null && !policy.getProviderIds().isEmpty())
                    .map(policy -> new VerificationContext(
                            Set.copyOf(policy.getProviderIds()),
                            null,
                            true,
                            true))
                    .orElse(null);
        }
        return VerificationContext.defaults();
    }

    public boolean syncNetwork(String network) {
        return UtxoSyncPolicy.SUPPORTED_NETWORKS.contains(network)
                || ChainSyncPolicy.SUPPORTED_NETWORKS.contains(network);
    }
}
