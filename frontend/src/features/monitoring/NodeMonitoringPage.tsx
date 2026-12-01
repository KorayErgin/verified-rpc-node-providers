import { Activity, Clock3, Radio, Server } from 'lucide-react';
import type { ReactNode } from 'react';
import { NetworkIcon } from '../../components/NetworkIcon';
import type { Provider } from '../../types/provider';
import type { BitcoinProviderObservation, BitcoinSyncPolicy, FinalizedProviderObservation, FinalizedSyncPolicy, ProviderHealth } from '../../types/monitoring';

export function NodeMonitoringPage({providers,health,bitcoinSyncs,finalizedSyncs,observations,finalizedObservations}:{
  providers:Provider[]; health:Map<number,ProviderHealth>; bitcoinSyncs:BitcoinSyncPolicy[];
  finalizedSyncs:FinalizedSyncPolicy[]; observations:BitcoinProviderObservation[];
  finalizedObservations:FinalizedProviderObservation[];
}) {
  const enabled=providers.filter(provider=>provider.enabled);
  const healthy=enabled.filter(provider=>health.get(provider.id)?.status==='HEALTHY').length;
  const degraded=enabled.filter(provider=>['DEGRADED','UNHEALTHY','MISCONFIGURED'].includes(health.get(provider.id)?.status||'')).length;
  const quorumIds=new Set([...bitcoinSyncs,...finalizedSyncs].flatMap(sync=>sync.providerIds));
  const latestByProvider=new Map<number,BitcoinProviderObservation|FinalizedProviderObservation>();
  observations.forEach(item=>{if(!latestByProvider.has(item.providerId))latestByProvider.set(item.providerId,item)});
  finalizedObservations.forEach(item=>{const current=latestByProvider.get(item.providerId);if(!current||Date.parse(item.observedAt)>Date.parse(current.observedAt))latestByProvider.set(item.providerId,item)});
  return <div className="node-monitoring-page">
    <section className="metric-grid compact">
      <NodeMetric title="Configured nodes" value={providers.length} icon={<Server size={17}/>} accent="blue"/>
      <NodeMetric title="Healthy nodes" value={healthy} icon={<Activity size={17}/>} accent="green"/>
      <NodeMetric title="Degraded / failed" value={degraded} icon={<Radio size={17}/>} accent="red"/>
      <NodeMetric title="Verified quorum nodes" value={quorumIds.size} icon={<Clock3 size={17}/>} accent="purple"/>
    </section>
    <section className="card node-monitor-card">
      <div className="node-monitor-heading"><div><h2>RPC node monitoring</h2><p>Health probes, chain position and latest verification outcome.</p></div><span>Refreshes every 15 seconds</span></div>
      <div className="node-monitor-table">
        <div className="node-monitor-row node-monitor-head"><span>NODE</span><span>NETWORK</span><span>STATUS</span><span>HEIGHT</span><span>LAG</span><span>LATENCY</span><span>QUORUM</span><span>LAST AUDIT</span><span>CHECKED</span></div>
        {providers.map(provider=>{const sample=health.get(provider.id);const audit=latestByProvider.get(provider.id);const status=!provider.enabled?'DISABLED':sample?.status||'CHECKING';return <div className="node-monitor-row" key={provider.id}>
          <span className="monitored-node"><NetworkIcon networkCode={provider.networkCode} size={25}/><span><b>{provider.name}</b><small>{provider.rpcUrl} · {provider.maxRps} RPS{provider.rateLimitedUntil&&Date.parse(provider.rateLimitedUntil)>Date.now()?` · cooldown until ${new Date(provider.rateLimitedUntil).toLocaleTimeString()}`:''}</small></span></span>
          <span>{provider.networkCode}</span>
          <span><i className={`node-state ${status.toLowerCase()}`}>{status}</i></span>
          <span>{sample?.blockHeight?.toLocaleString()||'—'}</span>
          <span>{sample?.blockLag===null||sample?.blockLag===undefined?'—':`${sample.blockLag} blocks`}</span>
          <span>{sample?.latencyMs===null||sample?.latencyMs===undefined?'—':`${sample.latencyMs} ms`}</span>
          <span>{quorumIds.has(provider.id)?<i className="quorum-member">SELECTED</i>:'—'}</span>
          <span>{audit?<i className={`audit-verdict ${audit.verdict.toLowerCase()}`}>{audit.verdict}</i>:'—'}</span>
          <span>{sample?.checkedAt?new Date(sample.checkedAt).toLocaleTimeString():'—'}</span>
        </div>})}
        {!providers.length&&<div className="operation-empty">No RPC nodes are configured.</div>}
      </div>
    </section>
  </div>;
}

function NodeMetric({title,value,icon,accent}:{title:string;value:number;icon:ReactNode;accent:string}) {
  return <div className="metric-card"><div className="metric-top"><span>{title}</span><i className={`metric-icon ${accent}`}>{icon}</i></div><div className="metric-value">{value}</div><div className="metric-delta"><span className="delta-dot"/>Live control-plane state</div></div>;
}
