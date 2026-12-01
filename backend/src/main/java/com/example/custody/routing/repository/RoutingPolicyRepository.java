package com.example.custody.routing.repository;

import com.example.custody.routing.entity.RoutingPolicy;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface RoutingPolicyRepository extends JpaRepository<RoutingPolicy, Long> {
    Optional<RoutingPolicy> findByNetworkCode(String networkCode);
}
