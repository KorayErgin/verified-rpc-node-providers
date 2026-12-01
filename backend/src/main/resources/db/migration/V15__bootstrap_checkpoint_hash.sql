ALTER TABLE chain_sync_policy
    ADD COLUMN IF NOT EXISTS bootstrap_checkpoint_hash VARCHAR(100);
