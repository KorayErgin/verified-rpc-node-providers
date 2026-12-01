import { describe, expect, it } from 'vitest';
import {
  distinctOperatorCount,
  isValidMaxRps,
  isValidOperatorKey,
  majorityThreshold,
  requiresOperatorKey,
  validateProviderCreate,
} from './providerControls';

describe('providerControls', () => {
  it('requires operatorKey for BTC/ETH/SOL only', () => {
    expect(requiresOperatorKey('BITCOIN_MAINNET')).toBe(true);
    expect(requiresOperatorKey('BITCOIN_TESTNET4')).toBe(true);
    expect(requiresOperatorKey('ETHEREUM_SEPOLIA')).toBe(true);
    expect(requiresOperatorKey('SOLANA_DEVNET')).toBe(true);
    expect(requiresOperatorKey('BASE_MAINNET')).toBe(false);
  });

  it('validates operatorKey shape', () => {
    expect(isValidOperatorKey('quicknode')).toBe(true);
    expect(isValidOperatorKey('Alchemy 1')).toBe(false);
    expect(isValidOperatorKey('a')).toBe(false);
    expect(isValidOperatorKey('vendor.a_1-b')).toBe(true);
  });

  it('validates create payload against backend rules', () => {
    expect(validateProviderCreate({
      networkCode: 'BITCOIN_MAINNET', operatorKey: '', maxRps: 75,
    })).toMatch(/operatorKey is required/);
    expect(validateProviderCreate({
      networkCode: 'ETHEREUM_MAINNET', operatorKey: 'alchemy', maxRps: 0,
    })).toMatch(/RPS/);
    expect(validateProviderCreate({
      networkCode: 'SOLANA_MAINNET', operatorKey: 'chainstack', maxRps: 120,
    })).toBeNull();
  });

  it('counts distinct operators case-insensitively', () => {
    expect(distinctOperatorCount([
      { id: 1, operatorKey: 'Vendor-A' },
      { id: 2, operatorKey: 'vendor-a' },
      { id: 3, operatorKey: 'vendor-b' },
      { id: 4, operatorKey: null },
    ], [1, 2, 3, 4])).toBe(2);
  });

  it('uses strict majority thresholds', () => {
    expect(majorityThreshold(0)).toBe(0);
    expect(majorityThreshold(2)).toBe(2);
    expect(majorityThreshold(3)).toBe(2);
    expect(majorityThreshold(4)).toBe(3);
    expect(isValidMaxRps(75)).toBe(true);
    expect(isValidMaxRps(75.5)).toBe(false);
  });
});
