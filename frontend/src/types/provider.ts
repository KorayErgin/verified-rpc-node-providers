export type Provider = {
  id: number;
  name: string;
  networkCode: string;
  rpcUrl: string;
  enabled: boolean;
  priority: number;
  archiveCapable: boolean;
  debugCapable: boolean;
  batchCapable: boolean;
  webSocketCapable: boolean;
  maxRequestBytes: number;
  expectedChainIdentity: string | null;
  operatorKey: string | null;
  maxRps: number;
  rateLimitedUntil: string | null;
};
