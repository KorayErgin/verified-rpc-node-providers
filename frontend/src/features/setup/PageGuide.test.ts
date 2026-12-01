import { afterEach, beforeAll, describe, expect, it } from 'vitest';
import {
  buildPageGuide,
  clearPageGuideDismissals,
  dismissPageGuide,
  isPageGuideDismissed,
  pageGuidePendingCount,
  type PageGuideContext,
} from './PageGuide';

function emptyCtx(overrides: Partial<PageGuideContext> = {}): PageGuideContext {
  return {
    isAdmin: true,
    providers: [],
    policies: [],
    bitcoinSyncs: [],
    finalizedSyncs: [],
    alerts: [],
    operationalEvents: 0,
    analyticsRequests: null,
    ...overrides,
  };
}

beforeAll(() => {
  const store = new Map<string, string>();
  Object.defineProperty(globalThis, 'sessionStorage', {
    configurable: true,
    value: {
      getItem: (key: string) => store.get(key) ?? null,
      setItem: (key: string, value: string) => { store.set(key, String(value)); },
      removeItem: (key: string) => { store.delete(key); },
      clear: () => { store.clear(); },
      key: (index: number) => Array.from(store.keys())[index] ?? null,
      get length() { return store.size; },
    },
  });
});

afterEach(() => {
  clearPageGuideDismissals();
});

describe('buildPageGuide', () => {
  it('builds a how-to step list for every workspace page', () => {
    const pages = [
      'overview',
      'providers',
      'networks',
      'p2p',
      'routing',
      'nodes',
      'operations',
      'analytics',
      'alerts',
      'settings',
    ] as const;

    for (const page of pages) {
      const model = buildPageGuide(page, emptyCtx());
      expect(model.page).toBe(page);
      expect(model.steps.length).toBeGreaterThan(0);
      for (const step of model.steps) {
        expect(step.how.length).toBeGreaterThan(0);
        expect(step.why.length).toBeGreaterThan(0);
        expect(['required', 'optional']).toContain(step.kind);
      }
    }
  });

  it('counts only incomplete required steps as pending', () => {
    const empty = buildPageGuide('overview', emptyCtx());
    expect(pageGuidePendingCount(empty)).toBeGreaterThan(0);
    expect(empty.steps.some((step) => step.kind === 'required' && !step.done)).toBe(true);

    const ready = buildPageGuide('overview', emptyCtx({
      providers: [
        { enabled: true, operatorKey: 'quicknode', networkCode: 'BITCOIN_MAINNET' },
        { enabled: true, operatorKey: 'alchemy', networkCode: 'BITCOIN_MAINNET' },
        { enabled: true, operatorKey: 'chainstack', networkCode: 'BITCOIN_MAINNET' },
      ],
      bitcoinSyncs: [{ enabled: true, providerCount: 3, activeProviderCount: 3, tipHeight: 100 }],
    }));
    expect(pageGuidePendingCount(ready)).toBe(0);
  });

  it('marks providers guide incomplete until three distinct operators exist', () => {
    const model = buildPageGuide('providers', emptyCtx({
      providers: [
        { enabled: true, operatorKey: 'quicknode', networkCode: 'ETHEREUM_MAINNET' },
        { enabled: true, operatorKey: 'alchemy', networkCode: 'ETHEREUM_MAINNET' },
      ],
    }));
    const add = model.steps.find((step) => step.id === 'pr-add');
    expect(add?.done).toBe(false);
    expect(add?.action?.type).toBe('add-provider');
  });

  it('requires bootstrap on routing when finalized sync lacks checkpoint', () => {
    const model = buildPageGuide('routing', emptyCtx({
      providers: [
        { enabled: true, operatorKey: 'a', networkCode: 'ETHEREUM_MAINNET' },
        { enabled: true, operatorKey: 'b', networkCode: 'ETHEREUM_MAINNET' },
        { enabled: true, operatorKey: 'c', networkCode: 'ETHEREUM_MAINNET' },
      ],
      finalizedSyncs: [{
        enabled: true,
        independentOperatorCount: 3,
        bootstrapCheckpointHash: null,
        tipHeight: 0,
      }],
    }));
    expect(model.steps.find((step) => step.id === 'rt-bootstrap')?.done).toBe(false);
    expect(pageGuidePendingCount(model)).toBeGreaterThan(0);
  });

  it('tracks active alerts as required work on alerts page', () => {
    const withAlert = buildPageGuide('alerts', emptyCtx({
      alerts: [{ status: 'ACTIVE' }, { status: 'RESOLVED' }],
    }));
    expect(withAlert.steps.find((step) => step.id === 'al-fix')?.done).toBe(false);

    const clear = buildPageGuide('alerts', emptyCtx({
      alerts: [{ status: 'RESOLVED' }],
    }));
    expect(clear.steps.find((step) => step.id === 'al-fix')?.done).toBe(true);
  });
});

describe('page guide session dismissals', () => {
  it('stores and clears per-page dismiss flags in sessionStorage', () => {
    expect(isPageGuideDismissed('providers')).toBe(false);
    dismissPageGuide('providers');
    expect(isPageGuideDismissed('providers')).toBe(true);
    expect(isPageGuideDismissed('routing')).toBe(false);
    clearPageGuideDismissals();
    expect(isPageGuideDismissed('providers')).toBe(false);
  });
});
