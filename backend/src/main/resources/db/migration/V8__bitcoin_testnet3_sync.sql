INSERT INTO utxo_sync_policy (
    network_code, enabled, required_agreement, poll_interval_ms, batch_size, reorg_lookback,
    stale_after_ms, bootstrap_height, bootstrap_hash, bootstrap_chain_work, updated_at
) VALUES (
    'BITCOIN_TESTNET3', FALSE, 2, 15000, 25, 12, 60000, 0,
    '000000000933ea01ad0ee984209779baaec3ced90fa3f408719526f8d77f4943',
    '4295032833', CURRENT_TIMESTAMP
);

INSERT INTO utxo_block_header (
    network_code, block_height, block_hash, previous_hash, merkle_root, raw_header,
    header_version, block_time, bits, nonce, chain_work, agreement_count, canonical, accepted_at
) VALUES (
    'BITCOIN_TESTNET3', 0,
    '000000000933ea01ad0ee984209779baaec3ced90fa3f408719526f8d77f4943',
    '0000000000000000000000000000000000000000000000000000000000000000',
    '4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b',
    '0100000000000000000000000000000000000000000000000000000000000000000000003ba3edfd7a7b12b27ac72c3e67768f617fc81bc3888a51323a9fb8aa4b1e5e4adae5494dffff001d1aa4ae18',
    1, 1296688602, '1d00ffff', 414098458, '4295032833', 1, TRUE, CURRENT_TIMESTAMP
);

INSERT INTO utxo_sync_state (
    network_code, tip_height, tip_hash, tip_chain_work, status, version,
    active_provider_count, required_agreement
) VALUES (
    'BITCOIN_TESTNET3', 0,
    '000000000933ea01ad0ee984209779baaec3ced90fa3f408719526f8d77f4943',
    '4295032833', 'BOOTSTRAPPING', 0, 0, 0
);
