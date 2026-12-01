import { describe, expect, it } from 'vitest';
import { buildActivationPlan, type ActivationContext } from './SetupWizard';

function emptyCtx(overrides: Partial<ActivationContext> = {}): ActivationContext {
  return {
    isAdmin: true,
    providers: [],
    bitcoinSyncs: [],
    finalizedSyncs: [],
    healthyProviders: 0,
    ...overrides,
  };
}

function provider(
  operatorKey: string | null,
  opts: { enabled?: boolean; networkCode?: string } = {},
) {
  return {
    enabled: opts.enabled ?? true,
    operatorKey,
    networkCode: opts.networkCode ?? 'ETHEREUM_MAINNET',
  };
}

describe('buildActivationPlan', () => {
  it('starts inactive with all required steps open on empty system', () => {
    const plan = buildActivationPlan(emptyCtx());
    expect(plan.total).toBe(6);
    expect(plan.completed).toBe(0);
    expect(plan.active).toBe(false);
    expect(plan.percent).toBe(0);
    expect(plan.steps.map((step) => step.id)).toEqual([
      'providers',
      'operator-rps',
      'enable',
      'sync-enable',
      'bootstrap',
      'tip-live',
    ]);
    expect(plan.steps.find((step) => step.id === 'bootstrap')?.done).toBe(false);
    expect(plan.steps.every((step) => !step.done)).toBe(true);
  });

  it('completes providers only with ≥3 distinct enabled operators', () => {
    const two = buildActivationPlan(emptyCtx({
      providers: [provider('quicknode'), provider('alchemy')],
    }));
    expect(two.steps.find((step) => step.id === 'providers')?.done).toBe(false);

    const three = buildActivationPlan(emptyCtx({
      providers: [provider('quicknode'), provider('alchemy'), provider('chainstack')],
    }));
    expect(three.steps.find((step) => step.id === 'providers')?.done).toBe(true);
  });

  it('counts operators case-insensitively and ignores disabled', () => {
    const plan = buildActivationPlan(emptyCtx({
      providers: [
        provider('QuickNode'),
        provider('quicknode'),
        provider('alchemy', { enabled: false }),
        provider('chainstack'),
      ],
    }));
    // enabled distinct: quicknode + chainstack = 2
    expect(plan.steps.find((step) => step.id === 'providers')?.done).toBe(false);
  });

  it('flags missing operatorKey on sync networks', () => {
    const plan = buildActivationPlan(emptyCtx({
      providers: [
        provider(null),
        provider('alchemy'),
        provider('chainstack'),
        provider(null, { networkCode: 'BASE_MAINNET' }), // non-sync network ignored
      ],
    }));
    expect(plan.steps.find((step) => step.id === 'operator-rps')?.done).toBe(false);
    expect(plan.steps.find((step) => step.id === 'operator-rps')?.tip).toMatch(/1 satırda operatör anahtarı eksik/);
  });

  it('requires enable + healthy for enable step', () => {
    const providers = [provider('quicknode'), provider('alchemy'), provider('chainstack')];
    const noHealthy = buildActivationPlan(emptyCtx({ providers, healthyProviders: 0 }));
    expect(noHealthy.steps.find((step) => step.id === 'enable')?.done).toBe(false);

    const healthy = buildActivationPlan(emptyCtx({ providers, healthyProviders: 2 }));
    expect(healthy.steps.find((step) => step.id === 'enable')?.done).toBe(true);
  });

  it('marks sync-enable when bitcoin or finalized sync is on', () => {
    const btc = buildActivationPlan(emptyCtx({
      bitcoinSyncs: [{ enabled: true, activeProviderCount: 3, tipHeight: 0, tipHash: '' }],
    }));
    expect(btc.steps.find((step) => step.id === 'sync-enable')?.done).toBe(true);

    const eth = buildActivationPlan(emptyCtx({
      finalizedSyncs: [{
        enabled: true,
        independentOperatorCount: 3,
        bootstrapCheckpointHash: '0xabc',
        tipHeight: 0,
        tipHash: null,
      }],
    }));
    expect(eth.steps.find((step) => step.id === 'sync-enable')?.done).toBe(true);
  });

  it('requires bootstrap hash for enabled finalized syncs, or BTC-only sync', () => {
    const empty = buildActivationPlan(emptyCtx());
    expect(empty.steps.find((step) => step.id === 'bootstrap')?.done).toBe(false);

    const missing = buildActivationPlan(emptyCtx({
      finalizedSyncs: [{
        enabled: true,
        independentOperatorCount: 3,
        bootstrapCheckpointHash: null,
        tipHeight: 0,
        tipHash: null,
      }],
    }));
    expect(missing.steps.find((step) => step.id === 'bootstrap')?.done).toBe(false);

    const ok = buildActivationPlan(emptyCtx({
      finalizedSyncs: [{
        enabled: true,
        independentOperatorCount: 3,
        bootstrapCheckpointHash: '0xabc',
        tipHeight: 0,
        tipHash: null,
      }],
    }));
    expect(ok.steps.find((step) => step.id === 'bootstrap')?.done).toBe(true);

    const btcOnly = buildActivationPlan(emptyCtx({
      bitcoinSyncs: [{ enabled: true, activeProviderCount: 3, tipHeight: 0, tipHash: '' }],
    }));
    expect(btcOnly.steps.find((step) => step.id === 'bootstrap')?.done).toBe(true);
  });

  it('marks tip-live from bitcoin or finalized tip height+hash', () => {
    const btc = buildActivationPlan(emptyCtx({
      bitcoinSyncs: [{ enabled: true, activeProviderCount: 3, tipHeight: 100, tipHash: 'abc' }],
    }));
    expect(btc.steps.find((step) => step.id === 'tip-live')?.done).toBe(true);

    const eth = buildActivationPlan(emptyCtx({
      finalizedSyncs: [{
        enabled: true,
        independentOperatorCount: 3,
        bootstrapCheckpointHash: '0x1',
        tipHeight: 50,
        tipHash: '0xdead',
      }],
    }));
    expect(eth.steps.find((step) => step.id === 'tip-live')?.done).toBe(true);
  });

  it('reports active only when every step is done', () => {
    const plan = buildActivationPlan(emptyCtx({
      providers: [provider('quicknode'), provider('alchemy'), provider('chainstack')],
      healthyProviders: 3,
      bitcoinSyncs: [{ enabled: true, activeProviderCount: 3, tipHeight: 900, tipHash: 'tip' }],
    }));
    expect(plan.steps.every((step) => step.done)).toBe(true);
    expect(plan.active).toBe(true);
    expect(plan.completed).toBe(6);
    expect(plan.percent).toBe(100);
  });

  it('hides provider-add CTA for non-admin', () => {
    const plan = buildActivationPlan(emptyCtx({ isAdmin: false }));
    const providers = plan.steps.find((step) => step.id === 'providers');
    expect(providers?.actionLabel).toBeUndefined();
    expect(providers?.action).toBeUndefined();
  });

  it('includes how-to instructions on every activation step', () => {
    const plan = buildActivationPlan(emptyCtx());
    for (const step of plan.steps) {
      expect(step.how.length).toBeGreaterThanOrEqual(3);
      expect(step.why.length).toBeGreaterThan(10);
    }
  });
});
