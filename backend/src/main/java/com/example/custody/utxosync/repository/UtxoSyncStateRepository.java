package com.example.custody.utxosync.repository;

import com.example.custody.utxosync.entity.UtxoSyncState;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface UtxoSyncStateRepository extends JpaRepository<UtxoSyncState, Long> {
    Optional<UtxoSyncState> findByNetworkCode(String networkCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from UtxoSyncState s where s.networkCode = :networkCode")
    Optional<UtxoSyncState> lockByNetworkCode(@Param("networkCode") String networkCode);
}
