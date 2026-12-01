export type P2pNode = {
  id: number; name: string; networkCode: string; host: string; port: number;
  priority: number; maxConnections: number; enabled: boolean; status: 'HEALTHY'|'UNHEALTHY'|'UNKNOWN'|'DISABLED';
  lastLatencyMs: number|null; lastPeerHeight: number|null; peerProtocolVersion: number|null;
  lastCheckedAt: string|null; lastHandshakeAt: string|null; lastGatewaySessionAt: string|null; lastError: string|null; activeConnections: number;
};
