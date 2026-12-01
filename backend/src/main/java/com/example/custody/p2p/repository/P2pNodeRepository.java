package com.example.custody.p2p.repository;

import com.example.custody.p2p.entity.P2pNode;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface P2pNodeRepository extends JpaRepository<P2pNode, Long> {
    List<P2pNode> findAllByEnabledTrueOrderByNetworkCodeAscPriorityAscIdAsc();

    List<P2pNode> findByNetworkCodeAndEnabledTrue(String networkCode);
}
