import { useEffect, useState, type FormEvent } from 'react';
import { api } from '../../services/api';
import { networks } from '../../config';
import type { Provider } from '../../types/provider';

const resource = '/api/v1/providers';

export function ProvidersPage() {
  const [items, setItems] = useState<Provider[]>([]);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [name, setName] = useState('');
  const [network, setNetwork] = useState<string>(networks[0]);
  const [url, setUrl] = useState('');

  async function load() {
    try { setItems(await api<Provider[]>(resource)); setError(''); }
    catch { setError('Backend bağlantısı kurulamadı. Servislerin çalıştığını kontrol edin.'); }
  }
  useEffect(() => { void load(); const timer = window.setInterval(() => void load(), 15000); return () => window.clearInterval(timer); }, []);

  async function add(event: FormEvent) {
    event.preventDefault(); setBusy(true); setError('');
    try {
      await api<Provider>(resource, { method: 'POST', body: JSON.stringify({ name, networkCode: network, rpcUrl: url, enabled: true }) });
      setName(''); setUrl(''); await load();
    } catch { setError('Provider eklenemedi. Alanları ve backend bağlantısını kontrol edin.'); }
    finally { setBusy(false); }
  }
  async function remove(id: number) {
    try { await api<void>(`${resource}/${id}`, { method: 'DELETE' }); await load(); }
    catch { setError('Provider silinemedi. Lütfen tekrar deneyin.'); }
  }

  return <>
    <section className="stats">
      <article><small>PROVIDERS</small><strong>{items.length}</strong></article>
      <article><small>NETWORKS</small><strong>{new Set(items.map(item => item.networkCode)).size}</strong></article>
      <article><small>ENABLED</small><strong>{items.filter(item => item.enabled).length}</strong></article>
    </section>
    {error && <p role="alert" className="error">{error}</p>}
    <section className="panel"><h2>Node providers</h2><p className="muted">Manage RPC endpoints used by the gateway.</p>
      <div className="table"><div className="row head"><span>PROVIDER</span><span>NETWORK</span><span>RPC ENDPOINT</span><span>ACTION</span></div>
        {items.map(provider => <div className="row" key={provider.id}><b>{provider.name}</b><span>{provider.networkCode}</span><span className="url">{provider.rpcUrl}</span><button onClick={() => void remove(provider.id)}>Remove</button></div>)}
        {!items.length && <p className="empty">No providers configured yet.</p>}
      </div>
    </section>
    <section className="panel"><h2>Add provider</h2><form onSubmit={add}>
      <input required maxLength={120} placeholder="Provider name" value={name} onChange={event => setName(event.target.value)} />
      <select value={network} onChange={event => setNetwork(event.target.value)}>{networks.map(item => <option key={item}>{item}</option>)}</select>
      <input required type="url" placeholder="https:// RPC endpoint" value={url} onChange={event => setUrl(event.target.value)} />
      <button className="primary" disabled={busy}>{busy ? 'Adding…' : 'Add provider'}</button>
    </form></section>
  </>;
}
