import { useMemo, useState } from 'react';
import { AlertCircle, Bell, CheckCircle2, Clock3, Filter, ShieldAlert, ShieldCheck } from 'lucide-react';
import type { Alert } from '../../types/monitoring';
import { useI18n } from '../../i18n';

export function AlertsPage({alerts}:{alerts:Alert[]}) {
  const {t,language}=useI18n();
  const [filter,setFilter]=useState<'ALL'|'ACTIVE'|'RESOLVED'>('ALL');
  const active=alerts.filter(alert=>alert.status==='ACTIVE').length;
  const critical=alerts.filter(alert=>alert.status==='ACTIVE'&&alert.severity==='CRITICAL').length;
  const visible=useMemo(()=>filter==='ALL'?alerts:alerts.filter(alert=>alert.status===filter),[alerts,filter]);
  return <div className="alerts-page">
    <section className="metric-grid compact">
      <div className="metric-card"><div className="metric-top"><span>{t('Active alerts')}</span><i className="metric-icon amber"><Bell size={17}/></i></div><div className="metric-value">{active}</div><div className="metric-delta"><span className="delta-dot"/>{t('Open provider health incidents')}</div></div>
      <div className="metric-card"><div className="metric-top"><span>{t('Critical')}</span><i className="metric-icon red"><ShieldAlert size={17}/></i></div><div className="metric-value">{critical}</div><div className="metric-delta"><span className="delta-dot"/>{t('Providers currently unreachable')}</div></div>
      <div className="metric-card"><div className="metric-top"><span>{t('Resolved')}</span><i className="metric-icon green"><CheckCircle2 size={17}/></i></div><div className="metric-value">{alerts.filter(alert=>alert.status==='RESOLVED').length}</div><div className="metric-delta"><span className="delta-dot"/>{t('Recovered provider incidents')}</div></div>
      <div className="metric-card"><div className="metric-top"><span>{t('Alert sources')}</span><i className="metric-icon blue"><ShieldCheck size={17}/></i></div><div className="metric-value text-metric">{t('RPC and P2P')}</div><div className="metric-delta"><span className="delta-dot"/>{t('Generated from live gateway health checks')}</div></div>
    </section>
    <section className="card alerts-card"><div className="alerts-toolbar"><div><h2>{t('Gateway alerts')}</h2><p>{t('Alerts open automatically when an RPC endpoint or P2P node becomes unhealthy and resolve when it recovers.')}</p></div><label className="filter-select"><Filter size={13}/><select value={filter} onChange={e=>setFilter(e.target.value as typeof filter)}><option value="ALL">{t('All alerts')}</option><option value="ACTIVE">{t('Active')}</option><option value="RESOLVED">{t('Resolved')}</option></select></label></div>
      {visible.length?<div className="alert-list">{visible.map(alert=><article className={`alert-row ${alert.status==='ACTIVE'?'open':''}`} key={alert.id}><div className={`alert-severity ${alert.severity==='CRITICAL'?'critical':'warning'}`}>{alert.severity==='CRITICAL'?<AlertCircle size={17}/>:<ShieldAlert size={17}/>}</div><div className="alert-main"><div className="alert-title"><b>{alert.providerName}</b><span className="severity-tag warning">{t(alert.sourceType||'RPC')}</span><span className={`severity-tag ${alert.severity.toLowerCase()}`}>{t(alert.severity==='CRITICAL'?'Critical':'Warning')}</span><span className={`alert-state ${alert.status.toLowerCase()}`}>{t(alert.status==='ACTIVE'?'Active':'Resolved')}</span></div><p>{t(alert.message)}</p><div className="alert-meta"><span>{t(alert.networkCode.replace('_MAINNET',''))}</span><span><Clock3 size={11}/> {t('First seen')} {new Date(alert.createdAt).toLocaleString(language==='tr'?'tr-TR':'en-US')}</span>{alert.status==='ACTIVE'&&<span><Clock3 size={11}/> {t('Last seen')} {new Date(alert.lastSeenAt).toLocaleString(language==='tr'?'tr-TR':'en-US')}</span>}{alert.resolvedAt&&<span><CheckCircle2 size={11}/> {t('Resolved')} {new Date(alert.resolvedAt).toLocaleString(language==='tr'?'tr-TR':'en-US')}</span>}</div></div></article>)}</div>:<div className="alert-empty"><div className="calm-icon"><ShieldCheck size={21}/></div><b>{t(filter==='ACTIVE'?'No active alerts':'No alerts recorded')}</b><span>{t(filter==='ACTIVE'?'All monitored providers are currently healthy.':'Alert events will show here when a provider degrades or recovers.')}</span></div>}
    </section>
  </div>;
}
