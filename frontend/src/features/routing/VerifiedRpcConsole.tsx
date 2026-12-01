import { useMemo, useState } from 'react';
import { Play, ShieldCheck } from 'lucide-react';
import { appConfig } from '../../config';
import { useI18n } from '../../i18n';

type VerifiedHeaders = {
  mode: string | null;
  height: string | null;
  hash: string | null;
  quorum: string | null;
  at: string | null;
  finality: string | null;
  requestId: string | null;
};

const DEFAULT_PAYLOAD = `{
  "jsonrpc": "2.0",
  "id": 1,
  "method": "eth_blockNumber",
  "params": []
}`;

const NETWORKS = [
  'BITCOIN_MAINNET', 'BITCOIN_TESTNET3', 'BITCOIN_TESTNET4',
  'ETHEREUM_MAINNET', 'ETHEREUM_SEPOLIA', 'ETHEREUM_HOODI',
  'SOLANA_MAINNET', 'SOLANA_DEVNET',
] as const;

export function VerifiedRpcConsole() {
  const {t}=useI18n();
  const [network, setNetwork] = useState<string>('ETHEREUM_MAINNET');
  const [serviceToken, setServiceToken] = useState('');
  const [payload, setPayload] = useState(DEFAULT_PAYLOAD);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [body, setBody] = useState('');
  const [headers, setHeaders] = useState<VerifiedHeaders | null>(null);

  const sampleMethod = useMemo(() => {
    if (network.startsWith('BITCOIN_')) return 'getblockcount';
    if (network.startsWith('SOLANA_')) return 'getSlot';
    return 'eth_blockNumber';
  }, [network]);

  async function run() {
    setBusy(true);
    setError('');
    setBody('');
    setHeaders(null);
    try {
      JSON.parse(payload);
      if (!serviceToken.trim()) throw new Error('Paste a SERVICE JWT with rpc:*:verify or rpc:{network}:verify');
      const response = await fetch(`${appConfig.apiBaseUrl}/verified-rpc/${network}`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${serviceToken.trim()}`,
        },
        body: payload,
      });
      const text = await response.text();
      setHeaders({
        mode: response.headers.get('X-Verified-Mode'),
        height: response.headers.get('X-Verified-Height'),
        hash: response.headers.get('X-Verified-Hash'),
        quorum: response.headers.get('X-Verified-Quorum'),
        at: response.headers.get('X-Verified-At'),
        finality: response.headers.get('X-Verified-Finality'),
        requestId: response.headers.get('X-Request-Id'),
      });
      setBody(text);
      if (!response.ok) setError(`HTTP ${response.status}`);
    } catch (err) {
      setError(err instanceof Error ? err.message : t('Verified RPC call failed'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card policy-card verified-rpc-console">
      <div className="policy-header">
        <span className="policy-network-icon"><ShieldCheck size={20} /></span>
        <div className="policy-network-title">
          <h3>{t('Verified RPC console')}</h3>
          <small>{t('POST /verified-rpc/{network} · tip-pin + quorum + Option-1 bind')}</small>
        </div>
      </div>
      <p className="strategy-description">
        {t('Admin UI tokens cannot call verified-RPC. Use a short-lived SERVICE JWT ({{scopes}}). Tip sample method: {{method}}.',{scopes:'rpc:*:verify / rpc:{NETWORK}:verify',method:sampleMethod})}
      </p>
      <div className="policy-limits verified-console-controls">
        <label className="field-label">{t('Network')}
          <select value={network} onChange={(e) => setNetwork(e.target.value)}>
            {NETWORKS.map((code) => <option key={code} value={code}>{code}</option>)}
          </select>
        </label>
        <label className="field-label">SERVICE JWT
          <input
            type="password"
            autoComplete="off"
            placeholder="eyJhbGciOi…"
            value={serviceToken}
            onChange={(e) => setServiceToken(e.target.value)}
          />
        </label>
      </div>
      <label className="field-label verified-console-payload">{t('JSON-RPC body')}
        <textarea value={payload} onChange={(e) => setPayload(e.target.value)} rows={8} spellCheck={false} />
      </label>
      <div className="policy-footer">
        <span>{t('Response headers expose mode / height / hash / quorum without wrapping the JSON-RPC body.')}</span>
        <button className="button primary compact-button" disabled={busy} onClick={() => void run()}>
          <Play size={13} />{busy ? t('Calling…') : t('Call verified-rpc')}
        </button>
      </div>
      {error && <div className="notice error-notice"><span>{error}</span></div>}
      {headers && (
        <div className="verified-headers">
          <div><small>MODE</small><b>{headers.mode || '—'}</b></div>
          <div><small>HEIGHT</small><b>{headers.height || '—'}</b></div>
          <div><small>QUORUM</small><b>{headers.quorum || '—'}</b></div>
          <div><small>FINALITY</small><b>{headers.finality || '—'}</b></div>
          <div className="verified-hash"><small>HASH</small><b>{headers.hash || '—'}</b></div>
          <div className="verified-hash"><small>REQUEST</small><b>{headers.requestId || '—'}</b></div>
        </div>
      )}
      {body && <pre className="verified-response">{body}</pre>}
    </section>
  );
}
