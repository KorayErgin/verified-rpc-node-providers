import { useEffect, useMemo, useState } from 'react';
import { Check, Database, Save, ShieldCheck } from 'lucide-react';
import type { Provider } from '../../types/provider';
import type { BitcoinProviderObservation, BitcoinSyncPolicy, ProviderHealth } from '../../types/monitoring';
import { distinctOperatorCount, majorityThreshold } from '../../lib/providerControls';
import { syncStatusTone, validateUtxoSyncSelection } from '../../lib/syncControls';
import { useI18n } from '../../i18n';

export function BitcoinSyncPanel({policy,providers,health,observations,isAdmin,onSave}:{
  policy:BitcoinSyncPolicy|null; providers:Provider[]; health:Map<number,ProviderHealth>;
  observations:BitcoinProviderObservation[]; isAdmin:boolean;
  onSave:(policy:BitcoinSyncPolicy)=>Promise<void>;
}) {
  const {t}=useI18n();
  const [draft,setDraft]=useState<BitcoinSyncPolicy|null>(policy);
  const [saving,setSaving]=useState(false);
  const [localError,setLocalError]=useState('');
  useEffect(()=>setDraft(policy),[policy]);
  if(!draft) return <section className="card policy-card"><b>{t('Bitcoin verified RPC')}</b><p>{t('Sync state is loading.')}</p></section>;
  const bitcoinProviders=providers.filter(provider=>provider.networkCode===draft.networkCode);
  const selected=new Set(draft.providerIds);
  const configuredOperators=distinctOperatorCount(bitcoinProviders, draft.providerIds);
  const validationError=useMemo(
    ()=>validateUtxoSyncSelection(providers, draft.networkCode, draft.providerIds),
    [providers, draft.networkCode, draft.providerIds],
  );
  const configuredM=majorityThreshold(configuredOperators);
  const runtimeN=draft.activeProviderCount;
  const runtimeM=draft.requiredAgreement;
  const patch=(value:Partial<BitcoinSyncPolicy>)=>setDraft(current=>current?{...current,...value}:current);
  const toggle=(id:number)=>patch({providerIds:selected.has(id)?draft.providerIds.filter(value=>value!==id):[...draft.providerIds,id]});
  const save=async()=>{
    setLocalError('');
    if (validationError) { setLocalError(validationError); return; }
    setSaving(true);
    try{await onSave(draft);}finally{setSaving(false);}
  };
  const tone=syncStatusTone(draft.status);
  return <section className="card policy-card bitcoin-sync-panel">
    <div className="policy-header"><span className="policy-network-icon"><Database size={20}/></span><div className="policy-network-title"><h3>{draft.networkCode==='BITCOIN_MAINNET'?'Bitcoin Mainnet':draft.networkCode==='BITCOIN_TESTNET3'?'Bitcoin Testnet3':'Bitcoin Testnet4'} verified RPC</h3><small>/verified-rpc/{draft.networkCode}</small></div><span className={`status-pill ${tone}`}><i/>{draft.status}</span></div>
    <p className="strategy-description">{t('Configure at least three independent operators. Runtime uses strict majority (3→2/3, 2 healthy→2/2) plus local Bitcoin proof-of-work validation.')}</p>
    <div className="quorum-summary">
      <div><small>{t('INDEPENDENT OPERATORS')}</small><b>{configuredOperators}</b></div>
      <div><small>{t('CONFIGURED THRESHOLD')}</small><b>{configuredM} / {configuredOperators||draft.providerIds.length}</b></div>
      <div><small>{t('ACTIVE QUORUM')}</small><b className={runtimeN<2?'quorum-danger':''}>{runtimeM} / {runtimeN}</b></div>
      <div><small>{t('CAN ADVANCE')}</small><b className={runtimeN>=2?'quorum-ok':'quorum-danger'}>{runtimeN>=2?t('YES'):t('NO')}</b></div>
    </div>
    <label className={`failover-setting ${!isAdmin?'readonly':''}`}><span className={`check-box ${draft.enabled?'checked':''}`}>{draft.enabled&&<Check size={12}/>}</span><input type="checkbox" disabled={!isAdmin} checked={draft.enabled} onChange={event=>patch({enabled:event.target.checked})}/><span><b>{t('Enable verified header synchronization')}</b><small>{t('No unverified provider response is used as fallback.')}</small></span></label>
    <div className="bitcoin-sync-providers"><b>{t('Quorum providers (configure ≥3 independent operators)')}</b>{bitcoinProviders.length?bitcoinProviders.map(provider=>{const probe=health.get(provider.id);const state=!provider.enabled?'disabled':probe?.status?.toLowerCase()||'checking';return <label key={provider.id} className={selected.has(provider.id)?'selected':''}><input type="checkbox" disabled={!isAdmin} checked={selected.has(provider.id)} onChange={()=>toggle(provider.id)}/><span>{provider.name}<em>{provider.operatorKey||t('operator not configured')} · {provider.maxRps} RPS · {provider.rpcUrl}</em></span><small className={`node-health ${state}`}>{t(state)}</small></label>}):<p>{t('Add at least three Bitcoin RPC providers with distinct operatorKey values.')}</p>}</div>
    {(validationError||localError)&&<div className="quorum-warning">{localError||validationError}</div>}
    {draft.enabled&&runtimeN<2&&<div className="quorum-warning">{t('Fewer than two selected providers are currently healthy. The canonical checkpoint is stopped.')}</div>}
    {draft.enabled&&runtimeN===2&&<div className="quorum-warning">{t('Running degraded majority 2/2 while one configured provider is unhealthy.')}</div>}
    <div className="policy-limits">
      <label className="field-label">{t('Dynamic majority (M/N)')}<span className="input-with-unit"><input disabled value={`${runtimeM||configuredM}/${runtimeN||draft.providerIds.length}`}/><i>&gt;50%</i></span></label>
      <label className="field-label">{t('Poll interval')}<span className="input-with-unit"><input disabled={!isAdmin} type="number" min="1000" step="1000" value={draft.pollIntervalMs} onChange={event=>patch({pollIntervalMs:Number(event.target.value)})}/><i>ms</i></span></label>
      <label className="field-label">{t('Batch size')}<span className="input-with-unit"><input disabled={!isAdmin} type="number" min="1" max="2016" value={draft.batchSize} onChange={event=>patch({batchSize:Number(event.target.value)})}/><i>{t('headers')}</i></span></label>
      <label className="field-label">{t('Reorg lookback')}<span className="input-with-unit"><input disabled={!isAdmin} type="number" min="1" max="144" value={draft.reorgLookback} onChange={event=>patch({reorgLookback:Number(event.target.value)})}/><i>{t('blocks')}</i></span></label>
      <label className="field-label">{t('Stale timeout')}<span className="input-with-unit"><input disabled={!isAdmin} type="number" min={draft.pollIntervalMs} step="1000" value={draft.staleAfterMs} onChange={event=>patch({staleAfterMs:Number(event.target.value)})}/><i>ms</i></span></label>
    </div>
    <div className="network-head-card"><span>{t('Accepted canonical tip · work {{work}}',{work:draft.chainWork || '—'})}</span><b>{draft.tipHeight.toLocaleString()} · {(draft.tipHash||'').slice(0,18)}…</b></div>
    {draft.lastError&&<div className="notice error-notice"><span>{draft.lastError}</span></div>}
    <div className="observation-audit">
      <div className="observation-title"><b>{t('Provider verification audit')}</b><small>{t('Latest {{count}} observations',{count:Math.min(observations.length,20)})}</small></div>
      <div className="observation-row observation-head"><span>{t('HEIGHT')}</span><span>{t('PROVIDER')}</span><span>{t('PHASE')}</span><span>{t('VERDICT')}</span><span>{t('OBSERVED')}</span><span>{t('LATENCY')}</span><span>{t('TIME')}</span></div>
      {observations.slice(0,20).map((item,index)=><div className="observation-row" key={`${item.syncRunId}-${item.providerId}-${item.phase}-${index}`}><span>{item.blockHeight.toLocaleString()}</span><span>{item.providerName||`Provider ${item.providerId}`}</span><span>{item.phase==='BLOCK_HASH'?'hash':'header'}</span><span><i className={`audit-verdict ${item.verdict.toLowerCase()}`}>{item.verdict}</i></span><span className="audit-hash">{(item.observedHash||item.rawHeaderDigest||item.errorCode||'—').slice(0,16)}</span><span>{item.latencyMs} ms</span><span>{new Date(item.observedAt).toLocaleTimeString()}</span></div>)}
      {!observations.length&&<div className="observation-empty">{t('Provider observations will appear after the first synchronization cycle.')}</div>}
    </div>
    <div className="policy-footer"><span><ShieldCheck size={12}/>{draft.lastQuorumAt?t('Last quorum {{time}}',{time:new Date(draft.lastQuorumAt).toLocaleString()}):t('Waiting for first quorum')}</span>{isAdmin&&<button className="button primary compact-button" disabled={saving||!!validationError||JSON.stringify(draft)===JSON.stringify(policy)} onClick={()=>void save()}><Save size={13}/>{saving?t('Saving'):t('Save sync policy')}</button>}</div>
  </section>;
}
