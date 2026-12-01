package com.example.custody.chainsync.repository;

import com.example.custody.chainsync.entity.ChainSyncPolicy;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ChainSyncPolicyRepository extends JpaRepository<ChainSyncPolicy, Long> {
    Optional<ChainSyncPolicy> findByNetworkCode(String networkCode);
}
