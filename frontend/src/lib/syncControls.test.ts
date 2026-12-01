import { describe, expect, it } from 'vitest';
import {
  normalizeBootstrapHash,
  syncStatusTone,
  validateFinalizedSyncSelection,
  validateUtxoSyncSelection,
} from './syncControls';

const providers = [
  { id: 1, networkCode: 'ETHEREUM_MAINNET', operatorKey: 'a' },
  { id: 2, networkCode: 'ETHEREUM_MAINNET', operatorKey: 'b' },
  { id: 3, networkCode: 'ETHEREUM_MAINNET', operatorKey: 'c' },
  { id: 4, networkCode: 'ETHEREUM_MAINNET', operatorKey: 'a' },
  { id: 5, networkCode: 'BITCOIN_MAINNET', operatorKey: 'x' },
  { id: 6, networkCode: 'BITCOIN_MAINNET', operatorKey: 'y' },
  { id: 7, networkCode: 'BITCOIN_MAINNET', operatorKey: 'z' },
];

describe('syncControls', () => {
  it('maps sync statuses to UI tones', () => {
    expect(syncStatusTone('SYNCED')).toBe('active');
    expect(syncStatusTone('DEGRADED')).toBe('warning');
    expect(syncStatusTone('SYNCING')).toBe('warning');
    expect(syncStatusTone('BOOTSTRAPPING')).toBe('warning');
    expect(syncStatusTone('ERROR')).toBe('inactive');
    expect(syncStatusTone('UNKNOWN')).toBe('checking');
  });

  it('enforces ≥3 independent operators for UTXO sync', () => {
    expect(validateUtxoSyncSelection(providers, 'BITCOIN_MAINNET', [5, 6])).toMatch(/three providers/);
    expect(validateUtxoSyncSelection(providers, 'ETHEREUM_MAINNET', [1, 2, 4]))
      .toMatch(/three different operators/);
    expect(validateUtxoSyncSelection(providers, 'BITCOIN_MAINNET', [5, 6, 7])).toBeNull();
  });

  it('requires bootstrap hash when enabling empty tip', () => {
    expect(validateFinalizedSyncSelection(providers, 'ETHEREUM_MAINNET', [1, 2, 3], {
      enabled: true, tipHeight: -1, bootstrapCheckpointHash: null,
    })).toMatch(/bootstrapCheckpointHash/);
    expect(validateFinalizedSyncSelection(providers, 'ETHEREUM_MAINNET', [1, 2, 3], {
      enabled: true, tipHeight: -1, bootstrapCheckpointHash: '0xabc',
    })).toBeNull();
    expect(normalizeBootstrapHash('  0xabc  ')).toBe('0xabc');
    expect(normalizeBootstrapHash('   ')).toBeNull();
  });
});
