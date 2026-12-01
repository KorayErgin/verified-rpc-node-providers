ALTER TABLE provider ADD COLUMN operator_key VARCHAR(64);
CREATE INDEX idx_provider_operator_network ON provider (network_code, operator_key);

ALTER TABLE chain_sync_policy DROP CONSTRAINT IF EXISTS fk_chain_sync_anchor_provider;
ALTER TABLE chain_sync_policy DROP COLUMN IF EXISTS anchor_provider_id;
ALTER TABLE chain_sync_policy DROP COLUMN IF EXISTS anchor_identity;
