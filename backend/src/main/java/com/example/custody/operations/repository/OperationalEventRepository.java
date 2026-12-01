package com.example.custody.operations.repository;

import com.example.custody.operations.entity.OperationalEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface OperationalEventRepository extends JpaRepository<OperationalEvent, Long> {
    List<OperationalEvent> findAllByOrderByOccurredAtDesc(Pageable pageable);
    List<OperationalEvent> findByNetworkCodeOrderByOccurredAtDesc(String networkCode, Pageable pageable);
    long deleteByOccurredAtBefore(Instant cutoff);
}
