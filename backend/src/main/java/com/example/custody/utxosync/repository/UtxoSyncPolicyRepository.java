package com.example.custody.utxosync.repository;

import com.example.custody.utxosync.entity.UtxoSyncPolicy;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UtxoSyncPolicyRepository extends JpaRepository<UtxoSyncPolicy, Long> {
    Optional<UtxoSyncPolicy> findByNetworkCode(String networkCode);
}
