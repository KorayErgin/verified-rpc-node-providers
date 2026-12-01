package com.example.custody.routing.repository;

import com.example.custody.routing.entity.RoutingEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface RoutingEventRepository extends JpaRepository<RoutingEvent, Long> {
    List<RoutingEvent> findAllByAttemptedAtAfterOrderByAttemptedAtAsc(Instant after);

    List<RoutingEvent> findTop200ByOrderByAttemptedAtDesc();
}
