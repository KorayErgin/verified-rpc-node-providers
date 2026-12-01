package com.example.custody.chainsync.repository;

import com.example.custody.chainsync.entity.ChainCheckpointObservation;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ChainCheckpointObservationRepository extends JpaRepository<ChainCheckpointObservation, Long> {
    List<ChainCheckpointObservation> findByNetworkCodeOrderByObservedAtDesc(String networkCode, Pageable pageable);
}
