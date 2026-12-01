import { Fragment, useEffect, useState, type DragEvent, type FormEvent } from 'react';
import { Activity, ArrowDownToLine, CircleAlert, CircleCheck, GripVertical, Network, Plus, Radio, RefreshCw, Trash2, X } from 'lucide-react';
import { api } from '../../services/api';
import type { P2pNode } from '../../types/p2p';
import { useI18n } from '../../i18n';
import { NetworkIcon } from '../../components/NetworkIcon';

const networkPorts: Record<string, number> = { BITCOIN_MAINNET: 8333, BITCOIN_SIGNET: 38333, DOGECOIN_MAINNET: 22556, LITECOIN_MAINNET: 9333 };
const networks = Object.keys(networkPorts);

export function P2pPage({ isAdmin }: { isAdmin: boolean }) {
  const {t,language}=useI18n();
  const [nodes, setNodes] = useState<P2pNode[]>([]);
  const [error, setError] = useState('');
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [name, setName] = useState('');
  const [network, setNetwork] = useState(networks[0]);
  const [host, setHost] = useState('');
  const [port, setPort] = useState(networkPorts[network]);
  const [maxConnections, setMaxConnections] = useState(100);
  const [draggedId, setDraggedId] = useState<number | null>(null);
  const [reordering, setReordering] = useState(false);
  const [removeTarget, setRemoveTarget] = useState<P2pNode | null>(null);
  const [pendingReorder, setPendingReorder] = useState<{ networkCode: string; nodeIds: number[]; movedName: string; targetPriority: number } | null>(null);
  const [confirmBusy, setConfirmBusy] = useState(false);

  useEffect(() => {
    if (!removeTarget && !pendingReorder) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !confirmBusy) {
        setRemoveTarget(null);
        setPendingReorder(null);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [removeTarget, pendingReorder, confirmBusy]);

  async function load() {
    try { setNodes(await api<P2pNode[]>('/api/v1/p2p/nodes')); setError(''); }
    catch { setError(t('P2P monitoring data could not be loaded.')); }
  }
  useEffect(() => { void load(); const timer = window.setInterval(() => void load(), 15000); return () => window.clearInterval(timer); }, []);
  function changeNetwork(value: string) { setNetwork(value); setPort(networkPorts[value]); }

  async function addNode(event: FormEvent) {
    event.preventDefault(); setBusy(true); setError('');
    try {
      const existing = nodes.filter(node => node.networkCode === network).sort((a, b) => a.priority - b.priority || a.id - b.id);
      const normalized = await Promise.allSettled(existing.map((node, index) => node.priority === index + 1 ? Promise.resolve() : api(`/api/v1/p2p/nodes/${node.id}/priority`, { method: 'PATCH', body: JSON.stringify({ priority: index + 1 }) })));
      const normalizationFailure = normalized.find(result => result.status === 'rejected');
      if (normalizationFailure?.status === 'rejected') throw normalizationFailure.reason;
      await api('/api/v1/p2p/nodes', { method: 'POST', body: JSON.stringify({ name, networkCode: network, host, port, priority: existing.length + 1, maxConnections }) });
      setName(''); setHost(''); setOpen(false); await load();
    } catch (e) { await load(); setError(e instanceof Error ? e.message : t('Node could not be added.')); }
    finally { setBusy(false); }
  }
  async function toggle(node: P2pNode) {
    try { await api(`/api/v1/p2p/nodes/${node.id}/enabled`, { method: 'PATCH', body: JSON.stringify({ enabled: !node.enabled }) }); await load(); }
    catch { setError(t('Node state could not be updated.')); }
  }
  async function confirmRemove() {
    if (!removeTarget) return;
    setConfirmBusy(true);
    try { await api(`/api/v1/p2p/nodes/${removeTarget.id}`, { method: 'DELETE' }); setRemoveTarget(null); await load(); }
    catch { setError(t('Node could not be removed.')); }
    finally { setConfirmBusy(false); }
  }

  async function confirmReorder() {
    if (!pendingReorder) return;
    setConfirmBusy(true); setReordering(true);
    try { await reorderNodes(pendingReorder.networkCode, pendingReorder.nodeIds); setPendingReorder(null); }
    finally { setReordering(false); setConfirmBusy(false); }
  }

  async function reorderNodes(networkCode: string, nodeIds: number[]) {
    try {
      const current = nodes.filter(node => node.networkCode === networkCode);
      const updates = await Promise.allSettled(nodeIds.map((id, index) => {
        const node = current.find(item => item.id === id);
        return node && node.priority !== index + 1
          ? api(`/api/v1/p2p/nodes/${id}/priority`, { method: 'PATCH', body: JSON.stringify({ priority: index + 1 }) })
          : Promise.resolve();
      }));
      const updateFailure = updates.find(result => result.status === 'rejected');
      if (updateFailure?.status === 'rejected') throw updateFailure.reason;
      await load();
    } catch (e) { await load(); setError(e instanceof Error ? e.message : t('Could not update P2P priority.')); }
  }

  async function dropNode(networkCode: string, targetId: number, event: DragEvent<HTMLTableRowElement>) {
    event.preventDefault();
    const sourceId = Number(event.dataTransfer.getData('text/plain')) || draggedId;
    if (sourceId === null || sourceId === targetId) return;
    const group = groupedNodes.find(item => item.code === networkCode)?.items || [];
    const from = group.findIndex(node => node.id === sourceId);
    const to = group.findIndex(node => node.id === targetId);
    if (from < 0 || to < 0) return;
    const reordered = [...group];
    const [moved] = reordered.splice(from, 1);
    reordered.splice(to, 0, moved);
    setPendingReorder({ networkCode, nodeIds: reordered.map(node => node.id), movedName: group[from].name, targetPriority: to + 1 });
    setDraggedId(null);
  }

  const healthy = nodes.filter(node => node.enabled && node.status === 'HEALTHY').length;
  const active = nodes.reduce((sum, node) => sum + node.activeConnections, 0);
  const unhealthy = nodes.filter(node => node.enabled && node.status === 'UNHEALTHY').length;
  const groupedNodes = Array.from(new Set(nodes.map(node => node.networkCode))).sort((a, b) => a.localeCompare(b)).map(code => ({
    code,
    items: nodes.filter(node => node.networkCode === code).sort((a, b) => a.priority - b.priority || a.id - b.id),
  }));
  return <>
    <section className="metric-grid p2p-metrics">
      <article className="metric-card"><div className="metric-top"><span>{t('P2P handshake complete')}</span><span className="metric-icon green"><CircleCheck size={16}/></span></div><div className="metric-value">{healthy} <small>/ {t('{{count}} enabled',{count:nodes.filter(node => node.enabled).length})}</small></div><div className="metric-delta">{t('Bitcoin-family version/verack responses')}</div></article>
      <article className="metric-card"><div className="metric-top"><span>{t('Active peer sessions')}</span><span className="metric-icon blue"><Network size={16}/></span></div><div className="metric-value">{active}</div><div className="metric-delta">{t('Connections currently relayed to node pool')}</div></article>
      <article className="metric-card"><div className="metric-top"><span>{t('Unreachable nodes')}</span><span className="metric-icon amber"><CircleAlert size={16}/></span></div><div className="metric-value">{unhealthy}</div><div className="metric-delta">{t('Not eligible for new peer connections')}</div></article>
    </section>
    {error && <div className="notice error-notice"><span>{t(error)}</span><button onClick={() => setError('')}><X size={15}/></button></div>}
    <section className="card p2p-card">
      <div className="card-head"><div><h2>{t('UTXO P2P node pool')}</h2><p>{t(isAdmin?'P2P nodes are grouped by network. Drag to set routing priority.':'P2P nodes are grouped by network and sorted by routing priority.')}</p></div><div className="p2p-actions"><button className="button secondary" onClick={() => void load()}><RefreshCw size={14}/> {t('Refresh')}</button>{isAdmin&&<button className="button primary" onClick={() => setOpen(value => !value)}><Plus size={15}/> {t('Add node')}</button>}</div></div>
      <div className="p2p-port-strip"><Radio size={15}/><span>{t('Gateway listeners')}</span><b>{t('Bitcoin')} :8333</b><b>{t('Signet')} :38333</b><b>Dogecoin :22556</b><b>Litecoin :9333</b></div>
      {nodes.length ? <div className="p2p-table-wrap"><table className="p2p-table"><thead><tr><th>{t("NODE")}</th><th>{t("UPSTREAM")}</th><th>{t("HANDSHAKE")}</th><th>{t("PEER HEIGHT")}</th><th>{t("LATENCY")}</th><th>{t("PEER SESSIONS")}</th>{isAdmin&&<th>{t("ACTIONS")}</th>}</tr></thead><tbody>
        {groupedNodes.map(group=><Fragment key={group.code}><tr className="p2p-network-group-row"><td colSpan={isAdmin?7:6}><div className="p2p-network-group-heading"><NetworkIcon networkCode={group.code} size={25}/><span><b>{t(group.code.replace('_MAINNET',''))}</b><small>{t('{{count}} P2P nodes',{count:group.items.length})}</small></span></div></td></tr>{group.items.map((node,index)=>{const canDrag=isAdmin&&!reordering&&!pendingReorder;return <tr className={`${canDrag?'p2p-draggable-row':''} ${draggedId===node.id?'p2p-dragging-row':''}`} key={node.id} draggable={canDrag} onDragStart={event=>{if(!canDrag)return;setDraggedId(node.id);event.dataTransfer.effectAllowed='move';event.dataTransfer.setData('text/plain',String(node.id));}} onDragOver={event=>{if(canDrag&&draggedId!==null){event.preventDefault();event.dataTransfer.dropEffect='move';}}} onDrop={event=>{if(canDrag)void dropNode(group.code,node.id,event);}} onDragEnd={()=>setDraggedId(null)}>
          <td><div className="p2p-node-name">{canDrag&&<GripVertical className="p2p-drag-handle" size={14}/>}<span className={`p2p-status-dot ${node.status.toLowerCase()}`}/><b>{node.name}</b></div><small>{t("Priority")} P{index+1}</small></td>
          <td className="p2p-endpoint">{node.host}:{node.port}</td>
          <td><span className={`p2p-state ${node.status.toLowerCase()}`}>{t(node.status==='HEALTHY'?'Version + verack':node.status==='UNHEALTHY'?'Failed':node.status==='DISABLED'?'Disabled':'Waiting')}</span>{node.peerProtocolVersion&&<small className="p2p-checked">{t("Protocol")} {node.peerProtocolVersion}</small>}{node.lastHandshakeAt&&<small className="p2p-checked">{t("Seen {{time}}",{time:new Date(node.lastHandshakeAt).toLocaleTimeString(language==='tr'?'tr-TR':'en-US')})}</small>}{node.status==='UNHEALTHY'&&node.lastError&&<small className="p2p-checked p2p-failover-note" title={node.lastError}>{t("Unavailable nodes are skipped; reconnecting peers use the next eligible node.")}</small>}</td>
          <td>{node.lastPeerHeight?.toLocaleString(language==='tr'?'tr-TR':'en-US')??'—'}</td><td>{node.lastLatencyMs==null?'—':`${node.lastLatencyMs} ms`}</td><td><b>{node.activeConnections}</b><span className="p2p-capacity"> / {node.maxConnections}</span>{node.lastGatewaySessionAt&&<small className="p2p-checked">{t("Last routed {{time}}",{time:new Date(node.lastGatewaySessionAt).toLocaleTimeString(language==='tr'?'tr-TR':'en-US')})}</small>}</td>
          {isAdmin&&<td><div className="p2p-row-actions"><button type="button" role="switch" aria-checked={node.enabled} className={`toggle ${node.enabled?'on':''}`} aria-label={t(node.enabled?'Disable P2P node':'Enable P2P node')} title={t(node.enabled?'Disable P2P node':'Enable P2P node')} onClick={()=>void toggle(node)}><i/></button><button className="icon-button delete-button" aria-label={t("Remove node")} onClick={()=>setRemoveTarget(node)}><Trash2 size={14}/></button></div></td>}
        </tr>})}</Fragment>)}
      </tbody></table></div> : <div className="p2p-empty"><div><ArrowDownToLine size={21}/></div><b>{t("No P2P nodes configured")}</b><span>{t("Add the institution-hosted node addresses to enable peer handshake polling and routing.")}</span>{isAdmin&&<button className="button primary" onClick={()=>setOpen(true)}><Plus size={15}/> {t("Add first node")}</button>}</div>}
      <div className="p2p-note"><Activity size={14}/><span>{t("The poller sends the UTXO P2P version handshake and reads the peer-advertised starting height. It does not download or verify block headers. P2P failover happens when a peer reconnects: if an upstream session drops, the gateway marks that node unhealthy and closes the current TCP session so the reconnect can use the next eligible node. An established TCP session cannot be moved in place. This relay presents the gateway source IP to upstream nodes; use a source-preserving network load balancer before exposing it publicly.")}</span></div>
    </section>
    {open&&<div className="modal-backdrop" onMouseDown={event=>{if(event.target===event.currentTarget)setOpen(false)}}><div className="modal"><div className="modal-heading"><div><span className="modal-icon"><Network size={18}/></span><h2>{t("Add UTXO P2P node")}</h2><p>{t("Register an institution-hosted node endpoint.")}</p></div><button className="icon-button" onClick={()=>setOpen(false)}><X size={17}/></button></div><form className="provider-form" onSubmit={addNode}><label>{t("Node name")}<input required maxLength={120} value={name} onChange={event=>setName(event.target.value)} placeholder={t("e.g. Bitcoin relay 01")}/></label><label>{t("Network")}<select value={network} onChange={event=>changeNetwork(event.target.value)}>{networks.map(item=><option key={item} value={item}>{t(item.replace("_MAINNET", ""))}</option>)}</select><small>{t("New nodes are added at the end of the selected network group.")}</small></label><label>{t("Node host")}<input required value={host} onChange={event=>setHost(event.target.value)} placeholder={t("Private IP or DNS hostname")}/></label><label>{t("P2P port")}<input required type="number" min="1" max="65535" value={port} onChange={event=>setPort(Number(event.target.value))}/></label><label>{t("Maximum peer sessions")}<input required type="number" min="1" max="100000" value={maxConnections} onChange={event=>setMaxConnections(Number(event.target.value))}/><small>{t("Used to balance new inbound sessions across healthy nodes.")}</small></label><div className="modal-footer"><button type="button" className="button secondary" onClick={()=>setOpen(false)}>{t("Cancel")}</button><button className="button primary" disabled={busy}>{busy?t('Saving…'):t('Add node')}</button></div></form></div></div>}
    {removeTarget&&<div className="modal-backdrop confirm-backdrop" onMouseDown={event=>{if(event.target===event.currentTarget&&!confirmBusy)setRemoveTarget(null)}}><div className="modal confirm-modal" role="alertdialog" aria-modal="true" aria-labelledby="p2p-remove-title" aria-describedby="p2p-remove-description"><div className="confirm-symbol danger"><Trash2 size={19}/></div><button className="confirm-close icon-button" onClick={()=>setRemoveTarget(null)} disabled={confirmBusy} aria-label={t('Close')}><X size={16}/></button><h2 id="p2p-remove-title">{t('Remove P2P node?')}</h2><p id="p2p-remove-description">{t('Remove {{name}} from the P2P pool?',{name:removeTarget.name})}</p><div className="confirm-detail"><NetworkIcon networkCode={removeTarget.networkCode} size={20}/><span><b>{removeTarget.name}</b><small>{removeTarget.host}:{removeTarget.port}</small></span></div><div className="confirm-actions"><button className="button secondary" onClick={()=>setRemoveTarget(null)} disabled={confirmBusy}>{t('Cancel')}</button><button className="button destructive" onClick={()=>void confirmRemove()} disabled={confirmBusy}><Trash2 size={14}/>{confirmBusy?t('Removing…'):t('Remove node')}</button></div></div></div>}
    {pendingReorder&&<div className="modal-backdrop confirm-backdrop" onMouseDown={event=>{if(event.target===event.currentTarget&&!confirmBusy)setPendingReorder(null)}}><div className="modal confirm-modal" role="alertdialog" aria-modal="true" aria-labelledby="p2p-reorder-title" aria-describedby="p2p-reorder-description"><div className="confirm-symbol reorder"><GripVertical size={20}/></div><button className="confirm-close icon-button" onClick={()=>setPendingReorder(null)} disabled={confirmBusy} aria-label={t('Close')}><X size={16}/></button><h2 id="p2p-reorder-title">{t('Change P2P routing order?')}</h2><p id="p2p-reorder-description">{t('Move {{name}} to priority {{priority}} for {{network}}?',{name:pendingReorder.movedName,priority:pendingReorder.targetPriority,network:t(pendingReorder.networkCode.replace('_MAINNET',''))})}</p><div className="confirm-actions"><button className="button secondary" onClick={()=>setPendingReorder(null)} disabled={confirmBusy}>{t('Cancel')}</button><button className="button primary" onClick={()=>void confirmReorder()} disabled={confirmBusy}>{confirmBusy?t('Saving…'):t('Confirm order')}</button></div></div></div>}
  </>;
}
