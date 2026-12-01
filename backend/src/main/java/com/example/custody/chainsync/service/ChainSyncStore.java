package com.example.custody.chainsync.service;

import com.example.custody.chainsync.entity.ChainCheckpoint;
import com.example.custody.chainsync.entity.ChainSyncPolicy;
import com.example.custody.chainsync.entity.ChainSyncState;
import com.example.custody.chainsync.repository.ChainCheckpointRepository;
import com.example.custody.chainsync.repository.ChainSyncPolicyRepository;
import com.example.custody.chainsync.repository.ChainSyncStateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class ChainSyncStore {
    private final ChainSyncPolicyRepository policies;
    private final ChainSyncStateRepository states;
    private final ChainCheckpointRepository checkpoints;

    @Transactional
    public ChainSyncPolicy ensureInitialized(String networkCode) {
        if (!ChainSyncPolicy.SUPPORTED_NETWORKS.contains(networkCode))
            throw new IllegalArgumentException("Unsupported finalized sync network");
        ChainSyncPolicy policy = policies.findByNetworkCode(networkCode)
                .orElseGet(() -> policies.save(new ChainSyncPolicy(networkCode)));
        if (states.findByNetworkCode(networkCode).isEmpty())
            states.save(new ChainSyncState(networkCode));
        return policy;
    }

    @Transactional
    public boolean acquireLease(String networkCode, String owner, Duration duration) {
        ChainSyncState state = states.lockByNetworkCode(networkCode).orElseThrow();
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
        ChainSyncState state = owned(networkCode, owner);
        state.setLeaseUntil(Instant.now().plus(duration));
    }

    @Transactional
    public void recordQuorumContext(String networkCode, String owner, int active, int required) {
        ChainSyncState state = owned(networkCode, owner);
        state.setActiveProviderCount(active);
        state.setRequiredAgreement(required);
    }

    @Transactional
    public ChainCheckpoint accept(String networkCode, CheckpointCandidate candidate,
                                  int agreementCount, String owner) {
        ChainSyncState state = owned(networkCode, owner);
        boolean bootstrap = state.getTipHeight() < 0;
        if (!bootstrap) {
            if (candidate.height() != state.getCursorHeight() + 1)
                throw new IllegalStateException("CHECKPOINT_CURSOR_MOVED");
            if (candidate.parentHeight() == null || candidate.parentHeight() != state.getTipHeight()
                    || candidate.parentHash() == null || !candidate.parentHash().equals(state.getTipHash()))
                throw new IllegalArgumentException("PARENT_CHECKPOINT_MISMATCH");
        }
        checkpoints.findByNetworkCodeAndCheckpointHeight(networkCode, candidate.height()).ifPresent(existing -> {
            if (!existing.getCheckpointHash().equals(candidate.hash()))
                throw new IllegalArgumentException("FINALIZED_CHECKPOINT_CONFLICT");
        });
        ChainCheckpoint checkpoint = checkpoints
                .findByNetworkCodeAndCheckpointHash(networkCode, candidate.hash())
                .orElseGet(() -> checkpoints.save(new ChainCheckpoint(networkCode, candidate.height(),
                        candidate.hash(), candidate.parentHeight(), candidate.parentHash(),
                        candidate.blockTime(), candidate.blockHeight(), candidate.metadataJson(),
                        candidate.digest(), agreementCount)));
        state.setCursorHeight(candidate.height());
        state.setTipHeight(candidate.height());
        state.setTipHash(candidate.hash());
        state.setStatus("SYNCING");
        state.setLastError(null);
        state.setLastQuorumAt(Instant.now());
        return checkpoint;
    }

    @Transactional
    public void skip(String networkCode, long height, String owner) {
        ChainSyncState state = owned(networkCode, owner);
        if (height != state.getCursorHeight() + 1)
            throw new IllegalStateException("CHECKPOINT_CURSOR_MOVED");
        state.setCursorHeight(height);
    }

    @Transactional
    public void updateStatus(String networkCode, String owner, String status, String error) {
        ChainSyncState state = states.lockByNetworkCode(networkCode).orElseThrow();
        if (!owner.equals(state.getLeaseOwner())) return;
        state.setStatus(status);
        state.setLastError(error == null ? null : error.substring(0, Math.min(1000, error.length())));
        state.setLastCycleAt(Instant.now());
        state.setLeaseOwner(null);
        state.setLeaseUntil(null);
    }

    private ChainSyncState owned(String networkCode, String owner) {
        ChainSyncState state = states.lockByNetworkCode(networkCode).orElseThrow();
        if (!owner.equals(state.getLeaseOwner())) throw new IllegalStateException("CHAIN_SYNC_LEASE_LOST");
        return state;
    }
}
