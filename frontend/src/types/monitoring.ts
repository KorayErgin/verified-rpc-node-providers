export type ProviderHealth = {
  providerId: number; providerName: string; networkCode: string; status: 'HEALTHY'|'DEGRADED'|'UNHEALTHY'|'MISCONFIGURED';
  latencyMs: number|null; blockHeight: number|null; finalizedHeight: number|null; blockLag: number|null;
  chainIdentity: string|null; headHash: string|null; headAgeSeconds: number|null;
  availabilityScore: number; latencyScore: number; errorScore: number; syncScore: number;
  healthScore: number; errorMessage: string|null; checkedAt: string;
};
export type HealthHistoryPoint = { bucketAt: string; averageHealthScore: number; probes: number; healthy: number; degraded: number; unhealthy: number };
export type RoutingPolicy = { networkCode: string; strategy: string; maxLatencyMs: number; maxBlockLag: number; failoverEnabled: boolean; minimumHealthyProviders: number; updatedAt: string|null };
export type RoutingEvent = { requestId: string; networkCode: string; rpcMethod: string; rpcClassification: string; clientId: string; providerName: string; strategy: string; attemptNumber: number; latencyMs: number; status: string; selectionReason: string; attemptedAt: string };
export type AnalyticsSummary = { requests24h: number; successfulRequests: number; failedRequests: number; failoverRequests: number; successRate: number; averageLatencyMs: number; providers: { providerId: number; providerName: string; attempts: number; successes: number; averageLatencyMs: number; healthScore: number }[] };
export type Alert = { id: number; providerId: number|null; sourceType: string|null; providerName: string; networkCode: string; severity: string; status: string; message: string; createdAt: string; lastSeenAt: string; resolvedAt: string|null };
export type BitcoinSyncPolicy = {
  networkCode: 'BITCOIN_MAINNET'|'BITCOIN_TESTNET3'|'BITCOIN_TESTNET4'; enabled: boolean; providerCount: number; activeProviderCount: number; requiredAgreement: number;
  pollIntervalMs: number; batchSize: number; reorgLookback: number; staleAfterMs: number; providerIds: number[];
  tipHeight: number; tipHash: string; chainWork: string; status: string; lastError: string|null;
  lastQuorumAt: string|null; lastCycleAt: string|null; updatedAt: string;
};
export type BitcoinProviderObservation = {
  networkCode:string; syncRunId:string|null; blockHeight:number; providerId:number; providerName:string; phase:'BLOCK_HASH'|'RAW_HEADER';
  observedHash:string|null; rawHeaderDigest:string|null; expectedValue:string|null;
  verdict:'MATCH'|'MISMATCH'|'DISAGREEMENT'|'ERROR'; errorCode:string|null; latencyMs:number; observedAt:string;
};
export type FinalizedSyncPolicy = {
  networkCode:'ETHEREUM_MAINNET'|'ETHEREUM_SEPOLIA'|'ETHEREUM_HOODI'|'SOLANA_MAINNET'|'SOLANA_DEVNET';
  protocol:'ETHEREUM'|'SOLANA';
  enabled:boolean; providerCount:number; activeProviderCount:number; requiredAgreement:number;
  independentOperatorCount:number; securityModel:'INDEPENDENT_OPERATOR_MAJORITY_QUORUM'|string;
  pollIntervalMs:number; batchSize:number; staleAfterMs:number; providerIds:number[];
  bootstrapCheckpointHash:string|null;
  cursorHeight:number; tipHeight:number; tipHash:string|null; status:string; lastError:string|null;
  lastQuorumAt:string|null; lastCycleAt:string|null; updatedAt:string;
};
export type FinalizedProviderObservation = {
  networkCode:string; syncRunId:string|null; checkpointHeight:number|null; providerId:number;
  providerName:string; phase:'FINALIZED_HEAD'|'CHECKPOINT'; observedHash:string|null;
  metadataDigest:string|null; expectedDigest:string|null;
  verdict:'MATCH'|'MISMATCH'|'DISAGREEMENT'|'ERROR'; errorCode:string|null;
  latencyMs:number; observedAt:string;
};
export type OperationalEvent = {
  eventId:string; category:string; eventType:string; severity:'INFO'|'WARNING'|'ERROR';
  outcome:string; networkCode:string|null; providerId:number|null; providerName:string|null;
  requestId:string|null; syncRunId:string|null; blockHeight:number|null; errorCode:string|null;
  latencyMs:number|null; activeProviders:number|null; requiredAgreement:number|null;
  agreementCount:number|null; occurredAt:string;
};
