import { distinctOperatorCount, majorityThreshold } from './providerControls';

export type SyncStatusTone = 'active' | 'warning' | 'inactive' | 'checking';

export function syncStatusTone(status: string | null | undefined): SyncStatusTone {
  switch ((status || '').toUpperCase()) {
    case 'SYNCED':
      return 'active';
    case 'DEGRADED':
    case 'SYNCING':
    case 'BOOTSTRAPPING':
      return 'warning';
    case 'STOPPED':
    case 'DISABLED':
    case 'ERROR':
      return 'inactive';
    default:
      return 'checking';
  }
}

export function validateUtxoSyncSelection(
  providers: Array<{ id: number; operatorKey: string | null; networkCode: string }>,
  networkCode: string,
  providerIds: number[],
): string | null {
  const onNetwork = providers.filter((p) => p.networkCode === networkCode);
  const selected = providerIds.filter((id) => onNetwork.some((p) => p.id === id));
  if (selected.length < 3) return 'Select at least three providers';
  const missingKey = selected.some((id) => {
    const provider = onNetwork.find((p) => p.id === id);
    return !provider?.operatorKey;
  });
  if (missingKey) return 'Every selected provider must have an operatorKey';
  const operators = distinctOperatorCount(onNetwork, selected);
  if (operators < 3) return 'Select providers from at least three different operators';
  return null;
}

export function validateFinalizedSyncSelection(
  providers: Array<{ id: number; operatorKey: string | null; networkCode: string }>,
  networkCode: string,
  providerIds: number[],
  options: { enabled: boolean; tipHeight: number; bootstrapCheckpointHash: string | null },
): string | null {
  const base = validateUtxoSyncSelection(providers, networkCode, providerIds);
  if (base) return base;
  const operators = distinctOperatorCount(
    providers.filter((p) => p.networkCode === networkCode),
    providerIds,
  );
  if (majorityThreshold(operators) < 2) return 'Configured majority requires at least two operators';
  if (options.enabled && options.tipHeight < 0
      && !(options.bootstrapCheckpointHash || '').trim()) {
    return 'bootstrapCheckpointHash is required before enabling sync on an empty tip';
  }
  return null;
}

export function normalizeBootstrapHash(raw: string | null | undefined): string | null {
  if (raw == null) return null;
  const value = raw.trim();
  return value.length ? value : null;
}
