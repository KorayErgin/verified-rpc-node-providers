ALTER TABLE utxo_header_observation ADD COLUMN IF NOT EXISTS sync_run_id VARCHAR(36);
ALTER TABLE utxo_header_observation ADD COLUMN IF NOT EXISTS provider_name VARCHAR(255);
ALTER TABLE utxo_header_observation ADD COLUMN IF NOT EXISTS phase VARCHAR(20);
ALTER TABLE utxo_header_observation ADD COLUMN IF NOT EXISTS expected_value VARCHAR(160);
ALTER TABLE utxo_header_observation ADD COLUMN IF NOT EXISTS verdict VARCHAR(20);

CREATE INDEX idx_utxo_observation_recent
    ON utxo_header_observation (network_code, observed_at DESC);
