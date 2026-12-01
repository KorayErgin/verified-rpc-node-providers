export const appConfig = {
  productName: import.meta.env.VITE_PRODUCT_NAME || 'Unified Infrastructure',
  apiBaseUrl: (import.meta.env.VITE_API_BASE_URL || '').replace(/\/$/, ''),
};

export const networks = [
  'BITCOIN_MAINNET',
  'BITCOIN_TESTNET3',
  'BITCOIN_TESTNET4',
  'BITCOIN_SIGNET',
  'DOGECOIN_MAINNET',
  'LITECOIN_MAINNET',
  'ETHEREUM_MAINNET',
  'ETHEREUM_SEPOLIA',
  'ETHEREUM_HOODI',
  'BASE_MAINNET',
  'AVALANCHE_C_MAINNET',
  'SOLANA_MAINNET',
  'SOLANA_DEVNET',
  'XRPL_MAINNET',
  'CARDANO_MAINNET',
  'POLKADOT_MAINNET',
] as const;
