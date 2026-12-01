INSERT INTO utxo_sync_policy (
    network_code, enabled, required_agreement, poll_interval_ms, batch_size, reorg_lookback,
    stale_after_ms, bootstrap_height, bootstrap_hash, bootstrap_chain_work, updated_at
) VALUES (
    'BITCOIN_TESTNET4', FALSE, 2, 15000, 25, 12, 60000, 0,
    '00000000da84f2bafbbc53dee25a72ae507ff4914b867c565be350b0da8bf043',
    '4295032833', CURRENT_TIMESTAMP
);

INSERT INTO utxo_block_header (
    network_code, block_height, block_hash, previous_hash, merkle_root, raw_header,
    header_version, block_time, bits, nonce, chain_work, agreement_count, canonical, accepted_at
) VALUES (
    'BITCOIN_TESTNET4', 0,
    '00000000da84f2bafbbc53dee25a72ae507ff4914b867c565be350b0da8bf043',
    '0000000000000000000000000000000000000000000000000000000000000000',
    '7aa0a7ae1e223414cb807e40cd57e667b718e42aaf9306db9102fe28912b7b4e',
    '0100000000000000000000000000000000000000000000000000000000000000000000004e7b2b9128fe0291db0693af2ae418b767e657cd407e80cb1434221eaea7a07a046f3566ffff001dbb0c7817',
    1, 1714777860, '1d00ffff', 393743547, '4295032833', 1, TRUE, CURRENT_TIMESTAMP
);

INSERT INTO utxo_sync_state (
    network_code, tip_height, tip_hash, tip_chain_work, status, version,
    active_provider_count, required_agreement
) VALUES (
    'BITCOIN_TESTNET4', 0,
    '00000000da84f2bafbbc53dee25a72ae507ff4914b867c565be350b0da8bf043',
    '4295032833', 'BOOTSTRAPPING', 0, 0, 0
);
