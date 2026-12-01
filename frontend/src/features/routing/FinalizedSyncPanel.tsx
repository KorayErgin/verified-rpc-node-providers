import { useEffect, useState } from 'react';
import { Check, Database, Save, ShieldCheck } from 'lucide-react';
import type { Provider } from '../../types/provider';
import type { FinalizedProviderObservation, FinalizedSyncPolicy, ProviderHealth } from '../../types/monitoring';

export function FinalizedSyncPanel({policy,providers,health,observations,isAdmin,onSave}:{
  policy:FinalizedSyncPolicy; providers:Provider[]; health:Map<number,ProviderHealth>;
  observations:FinalizedProviderObservation[]; isAdmin:boolean;
  onSave:(policy:FinalizedSyncPolicy)=>Promise<void>;
}) {
  const [draft,setDraft]=useState(policy);
  const [saving,setSaving]=useState(false);
  useEffect(()=>setDraft(policy),[policy]);
  const chainProviders=providers.filter(provider=>provider.networkCode===draft.networkCode);
  const selected=new Set(draft.providerIds);
  const configuredOperators=new Set(chainProviders.filter(provider=>selected.has(provider.id)).map(provider=>provider.operatorKey).filter(Boolean)).size;
  const configuredM=configuredOperators?Math.max(2,Math.floor(configuredOperators/2)+1):0;
  const patch=(value:Partial<FinalizedSyncPolicy>)=>setDraft(current=>({...current,...value}));
  const toggle=(id:number)=>patch({providerIds:selected.has(id)
    ?draft.providerIds.filter(value=>value!==id):[...draft.providerIds,id]});
  const save=async()=>{setSaving(true);try{await onSave(draft);}finally{setSaving(false);}};
  const title=draft.networkCode.replace(/_/g,' ').replace(/\b\w/g,value=>value.toUpperCase());
  return <section className="card policy-card bitcoin-sync-panel">
    <div className="policy-header"><span className="policy-network-icon"><Database size={20}/></span><div className="policy-network-title"><h3>{title} verified finalized RPC</h3><small>/verified-rpc/{draft.networkCode}</small></div><span className={`status-pill ${draft.status==='SYNCED'?'active':draft.status==='DEGRADED'?'inactive':'checking'}`}><i/>{draft.status}</span></div>
    <p className="strategy-description">Configure at least three independent operators. Runtime uses strict majority (3→2/3, 2 healthy→2/2). Checkpoint stops only when fewer than two healthy operators remain or majority cannot agree.</p>
    <div className="quorum-summary">
      <div><small>INDEPENDENT OPERATORS</small><b>{configuredOperators}</b></div>
      <div><small>CONFIGURED THRESHOLD</small><b>{configuredM} / {configuredOperators}</b></div>
      <div><small>ACTIVE QUORUM</small><b className={draft.activeProviderCount<2?'quorum-danger':''}>{draft.requiredAgreement} / {draft.activeProviderCount}</b></div>
      <div><small>CAN ADVANCE</small><b className={draft.activeProviderCount>=2?'quorum-ok':'quorum-danger'}>{draft.activeProviderCount>=2?'YES':'NO'}</b></div>
    </div>
    <label className={`failover-setting ${!isAdmin?'readonly':''}`}><span className={`check-box ${draft.enabled?'checked':''}`}>{draft.enabled&&<Check size={12}/>}</span><input type="checkbox" disabled={!isAdmin} checked={draft.enabled} onChange={event=>patch({enabled:event.target.checked})}/><span><b>Enable finalized checkpoint synchronization</b><small>No latest/confirmed/processed or single-provider fallback is allowed.</small></span></label>
    <div className="bitcoin-sync-providers"><b>Quorum providers (configure ≥3 independent operators)</b>{chainProviders.length?chainProviders.map(provider=>{const probe=health.get(provider.id);const state=!provider.enabled?'disabled':probe?.status?.toLowerCase()||'checking';return <label key={provider.id} className={selected.has(provider.id)?'selected':''}><input type="checkbox" disabled={!isAdmin} checked={selected.has(provider.id)} onChange={()=>toggle(provider.id)}/><span>{provider.name}<em>{provider.operatorKey||'operator not configured'} · {provider.maxRps} RPS · {provider.rpcUrl}</em></span><small className={`node-health ${state}`}>{state}</small></label>}):<p>Add providers from at least three independent operators for {title}.</p>}</div>
    {configuredOperators<3&&<div className="quorum-warning">Select providers from at least three different operators to save policy. Multiple endpoints from one operator count as one vote.</div>}
    {draft.enabled&&draft.activeProviderCount<2&&<div className="quorum-warning">Fewer than two independent selected operators are healthy. The verified checkpoint is stopped.</div>}
    {draft.enabled&&draft.activeProviderCount===2&&<div className="quorum-warning">Running degraded majority 2/2 while one configured operator is unhealthy.</div>}
    <div className="policy-limits">
      <label className="field-label">Dynamic majority (M/N)<span className="input-with-unit"><input disabled value={`${draft.requiredAgreement||configuredM}/${draft.activeProviderCount||configuredOperators}`}/><i>&gt;50%</i></span></label>
      <label className="field-label">Poll interval<span className="input-with-unit"><input disabled={!isAdmin} type="number" min="1000" step="1000" value={draft.pollIntervalMs} onChange={event=>patch({pollIntervalMs:Number(event.target.value)})}/><i>ms</i></span></label>
      <label className="field-label">Batch size<span className="input-with-unit"><input disabled={!isAdmin} type="number" min="1" max="5000" value={draft.batchSize} onChange={event=>patch({batchSize:Number(event.target.value)})}/><i>{draft.protocol==='SOLANA'?'slots':'blocks'}</i></span></label>
      <label className="field-label">Stale timeout<span className="input-with-unit"><input disabled={!isAdmin} type="number" min={draft.pollIntervalMs} step="1000" value={draft.staleAfterMs} onChange={event=>patch({staleAfterMs:Number(event.target.value)})}/><i>ms</i></span></label>
    </div>
    <div className="network-head-card"><span>Accepted finalized checkpoint</span><b>{draft.tipHeight<0?'Waiting for quorum':`${draft.tipHeight.toLocaleString()} · ${(draft.tipHash||'').slice(0,16)}…`}</b></div>
    {draft.lastError&&<div className="notice error-notice"><span>{draft.lastError}</span></div>}
    <div className="observation-audit">
      <div className="observation-title"><b>Provider finalized audit</b><small>Latest {Math.min(observations.length,20)} observations</small></div>
      <div className="observation-row observation-head"><span>HEIGHT</span><span>PROVIDER</span><span>PHASE</span><span>VERDICT</span><span>OBSERVED</span><span>LATENCY</span><span>TIME</span></div>
      {observations.slice(0,20).map((item,index)=><div className="observation-row" key={`${item.syncRunId}-${item.providerId}-${item.phase}-${index}`}><span>{item.checkpointHeight?.toLocaleString()||'—'}</span><span>{item.providerName||`Provider ${item.providerId}`}</span><span>{item.phase==='FINALIZED_HEAD'?'head':'checkpoint'}</span><span><i className={`audit-verdict ${item.verdict.toLowerCase()}`}>{item.verdict}</i></span><span className="audit-hash">{(item.observedHash||item.metadataDigest||item.errorCode||'—').slice(0,16)}</span><span>{item.latencyMs} ms</span><span>{new Date(item.observedAt).toLocaleTimeString()}</span></div>)}
      {!observations.length&&<div className="observation-empty">Provider observations will appear after the first synchronization cycle.</div>}
    </div>
    <div className="policy-footer"><span><ShieldCheck size={12}/>{draft.lastQuorumAt?` Last quorum ${new Date(draft.lastQuorumAt).toLocaleString()}`:' Waiting for first quorum'}</span>{isAdmin&&<button className="button primary compact-button" disabled={saving||configuredOperators<3||JSON.stringify(draft)===JSON.stringify(policy)} onClick={()=>void save()}><Save size={13}/>{saving?'Saving':'Save sync policy'}</button>}</div>
  </section>;
}
