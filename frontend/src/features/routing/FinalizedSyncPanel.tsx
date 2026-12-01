import { useEffect, useMemo, useState } from 'react';
import { Check, Database, Save, ShieldCheck } from 'lucide-react';
import type { Provider } from '../../types/provider';
import type { FinalizedProviderObservation, FinalizedSyncPolicy, ProviderHealth } from '../../types/monitoring';
import { distinctOperatorCount, majorityThreshold } from '../../lib/providerControls';
import { normalizeBootstrapHash, syncStatusTone, validateFinalizedSyncSelection } from '../../lib/syncControls';
import { useI18n } from '../../i18n';

export function FinalizedSyncPanel({policy,providers,health,observations,isAdmin,onSave}:{
  policy:FinalizedSyncPolicy; providers:Provider[]; health:Map<number,ProviderHealth>;
  observations:FinalizedProviderObservation[]; isAdmin:boolean;
  onSave:(policy:FinalizedSyncPolicy)=>Promise<void>;
}) {
  const {t}=useI18n();
  const [draft,setDraft]=useState(policy);
  const [saving,setSaving]=useState(false);
  const [localError,setLocalError]=useState('');
  useEffect(()=>setDraft(policy),[policy]);
  const chainProviders=providers.filter(provider=>provider.networkCode===draft.networkCode);
  const selected=new Set(draft.providerIds);
  const configuredOperators=distinctOperatorCount(chainProviders, draft.providerIds);
  const configuredM=majorityThreshold(configuredOperators);
  const validationError=useMemo(()=>validateFinalizedSyncSelection(
    providers, draft.networkCode, draft.providerIds, {
      enabled: draft.enabled,
      tipHeight: draft.tipHeight,
      bootstrapCheckpointHash: draft.bootstrapCheckpointHash,
    }), [providers, draft]);
  const patch=(value:Partial<FinalizedSyncPolicy>)=>setDraft(current=>({...current,...value}));
  const toggle=(id:number)=>patch({providerIds:selected.has(id)
    ?draft.providerIds.filter(value=>value!==id):[...draft.providerIds,id]});
  const save=async()=>{
    setLocalError('');
    if (validationError) { setLocalError(validationError); return; }
    setSaving(true);
    try {
      await onSave({
        ...draft,
        bootstrapCheckpointHash: normalizeBootstrapHash(draft.bootstrapCheckpointHash),
      });
    } finally { setSaving(false); }
  };
  const title=draft.networkCode.replace(/_/g,' ').replace(/\b\w/g,value=>value.toUpperCase());
  const tone=syncStatusTone(draft.status);
  return <section className="card policy-card bitcoin-sync-panel">
    <div className="policy-header"><span className="policy-network-icon"><Database size={20}/></span><div className="policy-network-title"><h3>{title} verified finalized RPC</h3><small>/verified-rpc/{draft.networkCode}</small></div><span className={`status-pill ${tone}`}><i/>{draft.status}</span></div>
    <p className="strategy-description">{t('Configure at least three independent operators. Runtime uses strict majority (3→2/3, 2 healthy→2/2). Checkpoint stops only when fewer than two healthy operators remain or majority cannot agree. Security model: {{model}}.',{model:draft.securityModel || 'INDEPENDENT_OPERATOR_MAJORITY_QUORUM'})}</p>
    <div className="quorum-summary">
      <div><small>{t('INDEPENDENT OPERATORS')}</small><b>{configuredOperators}</b></div>
      <div><small>{t('CONFIGURED THRESHOLD')}</small><b>{configuredM} / {configuredOperators}</b></div>
      <div><small>{t('ACTIVE QUORUM')}</small><b className={draft.activeProviderCount<2?'quorum-danger':''}>{draft.requiredAgreement} / {draft.activeProviderCount}</b></div>
      <div><small>{t('CAN ADVANCE')}</small><b className={draft.activeProviderCount>=2?'quorum-ok':'quorum-danger'}>{draft.activeProviderCount>=2?t('YES'):t('NO')}</b></div>
    </div>
    <label className={`failover-setting ${!isAdmin?'readonly':''}`}><span className={`check-box ${draft.enabled?'checked':''}`}>{draft.enabled&&<Check size={12}/>}</span><input type="checkbox" disabled={!isAdmin} checked={draft.enabled} onChange={event=>patch({enabled:event.target.checked})}/><span><b>{t('Enable finalized checkpoint synchronization')}</b><small>{t('No latest/confirmed/processed or single-provider fallback is allowed.')}</small></span></label>
    <label className="field-label bootstrap-field">{t('Bootstrap checkpoint hash')}
      <input
        disabled={!isAdmin}
        placeholder={t("Required before first enable when tip is empty")}
        value={draft.bootstrapCheckpointHash || ''}
        onChange={event=>patch({bootstrapCheckpointHash:event.target.value.trim() || null})}
      />
      <small>{t('Backend rejects enable on empty tip without bootstrapCheckpointHash.')}</small>
    </label>
    <div className="bitcoin-sync-providers"><b>{t('Quorum providers (configure ≥3 independent operators)')}</b>{chainProviders.length?chainProviders.map(provider=>{const probe=health.get(provider.id);const state=!provider.enabled?'disabled':probe?.status?.toLowerCase()||'checking';return <label key={provider.id} className={selected.has(provider.id)?'selected':''}><input type="checkbox" disabled={!isAdmin} checked={selected.has(provider.id)} onChange={()=>toggle(provider.id)}/><span>{provider.name}<em>{provider.operatorKey||t('operator not configured')} · {provider.maxRps} RPS · {provider.rpcUrl}</em></span><small className={`node-health ${state}`}>{t(state)}</small></label>}):<p>{t('Add providers from at least three independent operators for {{name}}.',{name:title})}</p>}</div>
    {(validationError||localError)&&<div className="quorum-warning">{localError||validationError}</div>}
    {draft.enabled&&draft.activeProviderCount<2&&<div className="quorum-warning">{t('Fewer than two independent selected operators are healthy. The verified checkpoint is stopped.')}</div>}
    {draft.enabled&&draft.activeProviderCount===2&&<div className="quorum-warning">{t('Running degraded majority 2/2 while one configured operator is unhealthy.')}</div>}
    <div className="policy-limits">
      <label className="field-label">{t('Dynamic majority (M/N)')}<span className="input-with-unit"><input disabled value={`${draft.requiredAgreement||configuredM}/${draft.activeProviderCount||configuredOperators}`}/><i>&gt;50%</i></span></label>
      <label className="field-label">{t('Poll interval')}<span className="input-with-unit"><input disabled={!isAdmin} type="number" min="1000" step="1000" value={draft.pollIntervalMs} onChange={event=>patch({pollIntervalMs:Number(event.target.value)})}/><i>ms</i></span></label>
      <label className="field-label">{t('Batch size')}<span className="input-with-unit"><input disabled={!isAdmin} type="number" min="1" max="5000" value={draft.batchSize} onChange={event=>patch({batchSize:Number(event.target.value)})}/><i>{draft.protocol==='SOLANA'?'slots':'blocks'}</i></span></label>
      <label className="field-label">{t('Stale timeout')}<span className="input-with-unit"><input disabled={!isAdmin} type="number" min={draft.pollIntervalMs} step="1000" value={draft.staleAfterMs} onChange={event=>patch({staleAfterMs:Number(event.target.value)})}/><i>ms</i></span></label>
    </div>
    <div className="network-head-card"><span>{t('Accepted finalized checkpoint · cursor {{cursor}}',{cursor:draft.cursorHeight < 0 ? '—' : draft.cursorHeight.toLocaleString()})}</span><b>{draft.tipHeight<0?t('Waiting for quorum'):`${draft.tipHeight.toLocaleString()} · ${(draft.tipHash||'').slice(0,18)}…`}</b></div>
    {draft.lastError&&<div className="notice error-notice"><span>{draft.lastError}</span></div>}
    <div className="observation-audit">
      <div className="observation-title"><b>{t('Provider finalized audit')}</b><small>{t('Latest {{count}} observations',{count:Math.min(observations.length,20)})}</small></div>
      <div className="observation-row observation-head"><span>{t('HEIGHT')}</span><span>{t('PROVIDER')}</span><span>{t('PHASE')}</span><span>{t('VERDICT')}</span><span>{t('OBSERVED')}</span><span>{t('LATENCY')}</span><span>{t('TIME')}</span></div>
      {observations.slice(0,20).map((item,index)=><div className="observation-row" key={`${item.syncRunId}-${item.providerId}-${item.phase}-${index}`}><span>{item.checkpointHeight?.toLocaleString()||'—'}</span><span>{item.providerName||`Provider ${item.providerId}`}</span><span>{item.phase==='FINALIZED_HEAD'?'head':'checkpoint'}</span><span><i className={`audit-verdict ${item.verdict.toLowerCase()}`}>{item.verdict}</i></span><span className="audit-hash">{(item.observedHash||item.metadataDigest||item.errorCode||'—').slice(0,16)}</span><span>{item.latencyMs} ms</span><span>{new Date(item.observedAt).toLocaleTimeString()}</span></div>)}
      {!observations.length&&<div className="observation-empty">{t('Provider observations will appear after the first synchronization cycle.')}</div>}
    </div>
    <div className="policy-footer"><span><ShieldCheck size={12}/>{draft.lastQuorumAt?t('Last quorum {{time}}',{time:new Date(draft.lastQuorumAt).toLocaleString()}):t('Waiting for first quorum')}</span>{isAdmin&&<button className="button primary compact-button" disabled={saving||!!validationError||JSON.stringify(draft)===JSON.stringify(policy)} onClick={()=>void save()}><Save size={13}/>{saving?t('Saving'):t('Save sync policy')}</button>}</div>
  </section>;
}
