package com.example.custody.provider.repository;

import com.example.custody.provider.entity.Provider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProviderRepository extends JpaRepository<Provider, Long> {
    List<Provider> findByNetworkCodeAndEnabledTrue(String networkCode);

    List<Provider> findAllByEnabledTrueOrderByPriorityAscIdAsc();

    List<Provider> findAllByPriorityLessThan(int priority);
}
