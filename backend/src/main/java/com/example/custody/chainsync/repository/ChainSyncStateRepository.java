package com.example.custody.chainsync.repository;

import com.example.custody.chainsync.entity.ChainSyncState;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ChainSyncStateRepository extends JpaRepository<ChainSyncState, Long> {
    Optional<ChainSyncState> findByNetworkCode(String networkCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ChainSyncState s where s.networkCode = :networkCode")
    Optional<ChainSyncState> lockByNetworkCode(@Param("networkCode") String networkCode);
}
