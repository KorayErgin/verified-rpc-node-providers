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
import { isBootstrapStepDone, missingFinalizedBootstrapCount } from '../../lib/activationStatus';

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
  const finalizedEnabled = ctx.finalizedSyncs.filter((item) => item.enabled);
  const missingBootstrap = missingFinalizedBootstrapCount(ctx.finalizedSyncs);
  const bootstrapDone = isBootstrapStepDone(ctx.bitcoinSyncs, ctx.finalizedSyncs);
  const tipLive =
    ctx.bitcoinSyncs.some((item) => item.enabled && item.tipHeight > 0 && !!item.tipHash) ||
    ctx.finalizedSyncs.some((item) => item.enabled && item.tipHeight > 0 && !!item.tipHash);

  const steps: ActivationStep[] = [
    {
      id: 'providers',
      title: 'Bağımsız RPC operatörleri ekle',
      why: 'Sistem aktif olmak için quorum adayı endpoint’lere ihtiyaç duyar. Aynı şirket = aynı operatorKey = tek oy.',
      how: [
        'RPC uç noktaları → Sağlayıcı ekle.',
        'Ad, ağ, RPC URL, operatör anahtarı ve maxRPS doldur.',
        'Aynı sync ağı için en az 3 farklı operatör anahtarı ekle (ör. quicknode, alchemy, chainstack).',
        'Kaydettikten sonra bu listedeki tik otomatik yeşile döner.',
      ],
      tip: `${providerCount} sağlayıcı · ${distinctOperators} bağımsız operatör`,
      done: distinctOperators >= 3,
      actionLabel: ctx.isAdmin ? 'Sağlayıcı ekle' : undefined,
      action: ctx.isAdmin ? { type: 'providers', openAdd: true } : undefined,
    },
    {
      id: 'operator-rps',
      title: 'operatorKey ve maxRPS tamamla',
      why: 'Eksik operatorKey independence kontrolünü ve sync kaydını bozar.',
      how: [
        'Sağlayıcılar tablosunda kalkan ikonundan Operatör ve RPS penceresini aç.',
        'Operatör anahtarını [a-z0-9._-] formatında doldur.',
        'Sözleşmeli maxRPS’i gir → Kontrolleri kaydet.',
        'Tüm BTC/ETH/SOL satırlarında OPERATÖR kolonu dolu olmalı.',
      ],
      tip: missingOperator ? `${missingOperator} satırda operatör anahtarı eksik` : 'Operatör alanları dolu',
      done: providerCount > 0 && missingOperator === 0,
      actionLabel: 'RPC uç noktaları',
      action: { type: 'providers' },
    },
    {
      id: 'enable',
      title: 'Uç noktaları etkinleştir ve sağlıklı olduğunu doğrula',
      why: 'Devre dışı veya sağlıksız sağlayıcı sync/yönlendirme adayı olmaz.',
      how: [
        'Tabloda etkinleştir anahtarlarını aç.',
        'Sağlık etiketinin SAĞLIKLI / DÜŞÜK olduğunu kontrol et.',
        'Yanlış yapılandırılmışsa URL veya ağı düzelt.',
        'En az bir sağlıklı ve etkin sağlayıcı bu adımı tamamlar; quorum için üçü de sağlıklı olmalı.',
      ],
      tip: `${enabledCount} etkin · ${ctx.healthyProviders} sağlıklı`,
      done: enabledCount > 0 && ctx.healthyProviders > 0,
      actionLabel: 'RPC uç noktaları',
      action: { type: 'providers' },
    },
    {
      id: 'sync-enable',
      title: 'Verified sync politikasını aç',
      why: 'Tip kilitli verified okumalar ancak çoğunluk quorum sync açıkken üretilir.',
      how: [
        'Yönlendirme politikalarına git.',
        'Bitcoin: UTXO sync’te ≥3 bağımsız operatör seç → Etkinleştir → Kaydet.',
        'ETH/SOL: finalized sync’te ≥3 operatör seç → Etkinleştir → Kaydet.',
        'En az bir ağda sync etkin olduğunda bu adım tamamlanır.',
      ],
      tip: anySyncEnabled ? 'Sync etkin' : 'Sync hâlâ kapalı',
      done: anySyncEnabled,
      actionLabel: 'Yönlendirme / sync',
      action: { type: 'routing' },
    },
    {
      id: 'bootstrap',
      title: 'ETH/SOL bootstrap checkpoint hash’i',
      why: 'Finalized sync ilk etkinleştirmede güvenli kök hash olmadan ilerleyemez. Yalnızca BTC kullanıyorsan bu adım otomatik tamam sayılır.',
      how: [
        'Finalized sync panelinde bootstrap checkpoint hash alanını doldur.',
        'Güvendiğin finalized checkpoint hash’ini yapıştır.',
        'Kaydettikten sonra eksik bootstrap uyarısı kalkmalı.',
        'Yalnızca Bitcoin sync kullanıyorsan finalized’ı etkinleştirme — adım tamam kalır.',
      ],
      tip: !bootstrapDone
        ? (finalizedEnabled.length === 0
          ? 'ETH/SOL için bootstrap gir veya yalnızca BTC sync aç'
          : `${missingBootstrap} finalized sync bootstrap bekliyor`)
        : (finalizedEnabled.length === 0 ? 'BTC-only: bootstrap gerekmiyor' : 'Bootstrap tamam'),
      done: bootstrapDone,
      actionLabel: 'Yönlendirme / sync',
      action: { type: 'routing' },
    },
    {
      id: 'tip-live',
      title: 'Verified tip’in canlı olduğunu doğrula',
      why: 'Sistem ancak tip yüksekliği ve hash quorum’dan geldikten sonra aktif kabul edilir.',
      how: [
        'Yönlendirme sync kartında tip yüksekliği / hash / son quorum zamanı dolsun.',
        'Düğüm izlemede EŞLEŞME gözlemlerini gör.',
        'Verified RPC konsolunda SERVICE JWT ile tip bağlı çağrı dene.',
        'X-Verified-Mode / Height / Hash / Quorum başlıklarını kontrol et.',
      ],
      tip: tipLive ? 'Tip canlı' : 'Quorum tip’i henüz yok',
      done: tipLive,
      actionLabel: 'Yönlendirme / konsol',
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
              <small>AKTİVASYON</small>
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
            <span>{plan.active ? 'Tüm zorunlu adımlar tamam' : `${plan.total - plan.completed} adım kaldı`}</span>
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
          <button type="button" className="button secondary" onClick={() => onGo('providers')}>Sağlayıcılar</button>
        )}
        {next?.action?.type === 'routing' && (
          <button type="button" className="button secondary" onClick={() => onGo('routing')}>Yönlendirme</button>
        )}
      </div>
    </section>
  );
}
