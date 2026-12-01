import { useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { AlertTriangle, CheckCircle2, FileSearch, ShieldAlert } from 'lucide-react';
import type { OperationalEvent } from '../../types/monitoring';

export function OperationsPage({events}:{events:OperationalEvent[]}) {
  const [severity,setSeverity]=useState('ALL');
  const [query,setQuery]=useState('');
  const filtered=useMemo(()=>events.filter(event=>
    (severity==='ALL'||event.severity===severity)&&
    `${event.eventType} ${event.outcome} ${event.networkCode||''} ${event.providerName||''} ${event.errorCode||''}`
      .toLowerCase().includes(query.toLowerCase())),[events,severity,query]);
  const warnings=events.filter(event=>event.severity==='WARNING').length;
  const errors=events.filter(event=>event.severity==='ERROR').length;
  const mismatches=events.filter(event=>event.outcome==='MISMATCH'||event.outcome==='DISAGREEMENT').length;
  return <div className="operations-page">
    <section className="metric-grid compact">
      <AuditMetric title="Recorded events" value={events.length} icon={<FileSearch size={17}/>} accent="blue"/>
      <AuditMetric title="Warnings" value={warnings} icon={<AlertTriangle size={17}/>} accent="amber"/>
      <AuditMetric title="Errors" value={errors} icon={<ShieldAlert size={17}/>} accent="red"/>
      <AuditMetric title="Disagreements" value={mismatches} icon={<CheckCircle2 size={17}/>} accent="purple"/>
    </section>
    <section className="card operations-card">
      <div className="operations-toolbar"><div><h2>Operational audit events</h2><p>Safe metadata only — payloads, credentials, URLs and tokens are never displayed.</p></div><div><input value={query} onChange={event=>setQuery(event.target.value)} placeholder="Search events"/><select value={severity} onChange={event=>setSeverity(event.target.value)}><option value="ALL">All severities</option><option value="INFO">Info</option><option value="WARNING">Warning</option><option value="ERROR">Error</option></select></div></div>
      <div className="operations-table">
        <div className="operation-row operation-head"><span>TIME</span><span>EVENT</span><span>NETWORK</span><span>PROVIDER</span><span>OUTCOME</span><span>HEIGHT</span><span>LATENCY</span><span>ERROR</span></div>
        {filtered.map(event=><div className="operation-row" key={event.eventId}><span>{new Date(event.occurredAt).toLocaleString()}</span><span><b>{event.eventType.replace(/_/g,' ')}</b><small>{event.category}</small></span><span>{event.networkCode||'—'}</span><span>{event.providerName||event.providerId||'—'}</span><span><i className={`audit-verdict ${event.outcome.toLowerCase()}`}>{event.outcome}</i></span><span>{event.blockHeight?.toLocaleString()||'—'}</span><span>{event.latencyMs===null?'—':`${event.latencyMs} ms`}</span><span>{event.errorCode||'—'}</span></div>)}
        {!filtered.length&&<div className="operation-empty">No operational events match the current filters.</div>}
      </div>
    </section>
  </div>;
}

function AuditMetric({title,value,icon,accent}:{title:string;value:number;icon:ReactNode;accent:string}) {
  return <div className="metric-card"><div className="metric-top"><span>{title}</span><i className={`metric-icon ${accent}`}>{icon}</i></div><div className="metric-value">{value}</div><div className="metric-delta"><span className="delta-dot"/>Retained operational metadata</div></div>;
}
