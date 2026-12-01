package com.example.custody.utxosync.service;

import com.example.custody.utxosync.bitcoin.BitcoinHeader;
import com.example.custody.utxosync.bitcoin.BitcoinHeaderValidator;
import com.example.custody.utxosync.bitcoin.BitcoinNetworkParameters;
import com.example.custody.utxosync.entity.UtxoBlockHeader;
import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import com.example.custody.utxosync.entity.UtxoSyncState;
import com.example.custody.utxosync.repository.UtxoBlockHeaderRepository;
import com.example.custody.utxosync.repository.UtxoSyncPolicyRepository;
import com.example.custody.utxosync.repository.UtxoSyncStateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class UtxoSyncStore {
    private final UtxoSyncPolicyRepository policies;
    private final UtxoSyncStateRepository states;
    private final UtxoBlockHeaderRepository headers;
    private final BitcoinHeaderValidator validator;

    @Transactional
    public UtxoSyncPolicy ensureInitialized() {
        return ensureInitialized(UtxoSyncPolicy.BITCOIN_MAINNET);
    }

    @Transactional
    public UtxoSyncPolicy ensureInitialized(String networkCode) {
        BitcoinNetworkParameters parameters = BitcoinNetworkParameters.forNetwork(networkCode);
        UtxoSyncPolicy policy = policies.findByNetworkCode(parameters.networkCode())
                .orElseGet(() -> policies.save(new UtxoSyncPolicy(parameters.networkCode())));
        if (states.findByNetworkCode(policy.getNetworkCode()).isEmpty()) {
            BitcoinHeader genesis = validator.parse(parameters.genesisRawHeader());
            UtxoBlockHeader stored = new UtxoBlockHeader(policy.getNetworkCode(), 0, genesis.hash(),
                    genesis.previousHash(), genesis.merkleRoot(), genesis.rawHex(), genesis.version(),
                    genesis.time(), genesis.bitsHex(), genesis.nonce(), genesis.work().toString(), 1);
            headers.save(stored);
            states.save(new UtxoSyncState(policy.getNetworkCode(), 0, genesis.hash(), genesis.work().toString()));
        }
        return policy;
    }

    @Transactional
    public boolean acquireLease(String networkCode, String owner, Duration duration) {
        UtxoSyncState state = states.lockByNetworkCode(networkCode).orElseThrow();
        Instant now = Instant.now();
        if (state.getLeaseUntil() != null && state.getLeaseUntil().isAfter(now)
                && !owner.equals(state.getLeaseOwner())) return false;
        state.setLeaseOwner(owner);
        state.setLeaseUntil(now.plus(duration));
        state.setLastCycleAt(now);
        return true;
    }

    @Transactional
    public void renewLease(String networkCode, String owner, Duration duration) {
        UtxoSyncState state = states.lockByNetworkCode(networkCode).orElseThrow();
        if (!owner.equals(state.getLeaseOwner())) throw new IllegalStateException("Bitcoin sync lease was lost");
        state.setLeaseUntil(Instant.now().plus(duration));
    }

    @Transactional
    public void recordQuorumContext(String networkCode, String owner, int activeProviders, int requiredAgreement) {
        UtxoSyncState state = states.lockByNetworkCode(networkCode).orElseThrow();
        if (!owner.equals(state.getLeaseOwner())) throw new IllegalStateException("Bitcoin sync lease was lost");
        state.setActiveProviderCount(activeProviders);
        state.setRequiredAgreement(requiredAgreement);
    }

    @Transactional
    public UtxoBlockHeader accept(String networkCode, long height, String expectedHash, String rawHeader,
                                  int agreementCount, String owner) {
        UtxoSyncState state = states.lockByNetworkCode(networkCode).orElseThrow();
        if (!owner.equals(state.getLeaseOwner())) throw new IllegalStateException("Bitcoin sync lease was lost");
        if (height != state.getTipHeight() + 1) throw new IllegalStateException("Sync checkpoint moved");
        BitcoinHeader candidate = validator.parse(rawHeader);
        if (!candidate.hash().equalsIgnoreCase(expectedHash))
            throw new IllegalArgumentException("Provider hash and raw header do not match");
        UtxoBlockHeader previous = headers
                .findByNetworkCodeAndBlockHeightAndCanonicalTrue(networkCode, height - 1).orElseThrow();
        BigInteger chainWork = validator.validate(networkCode, height, candidate, previous);
        UtxoBlockHeader stored = headers.findByNetworkCodeAndBlockHash(networkCode, candidate.hash())
                .orElseGet(() -> new UtxoBlockHeader(networkCode, height, candidate.hash(),
                        candidate.previousHash(), candidate.merkleRoot(), candidate.rawHex(), candidate.version(),
                        candidate.time(), candidate.bitsHex(), candidate.nonce(), chainWork.toString(), agreementCount));
        stored.setCanonical(true);
        stored.setAgreementCount(agreementCount);
        stored.setChainWork(chainWork.toString());
        headers.save(stored);
        state.setTipHeight(height);
        state.setTipHash(candidate.hash());
        state.setTipChainWork(chainWork.toString());
        state.setStatus("SYNCING");
        state.setLastError(null);
        state.setLastQuorumAt(Instant.now());
        return stored;
    }

    @Transactional
    public void rollback(String networkCode, long ancestorHeight, String owner) {
        UtxoSyncState state = states.lockByNetworkCode(networkCode).orElseThrow();
        if (!owner.equals(state.getLeaseOwner())) throw new IllegalStateException("Bitcoin sync lease was lost");
        UtxoBlockHeader ancestor = headers
                .findByNetworkCodeAndBlockHeightAndCanonicalTrue(networkCode, ancestorHeight).orElseThrow();
        headers.orphanFrom(networkCode, ancestorHeight + 1);
        state.setTipHeight(ancestor.getBlockHeight());
        state.setTipHash(ancestor.getBlockHash());
        state.setTipChainWork(ancestor.getChainWork());
        state.setStatus("REORG");
        state.setLastError(null);
    }

    @Transactional
    public void updateStatus(String networkCode, String owner, String status, String error) {
        UtxoSyncState state = states.lockByNetworkCode(networkCode).orElseThrow();
        if (owner.equals(state.getLeaseOwner())) {
            state.setStatus(status);
            state.setLastError(error == null ? null : error.substring(0, Math.min(error.length(), 1000)));
            state.setLastCycleAt(Instant.now());
            state.setLeaseOwner(null);
            state.setLeaseUntil(null);
        }
    }
}
