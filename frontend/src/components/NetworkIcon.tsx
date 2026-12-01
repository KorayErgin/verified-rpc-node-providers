import { useEffect, useState } from 'react';

type NetworkBrand = { slug: string; color: string; fallback: string; name: string };

const brands: Record<string, NetworkBrand> = {
  BITCOIN: { slug: 'bitcoin', color: '#f7931a', fallback: '₿', name: 'Bitcoin' },
  DOGECOIN: { slug: 'dogecoin', color: '#c2a633', fallback: 'Ð', name: 'Dogecoin' },
  LITECOIN: { slug: 'litecoin', color: '#345d9d', fallback: 'Ł', name: 'Litecoin' },
  ETHEREUM: { slug: 'ethereum', color: '#627eea', fallback: '◆', name: 'Ethereum' },
  BASE: { slug: 'base', color: '#0052ff', fallback: 'B', name: 'Base' },
  AVALANCHE: { slug: 'avalanche', color: '#e84142', fallback: '▲', name: 'Avalanche C-Chain' },
  SOLANA: { slug: 'solana', color: '#9945ff', fallback: '◎', name: 'Solana' },
  XRPL: { slug: 'ripple', color: '#23292f', fallback: 'X', name: 'XRP Ledger' },
  CARDANO: { slug: 'cardano', color: '#0033ad', fallback: 'A', name: 'Cardano' },
  POLKADOT: { slug: 'polkadot', color: '#e6007a', fallback: '●', name: 'Polkadot' },
};

function getBrand(networkCode: string): NetworkBrand {
  const code = networkCode.toUpperCase();
  const key = Object.keys(brands).find(prefix => code.startsWith(prefix));
  return key ? brands[key] : { slug: '', color: '#687386', fallback: code.slice(0, 2), name: networkCode };
}

export function NetworkIcon({ networkCode, size = 30, className = '' }: { networkCode: string; size?: number; className?: string }) {
  const brand = getBrand(networkCode);
  const [failed, setFailed] = useState(false);
  useEffect(() => setFailed(false), [networkCode]);
  const signet = networkCode.toUpperCase().includes('SIGNET');
  const name = signet ? 'Bitcoin Signet' : brand.name;

  return <span
    className={`network-icon ${className}`.trim()}
    role="img"
    aria-label={name}
    title={name}
    style={{ width: size, height: size, color: brand.color, backgroundColor: `${brand.color}12` }}
  >
    {brand.slug && !failed && <img
      src={`https://blockchains.tatum.io/assets/img/${brand.slug}.svg`}
      alt=""
      aria-hidden="true"
      loading="lazy"
      referrerPolicy="no-referrer"
      onError={() => setFailed(true)}
    />}
    {(!brand.slug || failed) && <span aria-hidden="true">{brand.fallback}</span>}
  </span>;
}
