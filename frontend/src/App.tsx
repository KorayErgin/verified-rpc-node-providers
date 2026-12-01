import { Fragment, useEffect, useRef, useState, type DragEvent, type FormEvent, type ReactNode } from 'react';
import { Activity, ArrowUpRight, Bell, Blocks, Check, ChevronDown, CircleHelp, Command, Eye, FileSearch, Gauge, Globe2, GripVertical, Layers3, LogOut, Moon, Plus, Radio, Search, Server, Settings2, Shield, ShieldCheck, SlidersHorizontal, Sparkles, Sun, Trash2, X } from 'lucide-react';
import { appConfig, networks } from './config';
import { api, setAccessToken } from './services/api';
import type { Provider } from './types/provider';
import type { Alert, AnalyticsSummary, BitcoinProviderObservation, BitcoinSyncPolicy, FinalizedProviderObservation, FinalizedSyncPolicy, HealthHistoryPoint, OperationalEvent, ProviderHealth, RoutingEvent, RoutingPolicy } from './types/monitoring';
import { RoutingPage } from './features/routing/RoutingPage';
import { AnalyticsPage } from './features/analytics/AnalyticsPage';
import { AlertsPage } from './features/alerts/AlertsPage';
import { P2pPage } from './features/p2p/P2pPage';
import { OperationsPage } from './features/operations/OperationsPage';
import { NodeMonitoringPage } from './features/monitoring/NodeMonitoringPage';
import { NetworkIcon } from './components/NetworkIcon';
import { useI18n, type Language } from './i18n';
import { isValidMaxRps, isValidOperatorKey, requiresOperatorKey, validateProviderCreate } from './lib/providerControls';
import {
  ActivationProgressCard,
  SetupWizard,
  buildActivationPlan,
  type SetupAction,
} from './features/setup/SetupWizard';
import {
  PageGuideWizard,
  buildPageGuide,
  clearPageGuideDismissals,
  dismissPageGuide,
  isPageGuideDismissed,
  pageGuidePendingCount,
  type GuideAction,
} from './features/setup/PageGuide';
import './style.css';

type Session = { accessToken: string; username: string; role: 'ROLE_ADMIN' | 'ROLE_VIEWER'; expiresAt: string };
type Theme = 'light' | 'dark';
type Page = 'overview' | 'providers' | 'networks' | 'p2p' | 'routing' | 'nodes' | 'operations' | 'analytics' | 'alerts' | 'settings';
type SearchResult = { title: string; subtitle: string; page: Page; providerQuery?: string };
const overviewNav = [{ id: 'overview' as const, label: 'Overview', icon: Gauge }];
const connectionNav = [
  { id: 'providers' as const, label: 'RPC endpoints', icon: Layers3 },
  { id: 'p2p' as const, label: 'P2P nodes', icon: Radio },
  { id: 'routing' as const, label: 'Routing policies', icon: SlidersHorizontal },
];
const monitoringNav = [
  { id: 'nodes' as const, label: 'Node monitoring', icon: Server },
  { id: 'operations' as const, label: 'Operations & audit', icon: FileSearch },
  { id: 'networks' as const, label: 'Networks', icon: Globe2 },
  { id: 'analytics' as const, label: 'Analytics', icon: Activity },
  { id: 'alerts' as const, label: 'Alerts', icon: Bell },
];
const nav = [...overviewNav, ...connectionNav, ...monitoringNav];

function readSession(): Session | null {
  try { const raw = sessionStorage.getItem('uci.session'); if (!raw) return null; const s = JSON.parse(raw) as Session; return Date.parse(s.expiresAt) > Date.now() ? s : null; } catch { return null; }
}

export default function App() {
  const { language, setLanguage, t } = useI18n();
  const [session, setSession] = useState<Session | null>(readSession);
  const [theme, setTheme] = useState<Theme>(() => {
    const stored = localStorage.getItem('uci.theme');
    const initial: Theme = stored === 'dark' ? 'dark' : 'light';
    document.documentElement.dataset.theme = initial;
    return initial;
  });
  const [page, setPage] = useState<Page>('overview');
  const [providers, setProviders] = useState<Provider[]>([]);
  const [networkOptions, setNetworkOptions] = useState<string[]>([...networks]);
  const [health, setHealth] = useState<ProviderHealth[]>([]);
  const [healthHistory, setHealthHistory] = useState<HealthHistoryPoint[]>([]);
  const [policies, setPolicies] = useState<RoutingPolicy[]>([]);
  const [bitcoinSync, setBitcoinSync] = useState<BitcoinSyncPolicy | null>(null);
  const [bitcoinTestnetSync, setBitcoinTestnetSync] = useState<BitcoinSyncPolicy | null>(null);
  const [bitcoinTestnet4Sync, setBitcoinTestnet4Sync] = useState<BitcoinSyncPolicy | null>(null);
  const [bitcoinObservations, setBitcoinObservations] = useState<BitcoinProviderObservation[]>([]);
  const [bitcoinTestnetObservations, setBitcoinTestnetObservations] = useState<BitcoinProviderObservation[]>([]);
  const [bitcoinTestnet4Observations, setBitcoinTestnet4Observations] = useState<BitcoinProviderObservation[]>([]);
  const [ethereumSync, setEthereumSync] = useState<FinalizedSyncPolicy | null>(null);
  const [ethereumSepoliaSync, setEthereumSepoliaSync] = useState<FinalizedSyncPolicy | null>(null);
  const [ethereumHoodiSync, setEthereumHoodiSync] = useState<FinalizedSyncPolicy | null>(null);
  const [solanaSync, setSolanaSync] = useState<FinalizedSyncPolicy | null>(null);
  const [solanaDevnetSync, setSolanaDevnetSync] = useState<FinalizedSyncPolicy | null>(null);
  const [finalizedObservations, setFinalizedObservations] = useState<FinalizedProviderObservation[]>([]);
  const [operationalEvents, setOperationalEvents] = useState<OperationalEvent[]>([]);
  const [analytics, setAnalytics] = useState<AnalyticsSummary | null>(null);
  const [routingEvents, setRoutingEvents] = useState<RoutingEvent[]>([]);
  const [alerts, setAlerts] = useState<Alert[]>([]);
  const [error, setError] = useState('');
  const [refreshing, setRefreshing] = useState(false);
  const [addOpen, setAddOpen] = useState(false);
  const [search, setSearch] = useState('');
  const [globalSearch, setGlobalSearch] = useState('');
  const [globalSearchOpen, setGlobalSearchOpen] = useState(false);
  const searchInputRef = useRef<HTMLInputElement>(null);
  const [notificationOpen, setNotificationOpen] = useState(false);
  const notificationRef = useRef<HTMLDivElement>(null);
  const [newName, setNewName] = useState('');
  const [newNetwork, setNewNetwork] = useState<string>(networks[0]);
  const [newUrl, setNewUrl] = useState('');
  const [newOperator, setNewOperator] = useState('');
  const [newMaxRps, setNewMaxRps] = useState(75);
  const [newArchive, setNewArchive] = useState(true);
  const [newDebug, setNewDebug] = useState(false);
  const [newBatch, setNewBatch] = useState(true);
  const [saving, setSaving] = useState(false);
  const [editProvider, setEditProvider] = useState<Provider | null>(null);
  const [editOperator, setEditOperator] = useState('');
  const [editMaxRps, setEditMaxRps] = useState(75);
  const [setupOpen, setSetupOpen] = useState(false);
  const [setupBootstrapped, setSetupBootstrapped] = useState(false);
  const [pageGuideOpen, setPageGuideOpen] = useState(false);
  const [pageGuideBootstrappedFor, setPageGuideBootstrappedFor] = useState<Page | null>(null);
  const isAdmin = session?.role === 'ROLE_ADMIN';

  async function refresh() {
    if (!session) return; setRefreshing(true);
    try {
      const paths = ['/api/v1/providers','/api/v1/health/providers','/api/v1/routing/policies','/api/v1/analytics/summary','/api/v1/analytics/events','/api/v1/alerts','/api/v1/networks','/api/v1/utxo-sync/BITCOIN_MAINNET','/api/v1/utxo-sync/BITCOIN_MAINNET/observations?limit=50','/api/v1/operations/events?limit=200','/api/v1/utxo-sync/BITCOIN_TESTNET3','/api/v1/utxo-sync/BITCOIN_TESTNET3/observations?limit=50','/api/v1/utxo-sync/BITCOIN_TESTNET4','/api/v1/utxo-sync/BITCOIN_TESTNET4/observations?limit=50','/api/v1/chain-sync/ETHEREUM_MAINNET','/api/v1/chain-sync/ETHEREUM_MAINNET/observations?limit=50','/api/v1/chain-sync/SOLANA_MAINNET','/api/v1/chain-sync/SOLANA_MAINNET/observations?limit=50','/api/v1/chain-sync/ETHEREUM_SEPOLIA','/api/v1/chain-sync/ETHEREUM_SEPOLIA/observations?limit=50','/api/v1/chain-sync/ETHEREUM_HOODI','/api/v1/chain-sync/ETHEREUM_HOODI/observations?limit=50','/api/v1/chain-sync/SOLANA_DEVNET','/api/v1/chain-sync/SOLANA_DEVNET/observations?limit=50'] as const;
      const results = await Promise.allSettled(paths.map(path => api<unknown>(path)));
      if (results[0].status==='fulfilled') setProviders(results[0].value as Provider[]);
      if (results[1].status==='fulfilled') setHealth(results[1].value as ProviderHealth[]);
      if (results[2].status==='fulfilled') setPolicies(results[2].value as RoutingPolicy[]);
      if (results[3].status==='fulfilled') setAnalytics(results[3].value as AnalyticsSummary);
      if (results[4].status==='fulfilled') setRoutingEvents(results[4].value as RoutingEvent[]);
      if (results[5].status==='fulfilled') setAlerts(results[5].value as Alert[]);
      if (results[6].status==='fulfilled') {
        const catalog = results[6].value as {code:string}[];
        const codes = catalog.map(item => item.code);
        setNetworkOptions(codes);
        if (codes.length) setNewNetwork(current => codes.includes(current) ? current : codes[0]);
      }
      if (results[7].status==='fulfilled') setBitcoinSync(results[7].value as BitcoinSyncPolicy);
      if (results[8].status==='fulfilled') setBitcoinObservations(results[8].value as BitcoinProviderObservation[]);
      if (results[9].status==='fulfilled') setOperationalEvents(results[9].value as OperationalEvent[]);
      if (results[10].status==='fulfilled') setBitcoinTestnetSync(results[10].value as BitcoinSyncPolicy);
      if (results[11].status==='fulfilled') setBitcoinTestnetObservations(results[11].value as BitcoinProviderObservation[]);
      if (results[12].status==='fulfilled') setBitcoinTestnet4Sync(results[12].value as BitcoinSyncPolicy);
      if (results[13].status==='fulfilled') setBitcoinTestnet4Observations(results[13].value as BitcoinProviderObservation[]);
      if (results[14].status==='fulfilled') setEthereumSync(results[14].value as FinalizedSyncPolicy);
      if (results[16].status==='fulfilled') setSolanaSync(results[16].value as FinalizedSyncPolicy);
      if (results[18].status==='fulfilled') setEthereumSepoliaSync(results[18].value as FinalizedSyncPolicy);
      if (results[20].status==='fulfilled') setEthereumHoodiSync(results[20].value as FinalizedSyncPolicy);
      if (results[22].status==='fulfilled') setSolanaDevnetSync(results[22].value as FinalizedSyncPolicy);
      setFinalizedObservations([
        ...(results[15].status==='fulfilled'?results[15].value as FinalizedProviderObservation[]:[]),
        ...(results[17].status==='fulfilled'?results[17].value as FinalizedProviderObservation[]:[]),
        ...(results[19].status==='fulfilled'?results[19].value as FinalizedProviderObservation[]:[]),
        ...(results[21].status==='fulfilled'?results[21].value as FinalizedProviderObservation[]:[]),
        ...(results[23].status==='fulfilled'?results[23].value as FinalizedProviderObservation[]:[]),
      ]);
      const failed = results.find(result => result.status==='rejected');
      setError(failed?.status==='rejected' ? (failed.reason instanceof Error ? failed.reason.message : 'Could not load live platform data.') : '');
    } finally { setRefreshing(false); }
  }
  useEffect(() => {
    if (!session) return;
    setAccessToken(session.accessToken);
    void refresh();
    const timer = window.setInterval(() => void refresh(), 15000);
    return () => window.clearInterval(timer);
  }, [session?.accessToken]);
  useEffect(() => {
    if (!session || !isAdmin || setupBootstrapped || refreshing) return;
    const plan = buildActivationPlan({
      isAdmin: true,
      providers,
      bitcoinSyncs: [bitcoinSync, bitcoinTestnetSync, bitcoinTestnet4Sync].filter(
        (value): value is BitcoinSyncPolicy => value !== null,
      ),
      finalizedSyncs: [ethereumSync, ethereumSepoliaSync, ethereumHoodiSync, solanaSync, solanaDevnetSync].filter(
        (value): value is FinalizedSyncPolicy => value !== null,
      ),
      healthyProviders: health.filter((item) => item.status === 'HEALTHY').length,
    });
    // Keep opening activation guide on login until the verified stack is fully active.
    if (!plan.active) setSetupOpen(true);
    setSetupBootstrapped(true);
  }, [
    session,
    isAdmin,
    providers,
    health,
    bitcoinSync,
    bitcoinTestnetSync,
    bitcoinTestnet4Sync,
    ethereumSync,
    ethereumSepoliaSync,
    ethereumHoodiSync,
    solanaSync,
    solanaDevnetSync,
    refreshing,
    setupBootstrapped,
  ]);
  function handleSetupNavigate(action: SetupAction) {
    if (action.type === 'providers') {
      setPage('providers');
      if (action.openAdd) setAddOpen(true);
      setSetupOpen(false);
      return;
    }
    if (action.type === 'routing') {
      setPage('routing');
      setSetupOpen(false);
      return;
    }
    setPage('overview');
    setSetupOpen(false);
  }
  function handlePageGuideAction(action: GuideAction) {
    setPageGuideOpen(false);
    if (action.type === 'add-provider') {
      setPage('providers');
      setAddOpen(true);
      return;
    }
    if (action.type === 'replay-setup') {
      setSetupOpen(true);
      return;
    }
    if (action.type === 'goto') {
      setPage(action.page);
      return;
    }
  }
  useEffect(() => {
    if (!session || refreshing || setupOpen) return;
    if (pageGuideBootstrappedFor === page) return;
    setPageGuideBootstrappedFor(page);
    if (isPageGuideDismissed(page)) {
      setPageGuideOpen(false);
      return;
    }
    const bitcoinSyncs = [bitcoinSync, bitcoinTestnetSync, bitcoinTestnet4Sync].filter(
      (value): value is BitcoinSyncPolicy => value !== null,
    );
    const finalizedSyncs = [ethereumSync, ethereumSepoliaSync, ethereumHoodiSync, solanaSync, solanaDevnetSync].filter(
      (value): value is FinalizedSyncPolicy => value !== null,
    );
    const model = buildPageGuide(page, {
      isAdmin: session.role === 'ROLE_ADMIN',
      providers,
      policies,
      bitcoinSyncs,
      finalizedSyncs,
      alerts,
      operationalEvents: operationalEvents.length,
      analyticsRequests: analytics?.requests24h ?? null,
    });
    setPageGuideOpen(pageGuidePendingCount(model) > 0);
  }, [
    session,
    page,
    refreshing,
    setupOpen,
    pageGuideBootstrappedFor,
    providers,
    policies,
    bitcoinSync,
    bitcoinTestnetSync,
    bitcoinTestnet4Sync,
    ethereumSync,
    ethereumSepoliaSync,
    ethereumHoodiSync,
    solanaSync,
    solanaDevnetSync,
    alerts,
    operationalEvents.length,
    analytics?.requests24h,
  ]);
  useEffect(() => {
    if (!session) return;
    const loadHistory=()=>api<HealthHistoryPoint[]>('/api/v1/health/history?hours=24').then(setHealthHistory).catch(()=>undefined);
    void loadHistory();
    const timer=window.setInterval(()=>void loadHistory(),60000);
    return ()=>window.clearInterval(timer);
  },[session?.accessToken]);
  useEffect(() => {
    const onShortcut = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        searchInputRef.current?.focus();
        setGlobalSearchOpen(true);
      }
    };
    window.addEventListener('keydown', onShortcut);
    return () => window.removeEventListener('keydown', onShortcut);
  }, []);
  useEffect(() => {
    if (!notificationOpen) return;
    const onPointerDown = (event: PointerEvent) => {
      if (!notificationRef.current?.contains(event.target as Node)) setNotificationOpen(false);
    };
    document.addEventListener('pointerdown', onPointerDown);
    return () => document.removeEventListener('pointerdown', onPointerDown);
  }, [notificationOpen]);

  function logout() {
    setAccessToken(null);
    sessionStorage.removeItem('uci.session');
    clearPageGuideDismissals();
    setSession(null);
    setProviders([]);
    setHealth([]);
    setHealthHistory([]);
    setPolicies([]);
    setBitcoinSync(null);
    setBitcoinTestnetSync(null);
    setBitcoinTestnet4Sync(null);
    setBitcoinObservations([]);
    setBitcoinTestnetObservations([]);
    setBitcoinTestnet4Observations([]);
    setEthereumSync(null);
    setEthereumSepoliaSync(null);
    setEthereumHoodiSync(null);
    setSolanaSync(null);
    setSolanaDevnetSync(null);
    setFinalizedObservations([]);
    setOperationalEvents([]);
    setAlerts([]);
    setAnalytics(null);
    setRoutingEvents([]);
    setPage('overview');
    setSetupOpen(false);
    setSetupBootstrapped(false);
    setPageGuideOpen(false);
    setPageGuideBootstrappedFor(null);
  }
  async function addProvider(event: FormEvent) {
    event.preventDefault(); setSaving(true);
    try {
      const validation = validateProviderCreate({
        networkCode: newNetwork, operatorKey: newOperator, maxRps: newMaxRps,
      });
      if (validation) throw new Error(validation);
      const existing = providers.filter(provider => provider.networkCode === newNetwork).sort((a, b) => a.priority - b.priority || a.id - b.id);
      const normalized = await Promise.allSettled(existing.map((provider, index) => provider.priority === index + 1 ? Promise.resolve() : api(`/api/v1/providers/${provider.id}/priority`, { method: 'PATCH', body: JSON.stringify({ priority: index + 1 }) })));
      const normalizationFailure = normalized.find(result => result.status === 'rejected');
      if (normalizationFailure?.status === 'rejected') throw normalizationFailure.reason;
      await api('/api/v1/providers', { method: 'POST', body: JSON.stringify({
        name: newName, networkCode: newNetwork, rpcUrl: newUrl, priority: existing.length + 1,
        operatorKey: newOperator || null,
        maxRps: newMaxRps,
        archiveCapable: newArchive, debugCapable: newDebug, batchCapable: newBatch,
        webSocketCapable: /^wss?:\/\//i.test(newUrl), maxRequestBytes: 1048576,
      }) });
      setNewName(''); setNewUrl(''); setNewOperator(''); setNewMaxRps(75); setNewArchive(true); setAddOpen(false); await refresh();
    }
    catch (e) { await refresh(); setError(e instanceof Error ? e.message : 'Could not add provider.'); }
    finally { setSaving(false); }
  }
  async function toggleProvider(provider: Provider) {
    try { await api(`/api/v1/providers/${provider.id}/enabled`, { method: 'PATCH', body: JSON.stringify({ enabled: !provider.enabled }) }); await refresh(); }
    catch (e) { setError(e instanceof Error ? e.message : 'Could not update provider.'); }
  }
  function openProviderControls(provider: Provider) {
    setEditProvider(provider);
    setEditOperator(provider.operatorKey || '');
    setEditMaxRps(provider.maxRps || 75);
  }
  async function saveProviderControls(event: FormEvent) {
    event.preventDefault();
    if (!editProvider) return;
    if (requiresOperatorKey(editProvider.networkCode) && !isValidOperatorKey(editOperator)) {
      setError('operatorKey is required for Bitcoin, Ethereum, and Solana providers');
      return;
    }
    if (editOperator && !isValidOperatorKey(editOperator)) {
      setError('operatorKey must contain 2-64 lowercase letters, numbers, dots, dashes, or underscores');
      return;
    }
    if (!isValidMaxRps(editMaxRps)) {
      setError('RPS must be an integer between 1 and 10000');
      return;
    }
    setSaving(true);
    try {
      await api(`/api/v1/providers/${editProvider.id}/operator-key`, {
        method: 'PATCH', body: JSON.stringify({ operatorKey: editOperator.toLowerCase() || null }),
      });
      await api(`/api/v1/providers/${editProvider.id}/max-rps`, {
        method: 'PATCH', body: JSON.stringify({ maxRps: editMaxRps }),
      });
      setEditProvider(null);
      await refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not update provider operator.');
    } finally {
      setSaving(false);
    }
  }
  async function reorderProviders(networkCode: string, providerIds: number[]) {
    try {
      const current = providers.filter(provider => provider.networkCode === networkCode);
      const updates = await Promise.allSettled(providerIds.map((id, index) => {
        const provider = current.find(item => item.id === id);
        return provider && provider.priority !== index + 1
          ? api(`/api/v1/providers/${id}/priority`, { method: 'PATCH', body: JSON.stringify({ priority: index + 1 }) })
          : Promise.resolve();
      }));
      const updateFailure = updates.find(result => result.status === 'rejected');
      if (updateFailure?.status === 'rejected') throw updateFailure.reason;
      await refresh();
    } catch (e) { await refresh(); setError(e instanceof Error ? e.message : 'Could not update provider priority.'); }
  }
  async function removeProvider(id: number) {
    try { await api<void>(`/api/v1/providers/${id}`, { method: 'DELETE' }); await refresh(); }
    catch (e) { setError(e instanceof Error ? e.message : 'Could not remove provider.'); }
  }
  async function savePolicy(policy: RoutingPolicy) {
    try { await api(`/api/v1/routing/policies/${policy.networkCode}`, { method:'PUT', body:JSON.stringify({strategy:policy.strategy,maxLatencyMs:policy.maxLatencyMs,maxBlockLag:policy.maxBlockLag,failoverEnabled:policy.failoverEnabled,minimumHealthyProviders:policy.minimumHealthyProviders}) }); await refresh(); }
    catch (e) { setError(e instanceof Error ? e.message : 'Could not save routing policy.'); }
  }
  async function saveBitcoinSync(policy: BitcoinSyncPolicy) {
    try {
      await api(`/api/v1/utxo-sync/${policy.networkCode}`, { method:'PUT', body:JSON.stringify({
        enabled:policy.enabled, pollIntervalMs:policy.pollIntervalMs,
        batchSize:policy.batchSize, reorgLookback:policy.reorgLookback,
        staleAfterMs:Math.max(policy.staleAfterMs,policy.pollIntervalMs), providerIds:policy.providerIds,
      }) });
      await refresh();
    } catch (e) { setError(e instanceof Error ? e.message : 'Could not save Bitcoin sync policy.'); }
  }
  async function saveFinalizedSync(policy: FinalizedSyncPolicy) {
    try {
      await api(`/api/v1/chain-sync/${policy.networkCode}`, { method:'PUT', body:JSON.stringify({
        enabled:policy.enabled, pollIntervalMs:policy.pollIntervalMs, batchSize:policy.batchSize,
        staleAfterMs:Math.max(policy.staleAfterMs,policy.pollIntervalMs), providerIds:policy.providerIds,
        bootstrapCheckpointHash: policy.bootstrapCheckpointHash,
      }) });
      await refresh();
    } catch (e) { setError(e instanceof Error ? e.message : 'Could not save finalized sync policy.'); }
  }

  if (!session) return <Login onLogin={(s) => { sessionStorage.setItem('uci.session', JSON.stringify(s)); setAccessToken(s.accessToken); setSession(s); }} />;

  const networksInUse = new Set(providers.map(p => p.networkCode));
  const healthById = new Map(health.map(item => [item.providerId,item]));
  const filteredProviders = providers.filter(p => `${p.name} ${p.networkCode} ${p.rpcUrl}`.toLowerCase().includes(search.toLowerCase()));
  const query = globalSearch.trim().toLowerCase();
  const searchResults: SearchResult[] = query ? [
    ...providers.filter(p => `${p.name} ${p.networkCode} ${p.rpcUrl}`.toLowerCase().includes(query)).map(p => ({ title: p.name, subtitle: t('Provider · {{name}}',{name:t(networkName(p.networkCode))}), page: 'providers' as const, providerQuery: p.name })),
    ...Array.from(new Set([...networks, ...providers.map(p => p.networkCode)])).filter(code => `${code} ${networkName(code)} ${t(networkName(code))}`.toLowerCase().includes(query)).map(code => ({ title: t(networkName(code)), subtitle: t('Network'), page: 'networks' as const })),
    ...alerts.filter(a => `${a.providerName} ${a.networkCode} ${a.message} ${t(a.message)} ${a.severity}`.toLowerCase().includes(query)).map(a => ({ title: t(a.message), subtitle: t('Alert · {{name}}',{name:a.providerName}), page: 'alerts' as const })),
    ...[...nav, { id: 'settings' as const, label: 'Settings', icon: Settings2 }].filter(item => item.label.toLowerCase().includes(query) || t(item.label).toLowerCase().includes(query)).map(item => ({ title: t(item.label), subtitle: t('Workspace page'), page: item.id }))
  ].slice(0, 8) : [];
  const latestAlerts = [...alerts].sort((a,b)=>Date.parse(b.createdAt)-Date.parse(a.createdAt)).slice(0,5);
  const openSearchResult = (result: SearchResult) => {
    setPage(result.page);
    if (result.providerQuery) setSearch(result.providerQuery);
    setGlobalSearch('');
    setGlobalSearchOpen(false);
  };
  const title = t(nav.find(item => item.id === page)?.label || 'Overview');
  const pageTitle = page === 'settings' ? t('Settings') : title;
  const initials = session.username.slice(0, 1).toUpperCase();
  const bitcoinSyncsLive = [bitcoinSync, bitcoinTestnetSync, bitcoinTestnet4Sync].filter(
    (value): value is BitcoinSyncPolicy => value !== null,
  );
  const finalizedSyncsLive = [ethereumSync, ethereumSepoliaSync, ethereumHoodiSync, solanaSync, solanaDevnetSync].filter(
    (value): value is FinalizedSyncPolicy => value !== null,
  );
  const activationPlan = buildActivationPlan({
    isAdmin: !!isAdmin,
    providers,
    bitcoinSyncs: bitcoinSyncsLive,
    finalizedSyncs: finalizedSyncsLive,
    healthyProviders: health.filter((item) => item.status === 'HEALTHY').length,
  });
  const pageGuide = buildPageGuide(page, {
    isAdmin: !!isAdmin,
    providers,
    policies,
    bitcoinSyncs: bitcoinSyncsLive,
    finalizedSyncs: finalizedSyncsLive,
    alerts,
    operationalEvents: operationalEvents.length,
    analyticsRequests: analytics?.requests24h ?? null,
  });
  const pageGuidePending = pageGuidePendingCount(pageGuide);

  return <div className="shell">
    <aside className="sidebar">
      <div className="brand"><div className="brand-mark"><Blocks size={21} strokeWidth={2.2}/></div><div><b>verified<span>rpc</span></b><small>{t('CONTROL PLANE')}</small></div><button className="workspace-switch" aria-label={t('Workspace')}><ChevronDown size={15}/></button></div>
      <div className="workspace-pill"><span className="workspace-dot"/> {t('Infrastructure')} <span className="env">{t('PROD')}</span></div>
      <div className="sidebar-nav">
        <div className="nav-section"><div className="nav-caption">{t('PLATFORM')}</div><nav>{overviewNav.map(({id,label,icon:Icon}) => <button key={id} className={`nav-item ${page===id?'selected':''}`} onClick={()=>setPage(id)}><Icon size={17}/><span>{t(label)}</span></button>)}</nav></div>
        <div className="nav-section"><div className="nav-caption">{t('Connectivity')}</div><nav>{connectionNav.map(({id,label,icon:Icon}) => <button key={id} className={`nav-item ${page===id?'selected':''}`} onClick={()=>setPage(id)}><Icon size={17}/><span>{t(label)}</span></button>)}</nav></div>
        <div className="nav-section"><div className="nav-caption">{t('Monitoring')}</div><nav>{monitoringNav.map(({id,label,icon:Icon}) => <button key={id} className={`nav-item ${page===id?'selected':''}`} onClick={()=>setPage(id)}><Icon size={17}/><span>{t(label)}</span>{id==='alerts'&&alerts.filter(a=>a.status==='ACTIVE').length>0&&<span className="nav-count">{alerts.filter(a=>a.status==='ACTIVE').length}</span>}</button>)}</nav></div>
      </div>
      <div className="sidebar-bottom">
        <button className={`nav-item ${page==='settings'?'selected':''}`} onClick={()=>setPage('settings')}><Settings2 size={17}/><span>{t('Settings')}</span></button>
        <div className="sidebar-user"><div className="avatar">{initials}</div><div className="user-meta"><b>{session.username}</b><small>{t(isAdmin?'Administrator':'View only')}</small></div><button onClick={logout} title={t('Sign out')}><LogOut size={16}/></button></div>
      </div>
    </aside>

    <main className="main-area">
      <header className="topbar"><div className="breadcrumbs"><span>{t('Workspace')}</span><span className="crumb-slash">/</span><b>{pageTitle}</b></div><div className="top-actions"><div className="global-search-wrap"><label className="global-search"><Search size={15}/><input ref={searchInputRef} value={globalSearch} onFocus={()=>setGlobalSearchOpen(true)} onBlur={()=>setGlobalSearchOpen(false)} onChange={event=>{setGlobalSearch(event.target.value);setGlobalSearchOpen(true);}} onKeyDown={event=>{if(event.key==='Escape')setGlobalSearchOpen(false);if(event.key==='Enter'&&searchResults[0])openSearchResult(searchResults[0]);}} placeholder={t('Search anything...')} aria-label={t('Search providers, networks, alerts and pages')}/><kbd>⌘ K</kbd></label>{globalSearchOpen&&globalSearch.trim()&&<div className="global-search-results" role="listbox">{searchResults.length?searchResults.map((result,index)=><button type="button" role="option" aria-selected={index===0} key={`${result.subtitle}-${result.title}-${index}`} onMouseDown={event=>event.preventDefault()} onClick={()=>openSearchResult(result)}><span className="search-result-icon"><Search size={13}/></span><span><b>{result.title}</b><small>{result.subtitle}</small></span><ArrowUpRight size={13}/></button>):<div className="search-no-results">{t('No matching providers, networks, alerts, or pages.')}</div>}</div>}</div><div className="notification-wrap" ref={notificationRef}><button className="icon-button notification-button" aria-label={t('Notifications')} aria-expanded={notificationOpen} onClick={()=>setNotificationOpen(value=>!value)}><Bell size={17}/>{alerts.some(alert=>alert.status==='ACTIVE')&&<i/>}</button>{notificationOpen&&<div className="notification-popover"><div className="notification-popover-head"><div><b>{t('Recent alerts')}</b><small>{t('Latest 5 notifications')}</small></div><button onClick={()=>{setPage('alerts');setNotificationOpen(false);}}>{t('View all')}</button></div>{latestAlerts.length?latestAlerts.map(alert=><button className="notification-item" key={alert.id} onClick={()=>{setPage('alerts');setNotificationOpen(false);}}><span className={`notification-severity ${alert.severity.toLowerCase()}`}/><span className="notification-item-copy"><b>{alert.providerName}</b><small>{t(alert.message)}</small><em>{new Date(alert.createdAt).toLocaleString(language==='tr'?'tr-TR':'en-US')}</em></span><span className={`notification-state ${alert.status.toLowerCase()}`}>{t(alert.status==='ACTIVE'?'Active':'Resolved')}</span></button>):<div className="notification-empty">{t('No alerts recorded yet.')}</div>}</div>}</div><div className="top-divider"/><div className="top-avatar">{initials}</div></div></header>
      <div className="content">
        <div className="page-heading"><div><div className="eyebrow"><span className="live-dot"/> {t('INFRASTRUCTURE OVERVIEW')}</div><h1>{page==='overview'?t('Good morning, {{name}}',{name:session.username}):pageTitle}</h1><p>{page==='overview'?t('Your blockchain infrastructure at a glance.'):page==='providers'?t('Manage the RPC connections powering your custody stack.'):page==='settings'?t('Personalize your workspace appearance and account preferences.'):t('Monitor and manage {{name}} across your infrastructure.',{name:title.toLowerCase()})}</p></div><div className="heading-actions">{!isAdmin&&<span className="view-badge"><Eye size={14}/> {t('View mode')}</span>}{isAdmin&&<button type="button" className={`button secondary page-guide-trigger${!activationPlan.active?' has-pending':''}`} onClick={()=>setSetupOpen(true)}><Sparkles size={15}/> {t('Activation')}{!activationPlan.active&&<span className="page-guide-count">{activationPlan.total-activationPlan.completed}</span>}</button>}<button type="button" className={`button secondary page-guide-trigger${pageGuidePending?' has-pending':''}`} onClick={()=>setPageGuideOpen(true)}><CircleHelp size={15}/> {t('Page guide')}{pageGuidePending>0&&<span className="page-guide-count">{pageGuidePending}</span>}</button>{page!=='settings'&&<button className="button secondary" onClick={()=>void refresh()}><Activity size={15} className={refreshing?'spin':''}/> {t('Refresh')}</button>}{isAdmin&&page==='providers'&&<button className="button primary" onClick={()=>setAddOpen(true)}><Plus size={16}/> {t('Add provider')}</button>}</div></div>
        {error&&<div className="notice error-notice"><span>{t(error)}</span><button onClick={()=>setError('')}><X size={15}/></button></div>}
        {page==='overview'&&<Overview providers={providers} health={healthById} analytics={analytics} alerts={alerts} onGo={setPage} activationPlan={activationPlan} onOpenActivation={()=>setSetupOpen(true)}/>}
        {page==='providers'&&<Providers providers={filteredProviders} health={healthById} total={providers.length} networksCount={networksInUse.size} isAdmin={!!isAdmin} search={search} setSearch={setSearch} toggleProvider={toggleProvider} setProviderOperator={openProviderControls} reorderProviders={reorderProviders} removeProvider={removeProvider}/>}
        {page==='networks'&&<Networks providers={providers} health={healthById} isAdmin={!!isAdmin}/>}
        {page==='p2p'&&<P2pPage isAdmin={!!isAdmin}/>}
        {page==='routing'&&<RoutingPage policies={policies} health={healthById} providers={providers} bitcoinSyncs={[bitcoinSync,bitcoinTestnetSync,bitcoinTestnet4Sync].filter((value):value is BitcoinSyncPolicy=>value!==null)} bitcoinObservations={[...bitcoinObservations,...bitcoinTestnetObservations,...bitcoinTestnet4Observations]} finalizedSyncs={[ethereumSync,ethereumSepoliaSync,ethereumHoodiSync,solanaSync,solanaDevnetSync].filter((value):value is FinalizedSyncPolicy=>value!==null)} finalizedObservations={finalizedObservations} isAdmin={!!isAdmin} onSave={savePolicy} onSaveBitcoinSync={saveBitcoinSync} onSaveFinalizedSync={saveFinalizedSync}/>}
        {page==='nodes'&&<NodeMonitoringPage providers={providers} health={healthById} bitcoinSyncs={[bitcoinSync,bitcoinTestnetSync,bitcoinTestnet4Sync].filter((value):value is BitcoinSyncPolicy=>value!==null)} finalizedSyncs={[ethereumSync,ethereumSepoliaSync,ethereumHoodiSync,solanaSync,solanaDevnetSync].filter((value):value is FinalizedSyncPolicy=>value!==null)} observations={[...bitcoinObservations,...bitcoinTestnetObservations,...bitcoinTestnet4Observations]} finalizedObservations={finalizedObservations}/>}
        {page==='operations'&&<OperationsPage events={operationalEvents}/>}
        {page==='analytics'&&<AnalyticsPage summary={analytics} events={routingEvents} healthHistory={healthHistory}/>}
        {page==='alerts'&&<AlertsPage alerts={alerts}/>}
        {page==='settings'&&<Settings theme={theme} onThemeChange={value=>{localStorage.setItem('uci.theme',value);document.documentElement.dataset.theme=value;setTheme(value);}} language={language} onLanguageChange={setLanguage} session={session} onReplaySetup={()=>setSetupOpen(true)}/>}
        <footer className="page-footer"><span>© 2026 {appConfig.productName}</span><span><span className="footer-status"/> {t('Control plane connected')} <span className="footer-sep">·</span> v1.0.0</span></footer>
      </div>
    </main>
    {setupOpen&&isAdmin&&(
      <SetupWizard
        plan={activationPlan}
        onNavigate={handleSetupNavigate}
        onClose={()=>setSetupOpen(false)}
      />
    )}
    {pageGuideOpen&&!setupOpen&&(
      <PageGuideWizard
        key={page}
        model={pageGuide}
        onAction={handlePageGuideAction}
        onClose={()=>{dismissPageGuide(page);setPageGuideOpen(false);}}
      />
    )}
    {editProvider&&<div className="modal-backdrop" onMouseDown={e=>{if(e.target===e.currentTarget&&!saving)setEditProvider(null)}}><div className="modal" role="dialog" aria-modal="true"><div className="modal-heading"><div><span className="modal-icon"><ShieldCheck size={18}/></span><h2>{t('Operator & RPS controls')}</h2><p>{editProvider.name} · {editProvider.networkCode}</p></div><button className="icon-button" onClick={()=>setEditProvider(null)} aria-label={t('Close')} disabled={saving}><X size={17}/></button></div><form onSubmit={saveProviderControls} className="provider-form"><label>{t('Independent operator key')}<input required={requiresOperatorKey(editProvider.networkCode)} pattern="[a-z0-9][a-z0-9._-]{1,63}" maxLength={64} value={editOperator} onChange={e=>setEditOperator(e.target.value.toLowerCase())}/><small>{t('Matches backend operatorKey independence rules for sync quorum.')}</small></label><label>{t('Contracted RPS limit')}<input required type="number" min="1" max="10000" value={editMaxRps} onChange={e=>setEditMaxRps(Number(e.target.value))}/><small>{t('The gateway uses at most 80% of this contract limit.')}</small></label>{editProvider.rateLimitedUntil&&<div className="notice error-notice"><span>{t('Rate-limited until {{time}}').replace('{{time}}', new Date(editProvider.rateLimitedUntil).toLocaleString())}</span></div>}<div className="modal-footer"><button type="button" className="button secondary" onClick={()=>setEditProvider(null)} disabled={saving}>{t('Cancel')}</button><button disabled={saving} className="button primary">{saving?t('Saving…'):t('Save controls')}</button></div></form></div></div>}
    {addOpen&&<div className="modal-backdrop" onMouseDown={e=>{if(e.target===e.currentTarget)setAddOpen(false)}}><div className="modal" role="dialog" aria-modal="true"><div className="modal-heading"><div><span className="modal-icon"><Plus size={18}/></span><h2>{t('Add provider')}</h2><p>{t('Connect an RPC endpoint to your infrastructure.')}</p></div><button className="icon-button" onClick={()=>setAddOpen(false)} aria-label={t('Close')}><X size={17}/></button></div><form onSubmit={addProvider} className="provider-form"><label>{t('Provider name')}<input required maxLength={120} placeholder={t('e.g. PublicNode Ethereum')} value={newName} onChange={e=>setNewName(e.target.value)}/></label><label>{t('Independent operator key')}<input required={requiresOperatorKey(newNetwork)} pattern="[a-z0-9][a-z0-9._-]{1,63}" maxLength={64} placeholder={t('e.g. quicknode')} value={newOperator} onChange={e=>setNewOperator(e.target.value.toLowerCase())}/><small>{t('Required for Bitcoin, Ethereum, and Solana. Same company endpoints share one quorum vote.')}</small></label><label>{t('Contracted RPS limit')}<input required type="number" min="1" max="10000" value={newMaxRps} onChange={e=>setNewMaxRps(Number(e.target.value))}/><small>{t('The gateway uses at most 80% and reserves capacity for recovery probes.')}</small></label><label>{t('Blockchain network')}<select value={newNetwork} onChange={e=>setNewNetwork(e.target.value)}>{networkOptions.map(n=><option key={n} value={n}>{t(networkName(n))}</option>)}</select></label><label>{t('RPC endpoint URL')}<input required type="url" placeholder={t('https://your-rpc-endpoint')} value={newUrl} onChange={e=>setNewUrl(e.target.value)}/><small>{t('Credentials in URLs can be exposed in logs. Use a private endpoint or secret manager for production.')}</small></label><div className="capability-options"><label><input type="checkbox" checked={newBatch} onChange={e=>setNewBatch(e.target.checked)}/> {t('Batch RPC')}</label><label><input type="checkbox" checked={newArchive} onChange={e=>setNewArchive(e.target.checked)}/> {t('Archive')}</label><label><input type="checkbox" checked={newDebug} onChange={e=>setNewDebug(e.target.checked)}/> {t('Debug / trace')}</label></div><div className="modal-footer"><button type="button" className="button secondary" onClick={()=>setAddOpen(false)}>{t('Cancel')}</button><button disabled={saving} className="button primary">{saving?t('Saving…'):t('Add provider')}</button></div></form></div></div>}
  </div>;
}

function Login({onLogin}:{onLogin:(s:Session)=>void}) {
  const {t}=useI18n();
  const [username,setUsername]=useState(''); const [password,setPassword]=useState(''); const [error,setError]=useState(''); const [busy,setBusy]=useState(false);
  async function submit(event:FormEvent){event.preventDefault();setBusy(true);setError('');try{const data=await api<Session>('/api/v1/auth/login',{method:'POST',body:JSON.stringify({username,password})});onLogin(data);}catch{setError(t('The email or password you entered is incorrect. Please try again.'));}finally{setBusy(false);}}
  return <div className="login-page"><div className="login-art"><div className="login-art-grid"/><div className="login-brand"><div className="brand-mark"><Blocks size={21}/></div><span>verified<span>rpc</span></span></div><div className="login-art-copy"><div className="art-eyebrow"><Sparkles size={14}/> {t('CUSTODY-GRADE READS')}</div><h2>{t('One reliable layer')}<br/>{t('for every chain.')}</h2><p>{t('Tip-pinned quorum, Option-1 binds, fail-closed verified RPC — one control plane for BTC, ETH, and SOL.')}</p><div className="art-metrics"><div><b>2/3</b><span>{t('MAJORITY')}</span></div><div><b>3</b><span>{t('CHAINS')}</span></div><div><b>1</b><span>{t('CONTROL PLANE')}</span></div></div></div><div className="login-art-foot"><span>{t('FAIL-CLOSED · OPERATOR-AWARE · TIP-PINNED')}</span><span>© 2026 VERIFIED RPC</span></div></div><div className="login-panel"><div className="login-top"><span>{t('Workspace access')}</span><button className="help-link"><CircleHelp size={15}/>{t('Help')}</button></div><div className="login-form-wrap"><div className="login-symbol"><ShieldCheck size={24}/></div><h1>{t('Welcome back')}</h1><p>{t('Sign in to your infrastructure workspace.')}</p><form onSubmit={submit}><label>{t('Username')}<input autoComplete="username" required autoFocus placeholder={t('Enter your username')} value={username} onChange={e=>setUsername(e.target.value)}/></label><label>{t('Password')}<div className="password-field"><input autoComplete="current-password" required type="password" placeholder={t('Enter your password')} value={password} onChange={e=>setPassword(e.target.value)}/><span><Shield size={14}/></span></div></label>{error&&<div className="login-error">{error}</div>}<button className="button primary login-submit" disabled={busy}>{busy?t('Signing in…'):t('Sign in securely')}<ArrowUpRight size={16}/></button></form><div className="login-info"><ShieldCheck size={15}/><span>{t('Role permissions protect your workspace.')}</span></div></div><div className="login-legal"><span>© 2026 {appConfig.productName}</span><span>{t('Privacy')} <i>·</i> {t('Terms')} <i>·</i> {t('Security')}</span></div></div></div>;
}

function Overview({providers,health,analytics,alerts,onGo,activationPlan,onOpenActivation}:{providers:Provider[];health:Map<number,ProviderHealth>;analytics:AnalyticsSummary|null;alerts:Alert[];onGo:(p:Page)=>void;activationPlan:ReturnType<typeof buildActivationPlan>;onOpenActivation:()=>void}) {
  const {t,language}=useI18n();
  const samples=Array.from(health.values());
  const healthy=samples.filter(item=>item.status==='HEALTHY').length;
  const activeAlerts=alerts.filter(item=>item.status==='ACTIVE').length;
  const networkCount=new Set(providers.map(item=>item.networkCode)).size;
  const uptime=samples.length?Math.round(healthy/samples.length*100):null;
  return <>
    <ActivationProgressCard plan={activationPlan} onOpen={onOpenActivation} onGo={(page)=>onGo(page)}/>
    <section className="metric-grid">
      <Metric title={t('Monitored providers')} value={samples.length?`${healthy} / ${samples.length}`:'—'} delta={uptime===null?t('Waiting for first RPC probe'):t('{{percent}}% currently healthy',{percent:uptime})} icon={<Activity size={17}/>} accent="green"/>
      <Metric title={t('Enabled endpoints')} value={providers.filter(p=>p.enabled).length} delta={t('{{count}} configured',{count:providers.length})} icon={<Layers3 size={17}/>} accent="blue"/>
      <Metric title={t('Gateway requests · 24h')} value={analytics?.requests24h??'—'} delta={t('{{count}} recovered by failover',{count:analytics?.failoverRequests??0})} icon={<Gauge size={17}/>} accent="purple"/>
      <Metric title={t('Active alerts')} value={activeAlerts} delta={t(activeAlerts?'Requires attention':'No active incidents')} icon={<Bell size={17}/>} accent="amber"/>
    </section>
    <section className="overview-grid">
      <div className="card network-card"><div className="card-head"><div><h2>{t('Live network health')}</h2><p>{t('Provider probe state, block height, and latency')}</p></div><button className="text-button" onClick={()=>onGo('networks')}>{t('View networks')} <ArrowUpRight size={14}/></button></div>
        {providers.length?Array.from(new Set(providers.map(p=>p.networkCode))).map(code=>{
          const list=providers.filter(p=>p.networkCode===code);const enabledList=list.filter(p=>p.enabled);const measured=enabledList.map(p=>health.get(p.id)).filter((h):h is ProviderHealth=>!!h);const up=measured.filter(h=>h.status==='HEALTHY').length;const worst=!enabledList.length?'DISABLED':measured.some(h=>h.status==='UNHEALTHY')?'UNHEALTHY':measured.some(h=>h.status==='DEGRADED')?'DEGRADED':measured.length?'HEALTHY':'CHECKING';const heights=measured.map(h=>h.blockHeight).filter((v):v is number=>v!==null);const latency=measured.filter(h=>h.latencyMs!==null).map(h=>h.latencyMs as number);const avg=latency.length?Math.round(latency.reduce((a,b)=>a+b,0)/latency.length):null;
          return <div className="network-row" key={code}><NetworkIcon networkCode={code} className="chain-icon" size={31}/><div className="network-info"><b>{t(networkName(code))}</b><small>{heights.length?t('{{up}}/{{total}} providers healthy · Block {{height}}',{up,total:list.filter(p=>p.enabled).length,height:Math.max(...heights).toLocaleString(language==='tr'?'tr-TR':'en-US')}):t('{{up}}/{{total}} providers healthy · waiting for block data',{up,total:list.filter(p=>p.enabled).length})}</small></div><div className="network-providers"><span>{avg===null?'—':`${avg} ms`}</span></div><span className={`status-pill ${worst==='HEALTHY'?'active':worst==='CHECKING'?'checking':'inactive'}`}><i/>{t(worst==='HEALTHY'?'Healthy':worst==='CHECKING'?'Checking':worst==='DISABLED'?'Disabled':worst==='UNHEALTHY'?'Unhealthy':'Degraded')}</span></div>
        }):<EmptyState title={t('No providers yet')} text={t('Add an RPC provider to begin monitoring network health.')}/>}
        <div className="card-foot"><span className="foot-dot"/>{t('Health checks run every 15 seconds · samples retained for 30 days')}</div>
      </div>
      <div className="card side-card"><div className="card-head"><div><h2>{t('Workspace access')}</h2><p>{t('Permissions and account')}</p></div><div className="small-shield"><ShieldCheck size={18}/></div></div>
        <div className="access-box"><div className="access-avatar">{sessionStorage.getItem('uci.session')?JSON.parse(sessionStorage.getItem('uci.session')||'{}').username?.slice(0,1).toUpperCase():'U'}</div><div><b>{sessionStorage.getItem('uci.session')?JSON.parse(sessionStorage.getItem('uci.session')||'{}').username:'User'}</b><small>{t('Signed in to this workspace')}</small></div></div>
        <div className="role-row"><span>{t('Current role')}</span><span className={`role-chip ${JSON.parse(sessionStorage.getItem('uci.session')||'{}').role==='ROLE_ADMIN'?'admin':''}`}><Shield size={12}/>{t(JSON.parse(sessionStorage.getItem('uci.session')||'{}').role==='ROLE_ADMIN'?'Administrator':'View only')}</span></div>
        <div className="role-note"><Check size={14}/><span>{t('Role permissions are enforced by the backend API.')}</span></div>
      </div>
    </section>
    <section className="card quick-card"><div className="card-head"><div><h2>{t('Gateway at a glance')}</h2><p>{t('Live request and incident indicators')}</p></div></div><div className="quick-actions">
      <button onClick={()=>onGo('providers')}><span className="quick-icon blue"><Layers3 size={18}/></span><span><b>{t('Provider status')}</b><small>{t('{{healthy}} healthy of {{total}} monitored',{healthy,total:samples.length})}</small></span><ArrowUpRight size={16}/></button>
      <button onClick={()=>onGo('routing')}><span className="quick-icon purple"><SlidersHorizontal size={18}/></span><span><b>{t('Smart routing')}</b><small>{t('{{count}} network policies configured',{count:networkCount})}</small></span><ArrowUpRight size={16}/></button>
      <button onClick={()=>onGo('alerts')}><span className="quick-icon amber"><Bell size={18}/></span><span><b>{t('Alert center')}</b><small>{t('{{count}} active provider alerts',{count:activeAlerts})}</small></span><ArrowUpRight size={16}/></button>
    </div></section>
  </>;
}

function Metric({title,value,delta,icon,accent}:{title:string;value:string|number;delta:string;icon:ReactNode;accent:string}){return <div className="metric-card"><div className="metric-top"><span>{title}</span><i className={`metric-icon ${accent}`}>{icon}</i></div><div className="metric-value">{value}</div><div className="metric-delta"><span className="delta-dot"/>{delta}</div></div>}

function Providers({providers,health,total,networksCount,isAdmin,search,setSearch,toggleProvider,setProviderOperator,reorderProviders,removeProvider}:{providers:Provider[];health:Map<number,ProviderHealth>;total:number;networksCount:number;isAdmin:boolean;search:string;setSearch:(s:string)=>void;toggleProvider:(p:Provider)=>void;setProviderOperator:(p:Provider)=>void;reorderProviders:(networkCode:string,providerIds:number[])=>Promise<void>;removeProvider:(id:number)=>void}) {
  const {t,language}=useI18n();
  const [draggedId,setDraggedId]=useState<number|null>(null);
  const [reordering,setReordering]=useState(false);
  const [pendingReorder,setPendingReorder]=useState<{networkCode:string;providerIds:number[];providerName:string;priority:number}|null>(null);
  const [pendingRemoval,setPendingRemoval]=useState<Provider|null>(null);
  const [confirmBusy,setConfirmBusy]=useState(false);
  const groups=Array.from(new Set(providers.map(provider=>provider.networkCode))).sort((a,b)=>networkName(a).localeCompare(networkName(b))).map(code=>({code,items:providers.filter(provider=>provider.networkCode===code).sort((a,b)=>a.priority-b.priority||a.id-b.id)}));
  useEffect(()=>{if(!pendingReorder&&!pendingRemoval)return;const onKey=(event:KeyboardEvent)=>{if(event.key==='Escape'&&!confirmBusy){setPendingReorder(null);setPendingRemoval(null);}};window.addEventListener('keydown',onKey);return()=>window.removeEventListener('keydown',onKey);},[pendingReorder,pendingRemoval,confirmBusy]);

  async function confirmReorder(){if(!pendingReorder)return;setConfirmBusy(true);setReordering(true);try{await reorderProviders(pendingReorder.networkCode,pendingReorder.providerIds);setPendingReorder(null);}finally{setReordering(false);setConfirmBusy(false);}}
  async function confirmRemoval(){if(!pendingRemoval)return;setConfirmBusy(true);try{await removeProvider(pendingRemoval.id);setPendingRemoval(null);}finally{setConfirmBusy(false);}}

  async function dropProvider(networkCode:string,targetId:number,event:DragEvent<HTMLDivElement>) {
    event.preventDefault();
    const sourceId=Number(event.dataTransfer.getData('text/plain'))||draggedId;
    if(sourceId===null||sourceId===targetId)return;
    const group=groups.find(item=>item.code===networkCode)?.items||[];
    const from=group.findIndex(provider=>provider.id===sourceId);
    const to=group.findIndex(provider=>provider.id===targetId);
    if(from<0||to<0)return;
    const reordered=[...group];
    const [moved]=reordered.splice(from,1);
    reordered.splice(to,0,moved);
    setPendingReorder({networkCode,providerIds:reordered.map(provider=>provider.id),providerName:group[from].name,priority:to+1});
    setDraggedId(null);
  }

  return <>
    <section className="metric-grid compact"><Metric title={t('Total providers')} value={total} delta={t('Configured endpoints')} icon={<Layers3 size={17}/>} accent="blue"/><Metric title={t('Healthy')} value={[...health.values()].filter(h=>h.status==='HEALTHY').length} delta={t('From live chain-aware probes')} icon={<Activity size={17}/>} accent="green"/><Metric title={t('Networks covered')} value={networksCount} delta={t('Unique blockchain networks')} icon={<Globe2 size={17}/>} accent="purple"/><Metric title={t('Access')} value={t(isAdmin?'Admin':'View only')} delta={t(isAdmin?'Can edit configuration':'Read only permissions')} icon={<ShieldCheck size={17}/>} accent="amber"/></section>
    <section className="card table-card"><div className="table-toolbar"><div><h2>{t('RPC providers')}</h2><p>{t(isAdmin?(search.trim()?'Clear search to reorder endpoints.':'Endpoints are grouped by network. Drag to set routing order.'):'Endpoints are grouped by network and sorted by routing priority.')}</p></div><label className="table-search"><Search size={15}/><input placeholder={t('Search providers')} value={search} onChange={e=>setSearch(e.target.value)}/></label></div>
      <div className="provider-table"><div className="provider-tr provider-th"><span>{t('PROVIDER')}</span><span>{t('NETWORK')}</span><span>OPERATOR / RPS</span><span>{t('CHAIN HEAD / LATENCY')}</span><span>{t('HEALTH')}</span><span>{t('PRIORITY')}</span>{isAdmin&&<span>{t('ACTIONS')}</span>}</div>
        {groups.map(group=><Fragment key={group.code}><div className="provider-network-heading"><NetworkIcon networkCode={group.code} size={25}/><span><b>{t(networkName(group.code))}</b><small>{t('{{count}} endpoints',{count:group.items.length})}</small></span></div>{group.items.map((p,index)=>{const h=health.get(p.id);const canDrag=isAdmin&&!search.trim()&&!reordering&&!pendingReorder;const capabilities=[p.batchCapable?'batch':'',p.archiveCapable?'archive':'',p.debugCapable?'debug':'',p.webSocketCapable?'ws':''].filter(Boolean).join(' · ');return <div className={`provider-tr ${isAdmin?'':'readonly-provider'} ${canDrag?'draggable-provider':''} ${draggedId===p.id?'provider-dragging':''}`} key={p.id} draggable={canDrag} onDragStart={event=>{if(!canDrag)return;setDraggedId(p.id);event.dataTransfer.effectAllowed='move';event.dataTransfer.setData('text/plain',String(p.id));}} onDragOver={event=>{if(canDrag&&draggedId!==null){event.preventDefault();event.dataTransfer.dropEffect='move';}}} onDrop={event=>{if(canDrag)void dropProvider(group.code,p.id,event);}} onDragEnd={()=>setDraggedId(null)}><span className="provider-cell">{canDrag&&<GripVertical className="provider-drag-handle" size={14}/>}<NetworkIcon networkCode={p.networkCode} className="provider-logo" size={29}/><span><b>{p.name}</b><small>{capabilities||t('RPC endpoint')}</small></span></span><span><span className="network-tag"><i className={networkAccent(p.networkCode)}/>{t(networkName(p.networkCode))}</span><small className="network-code">{h?.chainIdentity||p.expectedChainIdentity||p.networkCode}</small></span><span className="operator-cell"><b className={p.operatorKey?'':'operator-missing'}>{p.operatorKey||'missing'}</b><small>{p.maxRps} RPS{p.rateLimitedUntil?` · limited ${new Date(p.rateLimitedUntil).toLocaleTimeString()}`:''}</small></span><span className="health-measure"><b>{h?.finalizedHeight?.toLocaleString(language==='tr'?'tr-TR':'en-US')??h?.blockHeight?.toLocaleString(language==='tr'?'tr-TR':'en-US')??'—'}</b><small>{h?.latencyMs===null||h?.latencyMs===undefined?t('No probe'):t('{{latency}} ms latency · {{lag}} block lag',{latency:h.latencyMs,lag:h.blockLag??0})}</small></span><span>{!p.enabled?<span className="status-pill inactive"><i/>{t('Disabled')}</span>:h?<span className={`status-pill ${h.status==='HEALTHY'?'active':h.status==='DEGRADED'?'warning':'inactive'}`}><i/>{t(h.status==='HEALTHY'?'Healthy':h.status==='DEGRADED'?'Degraded':h.status==='MISCONFIGURED'?'Misconfigured':'Unhealthy')} · {Math.round(h.healthScore)}</span>:<span className="status-pill checking"><i/>{t('Checking')}</span>}</span><span className="priority-chip">P{index+1}</span>{isAdmin&&<span className="table-actions"><button className="delete-button" title="Edit operator & RPS" aria-label="Edit operator and RPS" onClick={()=>setProviderOperator(p)}><ShieldCheck size={15}/></button><button className={`toggle ${p.enabled?'on':''}`} aria-label={t(p.enabled?'Disable provider':'Enable provider')} onClick={()=>toggleProvider(p)}><i/></button><button className="delete-button" aria-label={t('Remove provider')} onClick={()=>setPendingRemoval(p)}><Trash2 size={15}/></button></span>}</div>})}</Fragment>)}
        {!groups.length&&<EmptyState title={t('No matching providers')} text={t('Try another search, or add a provider to this network.')}/>}
      </div><div className="table-bottom"><span>{t('Showing {{shown}} of {{total}} providers',{shown:providers.length,total})}</span><span><i className="sync-dot"/> {t('Health data refreshes every 15 seconds')}</span></div>
    </section><div className="security-note"><ShieldCheck size={16}/><span><b>{t('Credential safety')}</b> — {t('Provider URL path and query values are masked in API responses. Keep access credentials in a secret manager for production.')}</span></div>
    {pendingReorder&&<div className="modal-backdrop confirm-backdrop" onMouseDown={event=>{if(event.target===event.currentTarget&&!confirmBusy)setPendingReorder(null)}}><div className="modal confirm-modal" role="alertdialog" aria-modal="true" aria-labelledby="rpc-reorder-title" aria-describedby="rpc-reorder-description"><div className="confirm-symbol reorder"><GripVertical size={20}/></div><button className="confirm-close icon-button" onClick={()=>setPendingReorder(null)} disabled={confirmBusy} aria-label={t('Close')}><X size={16}/></button><h2 id="rpc-reorder-title">{t('Confirm configuration change?')}</h2><p id="rpc-reorder-description">{t('Move {{name}} to priority {{priority}} for {{network}}?',{name:pendingReorder.providerName,priority:pendingReorder.priority,network:t(networkName(pendingReorder.networkCode))})}</p><div className="confirm-actions"><button className="button secondary" onClick={()=>setPendingReorder(null)} disabled={confirmBusy}>{t('Cancel')}</button><button className="button primary" onClick={()=>void confirmReorder()} disabled={confirmBusy}>{confirmBusy?t('Saving…'):t('Confirm changes')}</button></div></div></div>}
    {pendingRemoval&&<div className="modal-backdrop confirm-backdrop" onMouseDown={event=>{if(event.target===event.currentTarget&&!confirmBusy)setPendingRemoval(null)}}><div className="modal confirm-modal" role="alertdialog" aria-modal="true" aria-labelledby="provider-remove-title" aria-describedby="provider-remove-description"><div className="confirm-symbol danger"><Trash2 size={19}/></div><button className="confirm-close icon-button" onClick={()=>setPendingRemoval(null)} disabled={confirmBusy} aria-label={t('Close')}><X size={16}/></button><h2 id="provider-remove-title">{t('Remove provider?')}</h2><p id="provider-remove-description">{t('Remove {{name}} from this network?',{name:pendingRemoval.name})}</p><div className="confirm-detail"><NetworkIcon networkCode={pendingRemoval.networkCode} size={20}/><span><b>{pendingRemoval.name}</b><small>{t(networkName(pendingRemoval.networkCode))}</small></span></div><div className="confirm-actions"><button className="button secondary" onClick={()=>setPendingRemoval(null)} disabled={confirmBusy}>{t('Cancel')}</button><button className="button destructive" onClick={()=>void confirmRemoval()} disabled={confirmBusy}><Trash2 size={14}/>{confirmBusy?t('Removing…'):t('Remove provider')}</button></div></div></div>}
  </>;
}

function Settings({theme,onThemeChange,language,onLanguageChange,session,onReplaySetup}:{theme:Theme;onThemeChange:(theme:Theme)=>void;language:Language;onLanguageChange:(language:Language)=>void;session:Session;onReplaySetup:()=>void}) {
  const {t}=useI18n();
  return <div className="settings-grid">
    <section className="card settings-card">
      <div className="settings-section-icon">{theme==='dark'?<Moon size={17}/>:<Sun size={17}/>}</div>
      <div className="settings-copy"><h2>{t('Appearance')}</h2><p>{t('Choose how the control plane looks on this device.')}</p></div>
      <div className="theme-options" role="radiogroup" aria-label="Theme">
        <button type="button" role="radio" aria-checked={theme==='light'} className={`theme-option ${theme==='light'?'selected':''}`} onClick={()=>onThemeChange('light')}><span className="theme-preview light-preview"><i/><i/><i/></span><span><b>{t('Light')}</b><small>{t('Bright workspace')}</small></span><span className="theme-radio"/></button>
        <button type="button" role="radio" aria-checked={theme==='dark'} className={`theme-option ${theme==='dark'?'selected':''}`} onClick={()=>onThemeChange('dark')}><span className="theme-preview dark-preview"><i/><i/><i/></span><span><b>{t('Dark')}</b><small>{t('Low light workspace')}</small></span><span className="theme-radio"/></button>
      </div>
      <div className="language-setting"><label htmlFor="ui-language">{t('Language')}<small>{t('Choose the language used across the interface.')}</small></label><select id="ui-language" value={language} onChange={event=>onLanguageChange(event.target.value as Language)}><option value="en">{t('English')}</option><option value="tr">{t('Turkish')}</option></select></div>
    </section>
    <section className="card settings-card account-settings">
      <div className="settings-section-icon"><ShieldCheck size={17}/></div>
      <div className="settings-copy"><h2>{t('Account')}</h2><p>{t('Your current workspace identity and access level.')}</p></div>
      <div className="account-settings-row"><span>{t('Username')}</span><b>{session.username}</b></div>
      <div className="account-settings-row"><span>{t('Role')}</span><b>{t(session.role==='ROLE_ADMIN'?'Administrator':'View mode')}</b></div>
      <div className="account-settings-row"><span>{t('Session expires')}</span><b>{new Date(session.expiresAt).toLocaleString(language==='tr'?'tr-TR':'en-US')}</b></div>
      {session.role==='ROLE_ADMIN'&&(
        <div className="account-settings-row setup-replay-row">
          <span>{t('Activation guide')}</span>
          <button type="button" className="button secondary compact-button" onClick={onReplaySetup}>{t('Open checklist')}</button>
        </div>
      )}
    </section>
  </div>;
}

function Networks({providers,health,isAdmin}:{providers:Provider[];health:Map<number,ProviderHealth>;isAdmin:boolean}) {
  const {t,language}=useI18n();
  const [showAll,setShowAll]=useState(false);
  const available=Array.from(new Set([...networks,...providers.map(p=>p.networkCode)]));
  const visible=available.filter(code=>showAll||providers.some(p=>p.networkCode===code&&p.enabled));
  const activeCount=available.filter(code=>providers.some(p=>p.networkCode===code&&p.enabled)).length;
  return <><div className="networks-toolbar"><div><b>{t(showAll?'All supported networks':'Active networks')}</b><small>{showAll?t('{{count}} networks in catalog',{count:available.length}):t('{{count}} networks with enabled providers',{count:activeCount})}</small></div><label className="network-switch-label"><span>{t('Show all networks')}</span><button type="button" role="switch" aria-checked={showAll} className={`network-switch ${showAll?'on':''}`} onClick={()=>setShowAll(value=>!value)} aria-label={t('Show all networks')}><i/></button></label></div><div className="network-grid">{visible.map(code=>{const list=providers.filter(p=>p.networkCode===code);const samples=list.map(p=>health.get(p.id)).filter((h):h is ProviderHealth=>!!h);const heights=samples.map(h=>h.blockHeight).filter((v):v is number=>v!==null);const latency=samples.map(h=>h.latencyMs).filter((v):v is number=>v!==null);const state=!list.some(p=>p.enabled)?'DISABLED':samples.some(h=>h.status==='UNHEALTHY')?'UNHEALTHY':samples.some(h=>h.status==='DEGRADED')?'DEGRADED':samples.length?'HEALTHY':'CHECKING';return <article className="card network-detail" key={code}>
    <NetworkIcon networkCode={code} className="chain-icon large" size={39}/><div className="network-detail-title"><h2>{t(networkName(code))}</h2><small>{code}</small></div><span className={`status-pill ${state==='HEALTHY'?'active':state==='CHECKING'?'checking':state==='DEGRADED'?'warning':'inactive'}`}><i/>{t(state==='HEALTHY'?'Healthy':state==='CHECKING'?'Awaiting probes':state==='DISABLED'?'Disabled':state==='DEGRADED'?'Degraded':'Unhealthy')}</span>
    <div className="network-detail-stats"><div><small>{t('PROVIDERS')}</small><b>{list.length}</b></div><div><small>{t('HEALTHY')}</small><b>{samples.filter(h=>h.status==='HEALTHY').length}</b></div><div><small>{t('AVG LATENCY')}</small><b>{latency.length?`${Math.round(latency.reduce((a,b)=>a+b,0)/latency.length)} ms`:'—'}</b></div></div>
    <div className="network-head-card"><span>{t('Latest observed chain head')}</span><b>{heights.length?Math.max(...heights).toLocaleString(language==='tr'?'tr-TR':'en-US'):list.some(p=>p.enabled)?t('Waiting for first successful probe'):t('All endpoints disabled')}</b></div>
    <div className="network-provider-list">{list.length?list.map(p=>{const h=health.get(p.id);return <div key={p.id}><span className="provider-mini">{p.name.slice(0,1).toUpperCase()}</span>{p.name}<small>{h?.blockHeight?.toLocaleString(language==='tr'?'tr-TR':'en-US')??'—'} · {h?.latencyMs??'—'} ms</small><i className={h?.status==='HEALTHY'?'ok':h?.status==='DEGRADED'?'warn':'off'}/></div>}):<p>{t('No RPC endpoints connected to this network.')}</p>}</div>
    <div className="network-card-foot">{t('Routing access:')} <b>{t(isAdmin?'Administrator controls enabled':'View only')}</b></div>
  </article>})}{!visible.length&&<div className="card networks-empty"><Globe2 size={20}/><b>{t('No active networks')}</b><span>{t('Enable a provider to show its network here, or switch on “Show all networks”.')}</span></div>}</div></>;
}

function EmptyModule({title,description,icon,note}:{title:string;description:string;icon:ReactNode;note:string}){return <section className="card module-empty"><div className="empty-illustration">{icon}</div><span className="eyebrow">WORKSPACE MODULE</span><h2>{title}</h2><p>{description}</p><div className="module-note"><Sparkles size={15}/>{note}</div></section>}
function EmptyState({title,text}:{title:string;text:string}){return <div className="empty-state"><div><Command size={20}/></div><b>{title}</b><span>{text}</span></div>}
function networkName(code:string){return code.replace(/_/g,' ').replace(/ MAINNET| TESTNET/g,'').replace(/\b\w/g,c=>c.toUpperCase())}
function networkAccent(code:string){return code.startsWith('ETH')?'ethereum':code.startsWith('SOL')?'solana':code.startsWith('BASE')?'base':'other'}
function maskUrl(raw:string){try{const u=new URL(raw);return `${u.protocol}//${u.hostname}${u.pathname==='/'?'':u.pathname}${u.search?'?••••':''}`}catch{return raw}}
