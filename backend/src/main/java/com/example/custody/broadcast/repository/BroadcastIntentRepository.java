package com.example.custody.broadcast.repository;

import com.example.custody.broadcast.entity.BroadcastIntent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BroadcastIntentRepository extends JpaRepository<BroadcastIntent, Long> {
    Optional<BroadcastIntent> findByClientIdAndNetworkCodeAndIdempotencyKey(
            String clientId, String networkCode, String idempotencyKey);
    List<BroadcastIntent> findTop100ByOutcomeOrderByUpdatedAtAsc(String outcome);
}
