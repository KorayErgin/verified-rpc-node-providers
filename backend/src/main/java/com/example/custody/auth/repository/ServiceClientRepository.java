package com.example.custody.auth.repository;

import com.example.custody.auth.entity.ServiceClient;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ServiceClientRepository extends JpaRepository<ServiceClient, Long> {
    Optional<ServiceClient> findByClientIdAndEnabledTrue(String clientId);
    boolean existsByClientId(String clientId);
}
