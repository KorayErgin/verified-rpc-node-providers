import { Activity, ArrowDownRight, ArrowUpRight, Clock3, Gauge, RotateCw, TrendingUp } from 'lucide-react';
import type { ReactNode } from 'react';
import type { AnalyticsSummary, HealthHistoryPoint, RoutingEvent } from '../../types/monitoring';
import { useI18n } from '../../i18n';
import { NetworkIcon } from '../../components/NetworkIcon';

export function AnalyticsPage({summary,events,healthHistory}:{summary:AnalyticsSummary|null;events:RoutingEvent[];healthHistory:HealthHistoryPoint[]}) {
  const {t,language}=useI18n();
  const maxAttempts=Math.max(1,...(summary?.providers.map(provider=>provider.attempts)||[]));
  const historySamples=healthHistory.reduce((count,bucket)=>count+bucket.probes,0);
  return <div className="analytics-page">
    <section className="metric-grid compact">
      <Metric title={t('Gateway requests · 24h')} value={summary?.requests24h??'—'} icon={<Activity size={17}/>} color="blue" note={t('Observed through this gateway')}/>
      <Metric title={t('Success rate · 24h')} value={summary?`${summary.successRate.toFixed(1)}%`:'—'} icon={<TrendingUp size={17}/>} color="green" note={t('{{count}} successful requests',{count:summary?.successfulRequests??0})}/>
      <Metric title={t('Average provider latency')} value={summary?`${Math.round(summary.averageLatencyMs)} ms`:'—'} icon={<Gauge size={17}/>} color="purple" note={t('Across recorded provider attempts')}/>
      <Metric title={t('Failover requests')} value={summary?.failoverRequests??'—'} icon={<RotateCw size={17}/>} color="amber" note={t('Requests that tried another provider')}/>
    </section>
    <div className="analytics-grid">
      <section className="card analytics-card"><div className="card-head"><div><h2>{t('Provider usage')}</h2><p>{t('Gateway attempts and observed health')}</p></div><span className="period-label">{t('LAST 24 HOURS')}</span></div>
        {summary?.providers.length?<div className="usage-list">{summary.providers.map((provider,index)=><div className="usage-item" key={provider.providerId}><div className="usage-head"><span className="usage-name"><i className={`usage-avatar c${index%4}`}>{provider.providerName.slice(0,1)}</i><b>{provider.providerName}</b></span><span>{t('{{count}} attempts',{count:provider.attempts})}</span></div><div className="usage-bar"><i style={{width:`${Math.max(3,provider.attempts/maxAttempts*100)}%`}}/></div><div className="usage-foot"><span>{t('Health score')} <b>{provider.healthScore.toFixed(0)}</b></span><span>{t('Avg latency')} <b>{Math.round(provider.averageLatencyMs)} ms</b></span><span>{t('Success')} <b>{provider.attempts?Math.round(provider.successes/provider.attempts*100):0}%</b></span></div></div>)}</div>:<Empty title={t('No gateway traffic recorded')} text={t('Analytics fill as requests pass through the runtime gateway.')}/>}
      </section>
      <section className="card analytics-card"><div className="card-head"><div><h2>{t('Request outcomes')}</h2><p>{t('Requests over the last 24 hours')}</p></div><div className="outcome-icon"><TrendingUp size={16}/></div></div>
        {summary?.requests24h?<><div className="outcome-rate">{summary.successRate.toFixed(1)}<small>%</small></div><div className="outcome-caption">{t('successful gateway requests')}</div><div className="outcome-stacked"><i style={{width:`${summary.successRate}%`}}/><i style={{width:`${100-summary.successRate}%`}}/></div><div className="outcome-legend"><span><i className="ok"/>{t('Success')} <b>{summary.successfulRequests}</b></span><span><i className="fail"/>{t('Failed')} <b>{summary.failedRequests}</b></span></div><div className="failover-callout"><RotateCw size={14}/><span><b>{summary.failoverRequests}</b> {t('requests recovered through provider failover')}</span></div></>:<Empty title={t('Waiting for first request')} text={t('Send a read request to the gateway to start building analytics.')}/>}
      </section>
    </div>
    <section className="card health-history-card"><div className="card-head"><div><h2>{t('Provider health score')}</h2><p>{t('Average health engine score by hour over the last 24 hours')}</p></div><span className="period-label">{t('{{count}} PROBES',{count:historySamples})}</span></div>
      {historySamples?<><div className="health-chart">{healthHistory.slice(-24).map(bucket=>{const score=bucket.averageHealthScore;return <div className="health-chart-column" key={bucket.bucketAt} title={`${new Date(bucket.bucketAt).toLocaleString(language==='tr'?'tr-TR':'en-US')}: ${Math.round(score)} / 100 ${t('average health')} · ${bucket.probes} ${t('probes')}`}><i className={score>=75?'good':score>=50?'medium':'poor'} style={{height:`${Math.max(score,5)}%`}}/></div>})}</div><div className="chart-axis"><span>{t('24 hours ago')}</span><span>{t('12 hours ago')}</span><span>{t('Now')}</span></div></>:<Empty title={t('Waiting for health history')} text={t('The chart will populate after provider health probes have run.')}/>}
    </section>
    <section className="card events-card"><div className="card-head"><div><h2>{t('Recent routing activity')}</h2><p>{t('Provider attempts with selection strategy and outcome')}</p></div><span className="period-label">{t('LATEST 200')}</span></div>
      {events.length?<div className="events-table"><div className="event-row event-head"><span>{t('TIME')}</span><span>{t('NETWORK / METHOD')}</span><span>{t('PROVIDER')}</span><span>{t('STRATEGY')}</span><span>{t('LATENCY')}</span><span>{t('RESULT')}</span></div>{events.slice(0,12).map((event,i)=><div className="event-row" key={`${event.requestId}-${event.attemptNumber}-${i}`}><span className="event-time"><Clock3 size={12}/>{new Date(event.attemptedAt).toLocaleTimeString(language==='tr'?'tr-TR':'en-US')}</span><span><span className="event-network"><NetworkIcon networkCode={event.networkCode} size={19}/><b>{t(formatNetwork(event.networkCode))}</b></span><small>{event.rpcMethod} · {event.rpcClassification}</small></span><span>{event.providerName}{event.attemptNumber>1&&<small className="failover-tag">{t('Failover')} #{event.attemptNumber-1}</small>}</span><span className="strategy-label">{t(formatStrategy(event.strategy))}</span><span>{event.latencyMs} ms</span><span className={`event-status ${event.status==='SUCCESS'?'success':'failed'}`}><i/>{event.status}</span></div>)}</div>:<Empty title={t('No routing events yet')} text={t('Request attempts appear here with the provider and policy that handled them.')}/>}
    </section>
  </div>;
}
function Metric({title,value,icon,color,note}:{title:string;value:string|number;icon:ReactNode;color:string;note:string}){return <div className="metric-card"><div className="metric-top"><span>{title}</span><i className={`metric-icon ${color}`}>{icon}</i></div><div className="metric-value">{value}</div><div className="metric-delta"><span className="delta-dot"/>{note}</div></div>}
function Empty({title,text}:{title:string;text:string}){return <div className="analytics-empty"><div><Activity size={18}/></div><b>{title}</b><span>{text}</span></div>}
function formatStrategy(value:string){return value.toLowerCase().replace(/_/g,' ').replace(/\b\w/g,c=>c.toUpperCase())}
function formatNetwork(value:string){return value.replace(/_/g,' ').replace(/ MAINNET| TESTNET/g,'').replace(/\b\w/g,c=>c.toUpperCase())}
