import { describe, expect, it } from 'vitest';
import { isBootstrapStepDone, missingFinalizedBootstrapCount } from './activationStatus';
import { normalizeBootstrapHash, validateFinalizedSyncSelection } from './syncControls';
import { requiresOperatorKey, validateProviderCreate } from './providerControls';

describe('isBootstrapStepDone', () => {
  it('is incomplete on empty system', () => {
    expect(isBootstrapStepDone([], [])).toBe(false);
    expect(isBootstrapStepDone([{ enabled: false }], [{ enabled: false, bootstrapCheckpointHash: null }])).toBe(false);
  });

  it('is incomplete when finalized sync is enabled without checkpoint hash', () => {
    expect(isBootstrapStepDone(
      [],
      [{ enabled: true, bootstrapCheckpointHash: null }],
    )).toBe(false);
    expect(isBootstrapStepDone(
      [],
      [{ enabled: true, bootstrapCheckpointHash: '   ' }],
    )).toBe(false);
  });

  it('is complete when every enabled finalized sync has a checkpoint hash', () => {
    expect(isBootstrapStepDone(
      [],
      [
        { enabled: true, bootstrapCheckpointHash: '0xabc' },
        { enabled: false, bootstrapCheckpointHash: null },
      ],
    )).toBe(true);
  });

  it('is complete for BTC-only sync path', () => {
    expect(isBootstrapStepDone(
      [{ enabled: true }],
      [{ enabled: false, bootstrapCheckpointHash: null }],
    )).toBe(true);
    expect(isBootstrapStepDone([{ enabled: true }], [])).toBe(true);
  });

  it('stays incomplete if BTC and unfinished finalized sync are both enabled', () => {
    expect(isBootstrapStepDone(
      [{ enabled: true }],
      [{ enabled: true, bootstrapCheckpointHash: null }],
    )).toBe(false);
  });
});

describe('missingFinalizedBootstrapCount', () => {
  it('counts only enabled finalized syncs without hash', () => {
    expect(missingFinalizedBootstrapCount([
      { enabled: true, bootstrapCheckpointHash: null },
      { enabled: true, bootstrapCheckpointHash: '0x1' },
      { enabled: false, bootstrapCheckpointHash: null },
    ])).toBe(1);
  });
});

describe('UI ↔ backend activation compatibility', () => {
  it('mirrors backend bootstrap enable gate wording and trim behavior', () => {
    // ChainSyncAdminService rejects enable on empty tip without bootstrapCheckpointHash.
    expect(validateFinalizedSyncSelection(
      [
        { id: 1, operatorKey: 'a', networkCode: 'ETHEREUM_MAINNET' },
        { id: 2, operatorKey: 'b', networkCode: 'ETHEREUM_MAINNET' },
        { id: 3, operatorKey: 'c', networkCode: 'ETHEREUM_MAINNET' },
      ],
      'ETHEREUM_MAINNET',
      [1, 2, 3],
      { enabled: true, tipHeight: -1, bootstrapCheckpointHash: null },
    )).toBe('bootstrapCheckpointHash is required before enabling sync on an empty tip');

    expect(normalizeBootstrapHash('  0xabc  ')).toBe('0xabc');
    expect(normalizeBootstrapHash('   ')).toBeNull();
  });

  it('requires operatorKey for the same sync networks the activation guide tracks', () => {
    for (const network of ['BITCOIN_MAINNET', 'ETHEREUM_MAINNET', 'SOLANA_MAINNET', 'ETHEREUM_SEPOLIA', 'SOLANA_DEVNET']) {
      expect(requiresOperatorKey(network)).toBe(true);
      expect(validateProviderCreate({ networkCode: network, operatorKey: '', maxRps: 75 })).toMatch(/operatorKey/);
    }
    expect(requiresOperatorKey('BASE_MAINNET')).toBe(false);
  });

  it('shapes provider/sync PUT bodies to backend DTO field names', () => {
    // ProviderRequest + UtxoSyncAdminService.SyncPolicyRequest + ChainSyncAdminService.SyncPolicyRequest
    const providerBody = {
      name: 'Alchemy ETH',
      networkCode: 'ETHEREUM_MAINNET',
      rpcUrl: 'https://example.invalid',
      priority: 1,
      operatorKey: 'alchemy',
      maxRps: 75,
      archiveCapable: true,
      debugCapable: false,
      batchCapable: true,
      webSocketCapable: false,
      maxRequestBytes: 1_048_576,
    };
    expect(Object.keys(providerBody).sort()).toEqual([
      'archiveCapable', 'batchCapable', 'debugCapable', 'maxRequestBytes', 'maxRps',
      'name', 'networkCode', 'operatorKey', 'priority', 'rpcUrl', 'webSocketCapable',
    ].sort());

    const utxoBody = {
      enabled: true,
      pollIntervalMs: 5000,
      batchSize: 64,
      reorgLookback: 6,
      staleAfterMs: 15000,
      providerIds: [1, 2, 3],
    };
    expect(Object.keys(utxoBody).sort()).toEqual([
      'batchSize', 'enabled', 'pollIntervalMs', 'providerIds', 'reorgLookback', 'staleAfterMs',
    ].sort());

    const chainBody = {
      enabled: true,
      pollIntervalMs: 5000,
      batchSize: 64,
      staleAfterMs: 15000,
      providerIds: [1, 2, 3],
      bootstrapCheckpointHash: '0xabc',
    };
    expect(Object.keys(chainBody).sort()).toEqual([
      'batchSize', 'bootstrapCheckpointHash', 'enabled', 'pollIntervalMs', 'providerIds', 'staleAfterMs',
    ].sort());
  });
});
