package com.example.custody.utxosync.repository;

import com.example.custody.utxosync.entity.UtxoBlockHeader;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UtxoBlockHeaderRepository extends JpaRepository<UtxoBlockHeader, Long> {
    Optional<UtxoBlockHeader> findByNetworkCodeAndBlockHeightAndCanonicalTrue(String networkCode, long blockHeight);
    Optional<UtxoBlockHeader> findByNetworkCodeAndBlockHashAndCanonicalTrue(String networkCode, String blockHash);
    Optional<UtxoBlockHeader> findByNetworkCodeAndBlockHash(String networkCode, String blockHash);
    List<UtxoBlockHeader> findTop11ByNetworkCodeAndCanonicalTrueAndBlockHeightLessThanOrderByBlockHeightDesc(
            String networkCode, long blockHeight);

    @Modifying
    @Query("update UtxoBlockHeader h set h.canonical = false where h.networkCode = :networkCode and h.blockHeight >= :height and h.canonical = true")
    int orphanFrom(@Param("networkCode") String networkCode, @Param("height") long height);
}
