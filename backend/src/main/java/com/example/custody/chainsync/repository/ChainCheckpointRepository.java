package com.example.custody.chainsync.repository;

import com.example.custody.chainsync.entity.ChainCheckpoint;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ChainCheckpointRepository extends JpaRepository<ChainCheckpoint, Long> {
    Optional<ChainCheckpoint> findByNetworkCodeAndCheckpointHeight(String networkCode, long height);
    Optional<ChainCheckpoint> findByNetworkCodeAndCheckpointHash(String networkCode, String hash);
}
