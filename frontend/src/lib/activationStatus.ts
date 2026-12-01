export type SyncEnableFlag = { enabled: boolean };
export type FinalizedBootstrapFlag = {
  enabled: boolean;
  bootstrapCheckpointHash: string | null;
};

/**
 * Bootstrap is complete only when:
 * - at least one finalized sync is enabled and every enabled one has a checkpoint hash, or
 * - BTC-only path: bitcoin sync enabled and no finalized sync enabled.
 * An empty system must remain incomplete.
 */
export function isBootstrapStepDone(
  bitcoinSyncs: SyncEnableFlag[],
  finalizedSyncs: FinalizedBootstrapFlag[],
): boolean {
  const bitcoinEnabled = bitcoinSyncs.some((item) => item.enabled);
  const finalizedEnabled = finalizedSyncs.filter((item) => item.enabled);
  const missingBootstrap = finalizedEnabled.filter(
    (item) => !(item.bootstrapCheckpointHash || '').trim(),
  ).length;
  return (
    (finalizedEnabled.length > 0 && missingBootstrap === 0) ||
    (bitcoinEnabled && finalizedEnabled.length === 0)
  );
}

export function missingFinalizedBootstrapCount(
  finalizedSyncs: FinalizedBootstrapFlag[],
): number {
  return finalizedSyncs.filter(
    (item) => item.enabled && !(item.bootstrapCheckpointHash || '').trim(),
  ).length;
}
