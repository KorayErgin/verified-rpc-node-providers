import { useEffect, useState } from 'react';
import { ArrowRight, Check, CircleHelp, Clock3, RotateCw, Save, ShieldCheck, SlidersHorizontal, Zap } from 'lucide-react';
import type { BitcoinProviderObservation, BitcoinSyncPolicy, FinalizedProviderObservation, FinalizedSyncPolicy, ProviderHealth, RoutingPolicy } from '../../types/monitoring';
import type { Provider } from '../../types/provider';
import { useI18n } from '../../i18n';
import { NetworkIcon } from '../../components/NetworkIcon';
import { BitcoinSyncPanel } from './BitcoinSyncPanel';
import { FinalizedSyncPanel } from './FinalizedSyncPanel';
import { VerifiedRpcConsole } from './VerifiedRpcConsole';

const strategies = [
  { id:'PRIORITY', name:'Priority order', description:'Use the first healthy provider in configured primary, secondary, and tertiary order.' },
];

export function RoutingPage({policies,health,providers,bitcoinSyncs,bitcoinObservations,finalizedSyncs,finalizedObservations,isAdmin,onSave,onSaveBitcoinSync,onSaveFinalizedSync}:{policies:RoutingPolicy[];health:Map<number,ProviderHealth>;providers:Provider[];bitcoinSyncs:BitcoinSyncPolicy[];bitcoinObservations:BitcoinProviderObservation[];finalizedSyncs:FinalizedSyncPolicy[];finalizedObservations:FinalizedProviderObservation[];isAdmin:boolean;onSave:(policy:RoutingPolicy)=>Promise<void>;onSaveBitcoinSync:(policy:BitcoinSyncPolicy)=>Promise<void>;onSaveFinalizedSync:(policy:FinalizedSyncPolicy)=>Promise<void>}) {
  const {t,language}=useI18n();
  const [drafts,setDrafts]=useState<Record<string,RoutingPolicy>>({}); const [saving,setSaving]=useState('');
  const [pendingSave,setPendingSave]=useState<RoutingPolicy|null>(null);
  useEffect(()=>{if(!pendingSave)return;const onKey=(event:KeyboardEvent)=>{if(event.key==='Escape'&&!saving)setPendingSave(null);};window.addEventListener('keydown',onKey);return()=>window.removeEventListener('keydown',onKey);},[pendingSave,saving]);
  useEffect(()=>setDrafts(Object.fromEntries(policies.map(p=>[p.networkCode,{...p}]))),[policies]);
  const update=(network:string,patch:Partial<RoutingPolicy>)=>setDrafts(old=>({...old,[network]:{...old[network],...patch}}));
  const measured=[...health.values()]; const healthy=measured.filter(item=>item.status==='HEALTHY').length;
  async function save(policy:RoutingPolicy){setSaving(policy.networkCode);await onSave(policy);setSaving('');setPendingSave(null);}
  return <div className="routing-page">
    <section className="metric-grid compact">
      <div className="metric-card"><div className="metric-top"><span>{t('Routing policies')}</span><i className="metric-icon purple"><SlidersHorizontal size={17}/></i></div><div className="metric-value">{policies.length}</div><div className="metric-delta"><span className="delta-dot"/>{t('One policy per configured network')}</div></div>
      <div className="metric-card"><div className="metric-top"><span>{t('Healthy providers')}</span><i className="metric-icon green"><ShieldCheck size={17}/></i></div><div className="metric-value">{healthy}<small className="metric-total"> / {measured.length}</small></div><div className="metric-delta"><span className="delta-dot"/>{t('Based on latest RPC probes')}</div></div>
      <div className="metric-card"><div className="metric-top"><span>{t('Failover')}</span><i className="metric-icon blue"><RotateCw size={17}/></i></div><div className="metric-value">{policies.filter(p=>p.failoverEnabled).length}<small className="metric-total"> / {policies.length}</small></div><div className="metric-delta"><span className="delta-dot"/>{t('Policies with fallback enabled')}</div></div>
      <div className="metric-card"><div className="metric-top"><span>{t('Selection model')}</span><i className="metric-icon amber"><Zap size={17}/></i></div><div className="metric-value text-metric">{t('Adaptive')}</div><div className="metric-delta"><span className="delta-dot"/>{t('Health-aware provider selection')}</div></div>
    </section>
    <div className="section-title"><div><h2>{t('Verified Bitcoin RPC')}</h2><p>{t('Configure continuous N-provider, M-of-N header verification.')}</p></div></div>
    {bitcoinSyncs.map(sync=><BitcoinSyncPanel key={sync.networkCode} policy={sync} providers={providers} health={health} observations={bitcoinObservations.filter(item=>item.networkCode===sync.networkCode)} isAdmin={isAdmin} onSave={onSaveBitcoinSync}/>)}
    <div className="section-title"><div><h2>{t('Verified finalized RPC')}</h2><p>{t('Configure strict-majority finalized checkpoints for Ethereum and Solana.')}</p></div></div>
    {finalizedSyncs.map(sync=><FinalizedSyncPanel key={sync.networkCode} policy={sync} providers={providers} health={health} observations={finalizedObservations.filter(item=>item.networkCode===sync.networkCode)} isAdmin={isAdmin} onSave={onSaveFinalizedSync}/>)}
    <div className="section-title"><div><h2>{t('Verified RPC console')}</h2><p>{t('Probe tip-pinned /verified-rpc with a SERVICE verify-scoped JWT.')}</p></div></div>
    <VerifiedRpcConsole />
    <div className="section-title"><div><h2>{t('Network routing policies')}</h2><p>{t('Choose how the gateway ranks providers and handles fallback.')}</p></div><span className="policy-hint"><CircleHelp size={13}/> {t('Changes take effect immediately')}</span></div>
    {!policies.length&&<div className="card empty-state-box"><SlidersHorizontal size={20}/><b>{t('No networks configured')}</b><span>{t('Add a provider to create a routing policy.')}</span></div>}
    <div className="policy-grid">{policies.map(policy=>{const draft=drafts[policy.networkCode]||policy;const options=health.size;const checked=[...health.values()].filter(h=>h.networkCode===policy.networkCode);return <article className="card policy-card" key={policy.networkCode}>
      <div className="policy-header"><NetworkIcon networkCode={policy.networkCode} className="policy-network-icon" size={32}/><div className="policy-network-title"><h3>{t(formatNetwork(policy.networkCode))}</h3><small>{policy.networkCode}</small></div><span className="policy-provider-count">{t('{{count}} probes',{count:checked.length})}</span></div>
      <label className="field-label">{t('Provider selection strategy')}<select disabled={!isAdmin} value={draft.strategy} onChange={e=>update(policy.networkCode,{strategy:e.target.value})}>{strategies.map(s=><option key={s.id} value={s.id}>{t(s.name)}</option>)}</select></label>
      <p className="strategy-description">{t(strategies.find(s=>s.id===draft.strategy)?.description||'')}</p>
      <div className="policy-limits"><label className="field-label">{t('Max latency')} <span className="input-with-unit"><input disabled={!isAdmin} type="number" min="100" max="30000" step="100" value={draft.maxLatencyMs} onChange={e=>update(policy.networkCode,{maxLatencyMs:Number(e.target.value)})}/><i>ms</i></span></label><label className="field-label">{t('Max block lag')} <span className="input-with-unit"><input disabled={!isAdmin} type="number" min="0" max="1000" value={draft.maxBlockLag} onChange={e=>update(policy.networkCode,{maxBlockLag:Number(e.target.value)})}/><i>{t('blocks')}</i></span></label><label className="field-label">{t('Minimum healthy providers')} <span className="input-with-unit"><input disabled={!isAdmin} type="number" min="2" max="10" value={draft.minimumHealthyProviders} onChange={e=>update(policy.networkCode,{minimumHealthyProviders:Number(e.target.value)})}/><i>{t('nodes')}</i></span></label></div>
      <label className={`failover-setting ${!isAdmin?'readonly':''}`}><span className={`check-box ${draft.failoverEnabled?'checked':''}`}>{draft.failoverEnabled&&<Check size={12}/>}</span><input type="checkbox" disabled={!isAdmin} checked={draft.failoverEnabled} onChange={e=>update(policy.networkCode,{failoverEnabled:e.target.checked})}/><span><b>{t('Automatic read failover')}</b><small>{t('Retry the next eligible provider after a read request fails. State-changing RPC requests are never replayed.')}</small></span></label>
      <div className="policy-footer"><span><Clock3 size={12}/>{policy.updatedAt?t('Updated {{date}}',{date:new Date(policy.updatedAt).toLocaleString(language==='tr'?'tr-TR':'en-US')}):t('Default policy')}</span>{isAdmin&&<button className="button primary compact-button" disabled={saving===policy.networkCode||JSON.stringify(draft)===JSON.stringify(policy)} onClick={()=>setPendingSave({...draft})}><Save size={13}/>{saving===policy.networkCode?t('Saving'):t('Save policy')}</button>}</div>
      <div className="strategy-flow"><span>{t('Request')}</span><ArrowRight size={13}/><b>{t(strategies.find(s=>s.id===draft.strategy)?.name||'')}</b><ArrowRight size={13}/><span>{t('Selected provider')}</span></div>
    </article>})}</div>
    {!isAdmin&&<div className="security-note"><ShieldCheck size={16}/><span>{t('View mode is read-only. Contact a workspace administrator to change routing policies.')}</span></div>}
    {pendingSave&&<div className="modal-backdrop confirm-backdrop" onMouseDown={event=>{if(event.target===event.currentTarget&&!saving)setPendingSave(null)}}><div className="modal confirm-modal" role="alertdialog" aria-modal="true" aria-labelledby="policy-confirm-title" aria-describedby="policy-confirm-description"><div className="confirm-symbol reorder"><Save size={18}/></div><button className="confirm-close icon-button" onClick={()=>setPendingSave(null)} disabled={!!saving} aria-label={t('Close')}><span aria-hidden="true">×</span></button><h2 id="policy-confirm-title">{t('Confirm configuration change?')}</h2><p id="policy-confirm-description">{t('Save routing policy changes for {{network}}?',{network:t(formatNetwork(pendingSave.networkCode))})}</p><div className="confirm-actions"><button className="button secondary" onClick={()=>setPendingSave(null)} disabled={!!saving}>{t('Cancel')}</button><button className="button primary" onClick={()=>void save(pendingSave)} disabled={!!saving}>{saving?t('Saving…'):t('Confirm changes')}</button></div></div></div>}
  </div>;
}
function formatNetwork(code:string){return code.replace(/_/g,' ').replace(/ MAINNET| TESTNET/g,'').replace(/\b\w/g,c=>c.toUpperCase())}
