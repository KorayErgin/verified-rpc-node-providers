package com.example.custody.utxosync.repository;

import com.example.custody.utxosync.entity.UtxoHeaderObservation;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface UtxoHeaderObservationRepository extends JpaRepository<UtxoHeaderObservation, Long> {
    List<UtxoHeaderObservation> findByNetworkCodeOrderByObservedAtDesc(String networkCode, Pageable pageable);
}
