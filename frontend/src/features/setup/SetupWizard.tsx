import { useEffect, useMemo, useState } from 'react';
import {
  ArrowLeft,
  ArrowRight,
  Blocks,
  Check,
  CircleAlert,
  Sparkles,
  X,
} from 'lucide-react';

export type SetupAction =
  | { type: 'providers'; openAdd?: boolean }
  | { type: 'routing' }
  | { type: 'done' };

export type ActivationContext = {
  isAdmin: boolean;
  providers: { enabled: boolean; operatorKey: string | null; networkCode: string }[];
  bitcoinSyncs: { enabled: boolean; activeProviderCount: number; tipHeight: number; tipHash: string }[];
  finalizedSyncs: {
    enabled: boolean;
    independentOperatorCount: number;
    bootstrapCheckpointHash: string | null;
    tipHeight: number;
    tipHash: string | null;
  }[];
  healthyProviders: number;
};

export type ActivationStep = {
  id: string;
  title: string;
  why: string;
  how: string[];
  tip?: string;
  done: boolean;
  actionLabel?: string;
  action?: SetupAction;
};

export type ActivationPlan = {
  steps: ActivationStep[];
  completed: number;
  total: number;
  percent: number;
  active: boolean;
};

function isSyncNetwork(code: string) {
  return /^(BITCOIN|ETHEREUM|SOLANA)_/.test(code);
}

export function buildActivationPlan(ctx: ActivationContext): ActivationPlan {
  const providerCount = ctx.providers.length;
  const enabled = ctx.providers.filter((item) => item.enabled);
  const enabledCount = enabled.length;
  const missingOperator = ctx.providers.filter(
    (item) => isSyncNetwork(item.networkCode) && (!item.operatorKey || item.operatorKey.trim().length < 2),
  ).length;
  const distinctOperators = new Set(
    enabled
      .filter((item) => item.operatorKey)
      .map((item) => item.operatorKey!.toLowerCase()),
  ).size;
  const anySyncEnabled =
    ctx.bitcoinSyncs.some((item) => item.enabled) || ctx.finalizedSyncs.some((item) => item.enabled);
  const missingBootstrap = ctx.finalizedSyncs.filter(
    (item) => item.enabled && !item.bootstrapCheckpointHash,
  ).length;
  const tipLive =
    ctx.bitcoinSyncs.some((item) => item.enabled && item.tipHeight > 0 && !!item.tipHash) ||
    ctx.finalizedSyncs.some((item) => item.enabled && item.tipHeight > 0 && !!item.tipHash);

  const steps: ActivationStep[] = [
    {
      id: 'providers',
      title: 'Bağımsız RPC operatörleri ekle',
      why: 'Sistem aktif olmak için quorum adayı endpoint’lere ihtiyaç duyar. Aynı şirket = aynı operatorKey = tek oy.',
      how: [
        'RPC endpoints → Add provider.',
        'Name, network, RPC URL, operatorKey ve maxRPS doldur.',
        'Aynı sync ağı için en az 3 farklı operatorKey ekle (ör. quicknode, alchemy, chainstack).',
        'Kaydettikten sonra bu listedeki tik otomatik yeşile döner.',
      ],
      tip: `${providerCount} provider · ${distinctOperators} distinct operator`,
      done: distinctOperators >= 3,
      actionLabel: ctx.isAdmin ? 'Provider ekle' : undefined,
      action: ctx.isAdmin ? { type: 'providers', openAdd: true } : undefined,
    },
    {
      id: 'operator-rps',
      title: 'operatorKey ve maxRPS tamamla',
      why: 'Eksik operatorKey independence kontrolünü ve sync kaydını bozar.',
      how: [
        'Providers tablosunda kalkan ikonundan Operator & RPS modalını aç.',
        'operatorKey’i [a-z0-9._-] formatında doldur.',
        'Contracted maxRPS’i gir → Save controls.',
        'Tüm BTC/ETH/SOL satırlarında OPERATOR kolonu dolu olmalı.',
      ],
      tip: missingOperator ? `${missingOperator} satırda operatorKey eksik` : 'Operator alanları dolu',
      done: providerCount > 0 && missingOperator === 0,
      actionLabel: 'RPC endpoints',
      action: { type: 'providers' },
    },
    {
      id: 'enable',
      title: 'Endpoint’leri enable et ve healthy doğrula',
      why: 'Disabled veya unhealthy provider sync/routing adayı olmaz.',
      how: [
        'Tabloda enable switch’lerini aç.',
        'Health pill’in HEALTHY / DEGRADED olduğunu kontrol et.',
        'MISCONFIGURED ise URL veya network’ü düzelt.',
        'En az bir healthy enable provider bu adımı tamamlar; quorum için üçü de sağlıklı olmalı.',
      ],
      tip: `${enabledCount} enable · ${ctx.healthyProviders} healthy`,
      done: enabledCount > 0 && ctx.healthyProviders > 0,
      actionLabel: 'RPC endpoints',
      action: { type: 'providers' },
    },
    {
      id: 'sync-enable',
      title: 'Verified sync policy’yi aç',
      why: 'Tip-pinned verified reads ancak majority quorum sync açıkken üretilir.',
      how: [
        'Routing policies’e git.',
        'Bitcoin: UTXO sync’te ≥3 bağımsız operatör seç → Enable → Save.',
        'ETH/SOL: finalized sync’te ≥3 operatör seç → Enable → Save.',
        'En az bir ağda sync enable olduğunda bu adım tamamlanır.',
      ],
      tip: anySyncEnabled ? 'Sync enable' : 'Sync hâlâ kapalı',
      done: anySyncEnabled,
      actionLabel: 'Routing / sync',
      action: { type: 'routing' },
    },
    {
      id: 'bootstrap',
      title: 'ETH/SOL bootstrap checkpoint hash',
      why: 'Finalized sync ilk enable’da güvenli kök hash olmadan ilerleyemez. Sadece BTC kullanıyorsan bu adım otomatik tamam sayılır.',
      how: [
        'Finalized sync panelinde bootstrapCheckpointHash alanını doldur.',
        'Güvendiğin finalized checkpoint hash’ini yapıştır.',
        'Save sonrası missing bootstrap uyarısı kalkmalı.',
        'Yalnızca Bitcoin sync kullanıyorsan finalized enable etme — adım tamam kalır.',
      ],
      tip: missingBootstrap ? `${missingBootstrap} finalized sync bootstrap bekliyor` : 'Bootstrap tamam / gerekmiyor',
      done: missingBootstrap === 0,
      actionLabel: 'Routing / sync',
      action: { type: 'routing' },
    },
    {
      id: 'tip-live',
      title: 'Verified tip’in canlı olduğunu doğrula',
      why: 'Sistem ancak tipHeight + tipHash quorum’dan geldikten sonra aktif kabul edilir.',
      how: [
        'Routing sync kartında tipHeight / tipHash / lastQuorumAt dolsun.',
        'Node monitoring’de MATCH observation’ları gör.',
        'Verified RPC console’da SERVICE JWT ile tip-bound çağrı dene.',
        'X-Verified-Mode / Height / Hash / Quorum header’larını kontrol et.',
      ],
      tip: tipLive ? 'Tip canlı' : 'Quorum tip’i henüz yok',
      done: tipLive,
      actionLabel: 'Routing / console',
      action: { type: 'routing' },
    },
  ];

  const completed = steps.filter((step) => step.done).length;
  const total = steps.length;
  return {
    steps,
    completed,
    total,
    percent: Math.round((completed / total) * 100),
    active: completed === total,
  };
}

export function SetupWizard({
  plan,
  onNavigate,
  onClose,
}: {
  plan: ActivationPlan;
  onNavigate: (action: SetupAction) => void;
  onClose: () => void;
}) {
  const firstOpen = useMemo(() => {
    const index = plan.steps.findIndex((step) => !step.done);
    return index >= 0 ? index : Math.max(0, plan.steps.length - 1);
  }, [plan.steps]);
  const [step, setStep] = useState(firstOpen);

  useEffect(() => {
    setStep(firstOpen);
  }, [firstOpen, plan.completed]);

  const current = plan.steps[Math.min(step, plan.steps.length - 1)];
  const progress = ((step + 1) / plan.steps.length) * 100;
  const isLast = step >= plan.steps.length - 1;

  function next() {
    if (isLast) {
      onClose();
      onNavigate({ type: 'done' });
      return;
    }
    setStep((value) => Math.min(value + 1, plan.steps.length - 1));
  }

  function back() {
    setStep((value) => Math.max(value - 1, 0));
  }

  function runAction() {
    if (!current.action) return;
    onNavigate(current.action);
  }

  return (
    <div className="setup-backdrop" role="dialog" aria-modal="true" aria-labelledby="setup-title">
      <div className="setup-shell activation-shell">
        <aside className="setup-rail">
          <div className="setup-brand">
            <span className="brand-mark"><Blocks size={18} /></span>
            <div>
              <b>verified<span>rpc</span></b>
              <small>ACTIVATION</small>
            </div>
          </div>

          <div className="activation-score">
            <div className="activation-score-top">
              <span>{plan.active ? 'Sistem aktif' : 'Aktivasyon'}</span>
              <b>{plan.completed}/{plan.total}</b>
            </div>
            <div className="setup-progress"><i style={{ width: `${plan.percent}%` }} /></div>
            <small>{plan.percent}% tamamlandı</small>
          </div>

          <ol className="setup-steps">
            {plan.steps.map((item, index) => (
              <li
                key={item.id}
                className={`${index === step ? 'active' : ''} ${item.done ? 'done' : 'todo'}`}
                onClick={() => setStep(index)}
              >
                <span>{item.done ? <Check size={12} /> : index + 1}</span>
                <em>
                  {item.title}
                  <small className="setup-step-kind">{item.done ? 'Tamam' : 'Bekliyor'}</small>
                </em>
              </li>
            ))}
          </ol>
          <div className="setup-rail-foot">
            <Sparkles size={14} />
            <span>{plan.active ? 'Tüm zorunlu adımlar yeşil' : `${plan.total - plan.completed} adım kaldı`}</span>
          </div>
        </aside>

        <section className="setup-panel">
          <button className="setup-close icon-button" onClick={onClose} aria-label="Close setup">
            <X size={16} />
          </button>
          <div className="setup-progress"><i style={{ width: `${progress}%` }} /></div>
          <div className="setup-kicker">Adım {step + 1} / {plan.steps.length}</div>
          <div className={`page-guide-status-pill ${current.done ? 'ok' : 'todo'}`}>
            {current.done ? <Check size={13} /> : <CircleAlert size={13} />}
            {current.done ? 'Bu adım tamamlandı' : 'Bu adım henüz tamamlanmadı'}
          </div>
          <h2 id="setup-title">{current.title}</h2>
          <p className="page-guide-why"><b>Neden:</b> {current.why}</p>
          <div className="page-guide-how">
            <div className="page-guide-how-label">Nasıl yapılır</div>
            <ol>
              {current.how.map((line) => (
                <li key={line}>{line}</li>
              ))}
            </ol>
          </div>
          {current.tip && (
            <div className="page-guide-tip">
              <Sparkles size={14} />
              <span>{current.tip}</span>
            </div>
          )}

          <div className="setup-actions">
            <button className="button secondary" onClick={back} disabled={step === 0}>
              <ArrowLeft size={14} /> Geri
            </button>
            <div className="setup-actions-right">
              <button className="text-button" onClick={onClose}>Şimdilik atla</button>
              {current.actionLabel && current.action && (
                <button className="button secondary" onClick={runAction}>{current.actionLabel}</button>
              )}
              <button className="button primary" onClick={next}>
                {isLast ? (plan.active ? 'Bitir' : 'Kapat') : 'İleri'}
                {!isLast && <ArrowRight size={14} />}
              </button>
            </div>
          </div>
        </section>
      </div>
    </div>
  );
}

export function ActivationProgressCard({
  plan,
  onOpen,
  onGo,
}: {
  plan: ActivationPlan;
  onOpen: () => void;
  onGo: (page: 'providers' | 'routing') => void;
}) {
  if (plan.active) {
    return (
      <section className="activation-banner active">
        <div>
          <div className="eyebrow"><span className="live-dot" /> SİSTEM AKTİF</div>
          <h2>Verified tip canlı</h2>
          <p>Tüm aktivasyon adımları tamam. Klavuzu istediğin zaman yeniden açabilirsin.</p>
        </div>
        <button type="button" className="button secondary" onClick={onOpen}>Aktivasyon klavuzu</button>
      </section>
    );
  }

  const next = plan.steps.find((step) => !step.done);

  return (
    <section className="activation-banner">
      <div className="activation-banner-copy">
        <div className="eyebrow"><span className="live-dot" /> AKTİVASYON</div>
        <h2>Sistemi aktif etmek için {plan.total - plan.completed} adım kaldı</h2>
        <p>{next ? `Sıradaki: ${next.title}` : 'Klavuzu açıp adımları tamamla.'}</p>
        <div className="activation-track">
          {plan.steps.map((step) => (
            <div key={step.id} className={`activation-track-item ${step.done ? 'done' : 'todo'}`}>
              <span>{step.done ? <Check size={12} /> : <CircleAlert size={12} />}</span>
              <em>{step.title}</em>
            </div>
          ))}
        </div>
      </div>
      <div className="activation-banner-side">
        <div className="activation-ring" style={{ ['--p' as string]: `${plan.percent}%` }}>
          <b>{plan.percent}%</b>
          <small>{plan.completed}/{plan.total}</small>
        </div>
        <button type="button" className="button primary" onClick={onOpen}>Adım adım devam et</button>
        {next?.action?.type === 'providers' && (
          <button type="button" className="button secondary" onClick={() => onGo('providers')}>Providers</button>
        )}
        {next?.action?.type === 'routing' && (
          <button type="button" className="button secondary" onClick={() => onGo('routing')}>Routing</button>
        )}
      </div>
    </section>
  );
}
