package com.example.custody.alert.repository;

import com.example.custody.alert.entity.AlertEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AlertEventRepository extends JpaRepository<AlertEvent, Long> {
    Optional<AlertEvent> findFirstByProviderIdAndStatusOrderByCreatedAtDesc(Long providerId, String status);
    Optional<AlertEvent> findFirstBySourceTypeAndSourceIdAndStatusOrderByCreatedAtDesc(String sourceType, Long sourceId, String status);
    Optional<AlertEvent> findFirstBySourceTypeAndNetworkCodeAndStatusOrderByCreatedAtDesc(
            String sourceType, String networkCode, String status);

    List<AlertEvent> findAllByOrderByCreatedAtDesc();

    List<AlertEvent> findAllByStatusOrderByCreatedAtDesc(String status);
}
