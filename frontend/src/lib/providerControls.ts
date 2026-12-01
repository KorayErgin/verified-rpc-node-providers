/** Matches backend ProviderService.normalizeOperatorKey / requiresOperatorKey. */
const OPERATOR_KEY_PATTERN = /^[a-z0-9][a-z0-9._-]{1,63}$/;

export function requiresOperatorKey(networkCode: string): boolean {
  const code = (networkCode || '').toUpperCase();
  return code.startsWith('BITCOIN_')
    || code.startsWith('ETHEREUM_')
    || code.startsWith('SOLANA_');
}

export function normalizeOperatorKey(raw: string | null | undefined): string | null {
  if (raw == null) return null;
  const value = raw.trim().toLowerCase();
  if (!value) return null;
  return value;
}

export function isValidOperatorKey(raw: string | null | undefined): boolean {
  const value = normalizeOperatorKey(raw);
  return value !== null && OPERATOR_KEY_PATTERN.test(value);
}

export function isValidMaxRps(value: unknown): value is number {
  return typeof value === 'number'
    && Number.isInteger(value)
    && value >= 1
    && value <= 10_000;
}

export function validateProviderCreate(input: {
  networkCode: string;
  operatorKey: string;
  maxRps: number;
}): string | null {
  if (requiresOperatorKey(input.networkCode) && !isValidOperatorKey(input.operatorKey)) {
    return 'operatorKey is required for Bitcoin, Ethereum, and Solana providers';
  }
  if (input.operatorKey && !isValidOperatorKey(input.operatorKey)) {
    return 'operatorKey must contain 2-64 lowercase letters, numbers, dots, dashes, or underscores';
  }
  if (!isValidMaxRps(input.maxRps)) {
    return 'RPS must be an integer between 1 and 10000';
  }
  return null;
}

export function distinctOperatorCount(
  providers: Array<{ id: number; operatorKey: string | null }>,
  selectedIds: Iterable<number>,
): number {
  const selected = new Set(selectedIds);
  const keys = new Set<string>();
  for (const provider of providers) {
    if (!selected.has(provider.id)) continue;
    const key = normalizeOperatorKey(provider.operatorKey);
    if (key) keys.add(key);
  }
  return keys.size;
}

export function majorityThreshold(operatorCount: number): number {
  if (operatorCount < 1) return 0;
  return Math.max(2, Math.floor(operatorCount / 2) + 1);
}
