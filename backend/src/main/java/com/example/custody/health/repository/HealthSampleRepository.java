package com.example.custody.health.repository;

import com.example.custody.health.entity.HealthSample;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface HealthSampleRepository extends JpaRepository<HealthSample, Long> {
    Optional<HealthSample> findTopByProviderIdOrderByCheckedAtDesc(Long providerId);

    List<HealthSample> findAllByCheckedAtAfterOrderByCheckedAtAsc(Instant after);

    List<HealthSample> findAllByOrderByCheckedAtDesc();

    long countByProviderId(Long providerId);

    long countByProviderIdAndStatus(Long providerId, String status);

    long deleteAllByCheckedAtBefore(Instant cutoff);
}
