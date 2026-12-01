ALTER TABLE chain_sync_policy ADD COLUMN anchor_provider_id BIGINT;
ALTER TABLE chain_sync_policy ADD COLUMN anchor_identity VARCHAR(100);
ALTER TABLE chain_sync_policy ADD CONSTRAINT fk_chain_sync_anchor_provider
    FOREIGN KEY (anchor_provider_id) REFERENCES provider(id) ON DELETE SET NULL;

INSERT INTO chain_sync_policy (
    network_code, protocol, enabled, required_agreement, poll_interval_ms,
    batch_size, stale_after_ms, updated_at
) VALUES
    ('ETHEREUM_SEPOLIA', 'ETHEREUM', FALSE, 2, 15000, 25, 60000, CURRENT_TIMESTAMP),
    ('ETHEREUM_HOODI', 'ETHEREUM', FALSE, 2, 15000, 25, 60000, CURRENT_TIMESTAMP),
    ('SOLANA_DEVNET', 'SOLANA', FALSE, 2, 15000, 100, 60000, CURRENT_TIMESTAMP);

INSERT INTO chain_sync_state (network_code, status) VALUES
    ('ETHEREUM_SEPOLIA', 'BOOTSTRAPPING'),
    ('ETHEREUM_HOODI', 'BOOTSTRAPPING'),
    ('SOLANA_DEVNET', 'BOOTSTRAPPING');
