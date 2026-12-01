import { useMemo, useState } from 'react';
import {
  ArrowLeft,
  ArrowRight,
  Check,
  CircleAlert,
  CircleHelp,
  ListChecks,
  Sparkles,
  X,
} from 'lucide-react';

export type GuidePage =
  | 'overview'
  | 'providers'
  | 'networks'
  | 'p2p'
  | 'routing'
  | 'nodes'
  | 'operations'
  | 'analytics'
  | 'alerts'
  | 'settings';

export type GuideAction =
  | { type: 'goto'; page: GuidePage }
  | { type: 'add-provider' }
  | { type: 'replay-setup' }
  | { type: 'close' };

export type GuideStep = {
  id: string;
  kind: 'required' | 'optional';
  title: string;
  why: string;
  how: string[];
  tip?: string;
  done: boolean;
  actionLabel?: string;
  action?: GuideAction;
};

export type PageGuideModel = {
  page: GuidePage;
  title: string;
  summary: string;
  steps: GuideStep[];
};

export type PageGuideContext = {
  isAdmin: boolean;
  providers: { enabled: boolean; operatorKey: string | null; networkCode: string }[];
  policies: { networkCode: string }[];
  bitcoinSyncs: { enabled: boolean; providerCount: number; activeProviderCount: number; tipHeight: number }[];
  finalizedSyncs: {
    enabled: boolean;
    independentOperatorCount: number;
    bootstrapCheckpointHash: string | null;
    tipHeight: number;
  }[];
  alerts: { status: string }[];
  operationalEvents: number;
  analyticsRequests: number | null;
};

const SESSION_PREFIX = 'uci.pageGuide.dismissed.';

export function isPageGuideDismissed(page: GuidePage): boolean {
  return sessionStorage.getItem(SESSION_PREFIX + page) === '1';
}

export function dismissPageGuide(page: GuidePage) {
  sessionStorage.setItem(SESSION_PREFIX + page, '1');
}

export function clearPageGuideDismissals() {
  const keys: string[] = [];
  for (let index = 0; index < sessionStorage.length; index += 1) {
    const key = sessionStorage.key(index);
    if (key && key.startsWith(SESSION_PREFIX)) keys.push(key);
  }
  for (const key of keys) sessionStorage.removeItem(key);
}

function syncNetworksReady(ctx: PageGuideContext): boolean {
  const btc = ctx.bitcoinSyncs.some((item) => item.enabled && item.activeProviderCount >= 2 && item.tipHeight > 0);
  const finalized = ctx.finalizedSyncs.some(
    (item) => item.enabled && item.independentOperatorCount >= 3 && item.tipHeight > 0,
  );
  return btc || finalized;
}

export function buildPageGuide(page: GuidePage, ctx: PageGuideContext): PageGuideModel {
  const providerCount = ctx.providers.length;
  const enabledCount = ctx.providers.filter((item) => item.enabled).length;
  const missingOperator = ctx.providers.filter(
    (item) =>
      /^(BITCOIN|ETHEREUM|SOLANA)_/.test(item.networkCode) &&
      (!item.operatorKey || item.operatorKey.trim().length < 2),
  ).length;
  const distinctOperators = new Set(
    ctx.providers
      .filter((item) => item.enabled && item.operatorKey)
      .map((item) => item.operatorKey!.toLowerCase()),
  ).size;
  const activeAlerts = ctx.alerts.filter((item) => item.status === 'ACTIVE').length;
  const anySyncEnabled =
    ctx.bitcoinSyncs.some((item) => item.enabled) || ctx.finalizedSyncs.some((item) => item.enabled);
  const missingBootstrap = ctx.finalizedSyncs.filter(
    (item) => item.enabled && !item.bootstrapCheckpointHash,
  ).length;

  switch (page) {
    case 'overview':
      return {
        page,
        title: 'Overview klavuzu',
        summary: 'Sağlık özetinden eksikleri gör, sonra ilgili sayfaya geç.',
        steps: [
          {
            id: 'ov-read',
            kind: 'optional',
            title: 'Metrik kartlarını oku',
            why: 'Provider sağlığı, enable sayısı, 24s trafik ve aktif alert buradan görünür.',
            how: [
              'Üstteki 4 metriği sırayla kontrol et (healthy / enabled / requests / alerts).',
              '“Waiting for first RPC probe” görürsen henüz endpoint yok veya probe gelmemiş demektir.',
              'Aktif alert > 0 ise Alerts sayfasına inmeden önce Overview’daki uyarı kartına bak.',
            ],
            tip: 'Refresh ile 15 sn beklemeden anlık durumu çekebilirsin.',
            done: true,
          },
          {
            id: 'ov-providers',
            kind: 'required',
            title: 'RPC provider ekle',
            why: 'Boş sistemde tip-pinned quorum ve verified read üretilmez.',
            how: [
              'Sol menüden RPC endpoints’e gir veya aşağıdaki butonu kullan.',
              'Add provider ile name, network, RPC URL, operatorKey ve maxRPS doldur.',
              'Aynı şirketin URL’leri için aynı operatorKey’i kullan (tek oy).',
              'Kaydettikten sonra Overview’da Enabled endpoints artmalı.',
            ],
            tip: 'Hedef: her sync ağı için ≥3 bağımsız operatorKey.',
            done: providerCount > 0,
            actionLabel: 'RPC endpoints’e git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'ov-sync',
            kind: 'required',
            title: 'Verified sync’i aç',
            why: 'Tip ancak majority quorum sync açıkken ilerler; aksi halde fail-closed.',
            how: [
              'Routing policies sayfasına git.',
              'Bitcoin için UTXO sync panelinde ≥3 bağımsız operatör seçip Enable et.',
              'ETH/SOL için finalized sync panelinde provider seç, bootstrapCheckpointHash gir, Enable et.',
              'Overview / Node monitoring’de tip height ve quorum zamanını doğrula.',
            ],
            done: syncNetworksReady(ctx),
            actionLabel: 'Routing’e git',
            action: { type: 'goto', page: 'routing' },
          },
          {
            id: 'ov-setup',
            kind: 'optional',
            title: 'İlk kurulum sihirbazını çalıştır',
            why: 'Uçtan uca next/next yol haritası; boş plane’de hızlı başlangıç.',
            how: [
              'Settings → Replay wizard veya bu adımdaki Kurulum butonuna bas.',
              'Her adımı İleri ile geç; Provider ekle / Routing CTA’larını kullan.',
              'Provider eklendikten sonra sihirbaz otomatik girişte çıkmaz.',
            ],
            done: providerCount > 0 && syncNetworksReady(ctx),
            actionLabel: 'Kurulum wizard',
            action: { type: 'replay-setup' },
          },
        ],
      };
    case 'providers':
      return {
        page,
        title: 'RPC endpoints klavuzu',
        summary: 'Bağımsız operatör kaydı, RPS ve enable — quorum’un temeli.',
        steps: [
          {
            id: 'pr-add',
            kind: 'required',
            title: 'Bağımsız RPC operatörü ekle',
            why: 'Verified sync ≥3 distinct operatorKey ister; aynı key tek oy sayılır.',
            how: [
              'Sağ üstteki Add provider butonuna tıkla.',
              'Provider name ve blockchain network’ü seç.',
              'Independent operator key gir (ör. quicknode, alchemy, chainstack — küçük harf).',
              'Contracted RPS limit’i sözleşme değerine yaz; gateway en fazla %80 kullanır.',
              'RPC endpoint URL’yi yapıştır (credential’lı URL’lerden kaçın).',
              'Batch / Archive / Debug kutularını ihtiyaca göre işaretle → Add provider.',
            ],
            tip: ctx.isAdmin
              ? `Şu an ${distinctOperators} distinct operator, ${providerCount} kayıt.`
              : 'Viewer hesabı provider ekleyemez; admin gerekir.',
            done: distinctOperators >= 3,
            actionLabel: ctx.isAdmin ? 'Provider ekle formunu aç' : undefined,
            action: ctx.isAdmin ? { type: 'add-provider' } : undefined,
          },
          {
            id: 'pr-operator',
            kind: 'required',
            title: 'operatorKey ve maxRPS düzenle',
            why: 'Eksik operatorKey sync policy kaydını ve independence kontrolünü bozar.',
            how: [
              'Providers tablosunda satırdaki kalkan (Operator & RPS) ikonuna tıkla.',
              'operatorKey’i [a-z0-9._-] formatında, 2–64 karakter olacak şekilde yaz.',
              'maxRPS’i sözleşmendeki değerle güncelle (1–10000).',
              'Rate-limited until görünüyorsa kapasiteyi düşür veya soğumasını bekle.',
              'Save controls → tabloda OPERATOR / RPS kolonunu doğrula.',
            ],
            tip: missingOperator
              ? `${missingOperator} provider’da operatorKey hâlâ eksik.`
              : 'Sync ağlarında operatorKey dolu görünüyor.',
            done: missingOperator === 0 && providerCount > 0,
          },
          {
            id: 'pr-enable',
            kind: 'required',
            title: 'Endpoint’i enable et',
            why: 'Disabled provider probe edilmez, sync seçimine girmez, routing’e aday olmaz.',
            how: [
              'Tabloda ilgili satırın enable switch’ini aç.',
              'Birkaç saniye sonra health pill’in HEALTHY / DEGRADED / UNHEALTHY güncellendiğini gör.',
              'MISCONFIGURED ise URL, chain identity veya network seçimini düzelt.',
              'Gerekmeyen endpoint’leri kapatarak quorum gürültüsünü azalt.',
            ],
            tip: `${enabledCount}/${providerCount} endpoint enable.`,
            done: enabledCount > 0,
          },
          {
            id: 'pr-reorder',
            kind: 'optional',
            title: 'Öncelik sırasını sürükle',
            why: 'Priority, failover sırasında deneme sırasını etkiler.',
            how: [
              'Satırın solundaki grip (⋮⋮) tutamacını basılı tut.',
              'İstediğin sıraya sürükle ve bırak.',
              'Üsttekiler genelde önce denenir; sağlıklılar tercih edilir.',
            ],
            done: providerCount > 1,
          },
        ],
      };
    case 'routing':
      return {
        page,
        title: 'Routing & sync klavuzu',
        summary: 'Failover politikası, tip-pinned sync ve verified console.',
        steps: [
          {
            id: 'rt-providers',
            kind: 'required',
            title: 'Önce yeterli bağımsız operatörü hazırla',
            why: 'Sync enable backend’de independence + majority (2/3) ister.',
            how: [
              'RPC endpoints’te aynı ağ için en az 3 farklı operatorKey’li enable provider olsun.',
              'Operator & RPS kolonunu kontrol et; boş operatorKey’leri doldur.',
              'Bu adımdan sonra Routing’e dön.',
            ],
            tip: `Distinct operator: ${distinctOperators}`,
            done: distinctOperators >= 3,
            actionLabel: 'Providers’a git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'rt-policy',
            kind: 'optional',
            title: 'Failover routing policy ayarla',
            why: 'Latency / block-lag eşikleri unhealthy provider’ı eler.',
            how: [
              'Network policy kartında strategy, maxLatencyMs, maxBlockLag değerlerini gözden geçir.',
              'failoverEnabled açık olsun; minimumHealthyProviders’ı quorum ihtiyacına göre ayarla.',
              'Save ile kaydet — güncelleme zamanı kartta görünür.',
            ],
            tip: `${ctx.policies.length} policy kayıtlı.`,
            done: ctx.policies.length > 0,
          },
          {
            id: 'rt-btc',
            kind: 'required',
            title: 'Bitcoin UTXO sync’i aç (veya ETH/SOL finalized)',
            why: 'Verified tip ancak sync cycle quorum ürettiğinde oluşur.',
            how: [
              'Bitcoin paneli: provider checkbox’larından bağımsız operatörleri seç (≥3).',
              'pollInterval / batchSize / reorgLookback’i ihtiyaca göre bırak veya sıkılaştır.',
              'Enable’ı aç → Save. tipHeight / tipHash / lastQuorumAt dolmaya başlamalı.',
              'ETH veya SOL kullanıyorsan finalized panelde aynı şekilde provider seç.',
            ],
            tip: anySyncEnabled ? 'En az bir sync enable.' : 'Henüz sync enable değil.',
            done: anySyncEnabled,
          },
          {
            id: 'rt-bootstrap',
            kind: 'required',
            title: 'ETH/SOL bootstrap checkpoint hash gir',
            why: 'Finalized sync ilk enable’da güvenli kök hash olmadan ilerleyemez.',
            how: [
              'Finalized sync panelinde bootstrapCheckpointHash alanını bul.',
              'Güvendiğin finalized checkpoint hash’ini yapıştır (0x… / base58 ağın formatına göre).',
              'Provider setini ≥3 bağımsız operatör olacak şekilde işaretle.',
              'Enable + Save. Eksik bootstrap varsa status/error alanında uyarı görürsün.',
            ],
            tip: missingBootstrap
              ? `${missingBootstrap} finalized sync bootstrap bekliyor.`
              : 'Aktif finalized sync’lerde bootstrap tamam (veya BTC-only kullanıyorsun).',
            done: missingBootstrap === 0,
          },
          {
            id: 'rt-console',
            kind: 'optional',
            title: 'Verified RPC console ile dene',
            why: 'Admin JWT /verified-rpc çağırmaz; SERVICE token + header doğrulaması gerekir.',
            how: [
              'POST /api/v1/auth/service-token ile rpc:*:verify scope’lu kısa token al.',
              'Routing’deki Verified RPC console’a JWT’yi yapıştır.',
              'Örnek eth_getBlockByNumber / getBlock gibi tip-bound metodu çalıştır.',
              'Yanıt header’larında X-Verified-Mode / Height / Hash / Quorum’u kontrol et.',
              'Quorum yoksa fail-closed hata beklenir — bu doğru davranıştır.',
            ],
            done: syncNetworksReady(ctx),
          },
        ],
      };
    case 'networks':
      return {
        page,
        title: 'Networks klavuzu',
        summary: 'Katalog ağları ve bağlı endpoint sağlığını oku.',
        steps: [
          {
            id: 'nw-bind',
            kind: 'required',
            title: 'Bir ağa provider bağla',
            why: 'Ağ kartları ancak o networkCode’a bağlı endpoint’lerle dolar.',
            how: [
              'RPC endpoints → Add provider.',
              'Blockchain network select’ten hedef ağı seç (ör. ETHEREUM_MAINNET).',
              'Kaydettikten sonra Networks’te kartın PROVIDERS sayısı artar.',
            ],
            done: providerCount > 0,
            actionLabel: 'Providers’a git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'nw-toggle',
            kind: 'optional',
            title: 'Tüm katalog ağlarını göster',
            why: 'Sadece aktif ağlar varsayılan; katalog genişliğini switch açar.',
            how: [
              'Sayfa üstündeki “Show all networks” switch’ini aç.',
              'Provider’ı olmayan ağlar DISABLED pill ile listelenir.',
              'İhtiyacın olan ağa endpoint eklemek için Providers’a dön.',
            ],
            done: true,
          },
          {
            id: 'nw-health',
            kind: 'optional',
            title: 'Head, latency ve healthy sayısını oku',
            why: 'Kartlar probe özetini gösterir; routing/sync kararını destekler.',
            how: [
              'Kartta PROVIDERS / HEALTHY / AVG LATENCY değerlerini oku.',
              'Latest observed chain head satırına bak — “Waiting…” ise probe gelmemiş.',
              'Alttaki provider mini listede her endpoint’in height · latency · status noktasını gör.',
            ],
            done: enabledCount > 0,
          },
        ],
      };
    case 'p2p':
      return {
        page,
        title: 'P2P nodes klavuzu',
        summary: 'Opsiyonel peercount gözlemi — verified tip için zorunlu değil.',
        steps: [
          {
            id: 'p2p-rpc-first',
            kind: 'required',
            title: 'Önce RPC quorum’unu kur',
            why: 'Custody-grade verified reads RPC majority ile çalışır; P2P yedek gözlemdir.',
            how: [
              'RPC endpoints’te ≥3 bağımsız operatör ekle ve enable et.',
              'Routing’de ilgili sync’i aç.',
              'Sonra P2P poller’ı isteğe bağlı etkinleştir.',
            ],
            done: distinctOperators >= 3,
            actionLabel: 'Providers’a git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'p2p-toggle',
            kind: 'optional',
            title: 'P2P poller’ı yönet',
            why: 'Peer count / best-block drift’i ek sinyal verir.',
            how: [
              ctx.isAdmin
                ? 'Admin kontrollerinden P2P poller’ı aç/kapat.'
                : 'Viewer hesabı salt okunur — değişiklik için admin gerekir.',
              'Peercount anomalisi görürsen önce RPC health ve sync observation’a bak.',
              'P2P kapalı olsa bile verified RPC çalışmaya devam eder.',
            ],
            done: true,
          },
        ],
      };
    case 'nodes':
      return {
        page,
        title: 'Node monitoring klavuzu',
        summary: 'Health skorları ve sync observation timeline.',
        steps: [
          {
            id: 'nd-data',
            kind: 'required',
            title: 'İzlenecek veriyi hazırla',
            why: 'Provider ve sync olmadan monitoring boş kalır.',
            how: [
              'En az bir enable provider ekle.',
              'Routing’de sync’i aç ki observation satırları aksın.',
              'Bu sayfaya dönüp Refresh ile güncelle.',
            ],
            done: providerCount > 0,
            actionLabel: 'Providers’a git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'nd-health',
            kind: 'optional',
            title: 'UNHEALTHY / MISCONFIGURED ayıkla',
            why: 'Düşük health score routing seçimini ve quorum adaylığını bozar.',
            how: [
              'Provider health listesinde status ve errorMessage oku.',
              'MISCONFIGURED → URL / chain identity / network uyumsuzluğu düzelt.',
              'UNHEALTHY → latency, lag veya provider outage; disable veya değiştir.',
              'Düzeltince score’un yükselmesini bekle veya Refresh at.',
            ],
            done: enabledCount > 0,
          },
          {
            id: 'nd-mismatch',
            kind: 'optional',
            title: 'MISMATCH / DISAGREEMENT tara',
            why: 'Quorum bozulursa tip fail-closed kalır; kök neden burada görünür.',
            how: [
              'Observation timeline’da verdict kolonunu filtrele: MATCH dışı satırlar.',
              'Aynı height’ta farklı hash → operatör sapması veya stale node.',
              'ERROR satırlarında errorCode / latency’ye bak.',
              'Kötü provider’ı sync provider setinden çıkar veya düzelt.',
            ],
            done: anySyncEnabled,
          },
        ],
      };
    case 'operations':
      return {
        page,
        title: 'Operations & audit klavuzu',
        summary: 'Sync cycle ve operasyonel olayların audit trail’i.',
        steps: [
          {
            id: 'op-sync',
            kind: 'required',
            title: 'Audit üreten sync’i aç',
            why: 'Sync cycle’lar INFO/WARNING/ERROR event basar; kapalıysa trail boş kalır.',
            how: [
              'Routing’de UTXO veya finalized sync’i enable + save et.',
              'Birkaç poll interval bekle.',
              'Operations’ta category / eventType / networkCode satırlarının aktığını gör.',
            ],
            tip: ctx.operationalEvents ? `${ctx.operationalEvents} event kayıtlı.` : 'Henüz event yok.',
            done: ctx.operationalEvents > 0 || anySyncEnabled,
            actionLabel: 'Routing’e git',
            action: { type: 'goto', page: 'routing' },
          },
          {
            id: 'op-filter',
            kind: 'optional',
            title: 'ERROR / WARNING olaylarını incele',
            why: 'Fail-closed ve quorum kaybı nedenleri severity ile ayrılır.',
            how: [
              'Severity kolonu ERROR / WARNING olan satırları bul.',
              'outcome, errorCode, activeProviders / requiredAgreement alanlarını oku.',
              'Kök neden provider veya sync config ise ilgili sayfaya dönüp düzelt.',
              'INFO satırları normal cycle kanıtıdır — silme.',
            ],
            done: ctx.operationalEvents > 0,
          },
        ],
      };
    case 'analytics':
      return {
        page,
        title: 'Analytics klavuzu',
        summary: 'Gateway trafik, failover ve 24s health history.',
        steps: [
          {
            id: 'an-traffic',
            kind: 'required',
            title: 'Ölçüm için provider / trafik hazırla',
            why: 'Analytics probe ve gateway isteklerinden beslenir.',
            how: [
              'Enable provider’lar ekle — health probe skor üretir.',
              'SERVICE JWT ile /verified-rpc veya gateway üzerinden istek at.',
              '24h summary kartlarında requests / success / failover güncellenir.',
            ],
            tip:
              ctx.analyticsRequests && ctx.analyticsRequests > 0
                ? `Son 24s: ${ctx.analyticsRequests} istek.`
                : 'Henüz gateway isteği yok; probe’lar yine skor üretir.',
            done: providerCount > 0,
            actionLabel: 'Providers’a git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'an-failover',
            kind: 'optional',
            title: 'Failover oranını yorumla',
            why: 'Yüksek failover kötü health veya sıkı policy demektir.',
            how: [
              'Summary’de failoverRequests / successRate’e bak.',
              'Provider breakdown tablosunda attempts vs successes karşılaştır.',
              'Kötü provider’ı disable et veya latency/lag eşiklerini Routing’de gevşet/sıkılaştır.',
            ],
            done: true,
          },
          {
            id: 'an-history',
            kind: 'optional',
            title: '24s health history oku',
            why: 'Trend, tekil spike ile kalıcı degradasyonu ayırır.',
            how: [
              'History grafiğinde healthy / degraded / unhealthy bucket’larını oku.',
              'Düşüş anını Operations / Alerts zaman damgasıyla eşleştir.',
              'Kalıcı düşüşte Node monitoring’den kök nedeni bul.',
            ],
            done: true,
          },
        ],
      };
    case 'alerts':
      return {
        page,
        title: 'Alerts klavuzu',
        summary: 'Aktif olayları kök nedenine indir.',
        steps: [
          {
            id: 'al-read',
            kind: 'optional',
            title: 'Alert satırını oku',
            why: 'Severity, provider, network ve mesaj kök nedeni işaret eder.',
            how: [
              'ACTIVE satırları üstte / öne çıkan severity ile tara.',
              'providerName + networkCode + message üçlüsünü not et.',
              'createdAt / lastSeenAt ile tekrarlayan mı tek seferlik mi ayır.',
            ],
            tip: activeAlerts ? `${activeAlerts} aktif alert.` : 'Aktif alert yok.',
            done: true,
          },
          {
            id: 'al-fix',
            kind: 'required',
            title: 'Kök nedeni gider',
            why: 'Alert’ler kendiliğinden “çözülmez”; provider/sync düzelince resolve olur.',
            how: [
              'Health / rate-limit ise Providers’ta endpoint’i düzelt veya disable et.',
              'Sync / quorum ise Routing + Node monitoring’de observation’a bak.',
              'Düzeltmeden sonra Refresh; status ACTIVE → Resolved olmalı.',
              'Tekrarlıyorsa poll interval veya provider setini gözden geçir.',
            ],
            done: activeAlerts === 0,
            actionLabel: 'Providers’a git',
            action: { type: 'goto', page: 'providers' },
          },
        ],
      };
    case 'settings':
      return {
        page,
        title: 'Settings klavuzu',
        summary: 'Tema, dil ve ilk kurulum sihirbazı.',
        steps: [
          {
            id: 'st-setup',
            kind: 'required',
            title: 'Boş sistemde ilk kurulumu bitir',
            why: 'Provider yoksa verified stack çalışmaz; setup wizard yolu gösterir.',
            how: [
              'Account bölümünde Replay wizard’a bas.',
              'Provider ekle → operator/RPS → sync → SERVICE JWT adımlarını İleri ile geç.',
              'CTA butonları ilgili formu/sayfayı açar; iş bitince Overview’a dön.',
            ],
            tip: providerCount === 0 ? 'Hâlâ provider yok.' : 'Temel kurulum tamam.',
            done: providerCount > 0,
            actionLabel: 'Kurulum wizard',
            action: { type: 'replay-setup' },
          },
          {
            id: 'st-theme',
            kind: 'optional',
            title: 'Temayı değiştir',
            why: 'Light/dark tercihi bu cihazda saklanır.',
            how: [
              'Appearance kartında Light veya Dark seç.',
              'Önizleme kutusu seçimi doğrular; sayfa anında yenilenir.',
            ],
            done: true,
          },
          {
            id: 'st-lang',
            kind: 'optional',
            title: 'Dili değiştir',
            why: 'UI metinleri EN/TR arasında geçer.',
            how: [
              'Language select’ten English veya Turkish seç.',
              'Nav, heading ve form etiketlerinin güncellendiğini kontrol et.',
            ],
            done: true,
          },
        ],
      };
  }
}

export function pageGuidePendingCount(model: PageGuideModel): number {
  return model.steps.filter((step) => step.kind === 'required' && !step.done).length;
}

export function PageGuideWizard({
  model,
  onAction,
  onClose,
}: {
  model: PageGuideModel;
  onAction: (action: GuideAction) => void;
  onClose: () => void;
}) {
  const steps = model.steps;
  const firstPending = useMemo(() => {
    const index = steps.findIndex((step) => step.kind === 'required' && !step.done);
    return index >= 0 ? index : 0;
  }, [steps]);
  const [step, setStep] = useState(firstPending);
  const current = steps[Math.min(step, steps.length - 1)];
  const pending = pageGuidePendingCount(model);
  const progress = ((step + 1) / steps.length) * 100;
  const isLast = step >= steps.length - 1;

  function finish() {
    dismissPageGuide(model.page);
    onClose();
  }

  function runAction() {
    if (!current.action) return;
    dismissPageGuide(model.page);
    onAction(current.action);
  }

  return (
    <div className="setup-backdrop" role="dialog" aria-modal="true" aria-labelledby="page-guide-title">
      <div className="setup-shell page-guide-shell">
        <aside className="setup-rail">
          <div className="setup-brand">
            <span className="brand-mark"><CircleHelp size={18} /></span>
            <div>
              <b>sayfa<span>guide</span></b>
              <small>STEP BY STEP</small>
            </div>
          </div>
          <ol className="setup-steps">
            {steps.map((item, index) => (
              <li
                key={item.id}
                className={`${index === step ? 'active' : ''} ${index < step || item.done ? 'done' : ''} ${item.kind === 'required' && !item.done ? 'todo' : ''}`}
              >
                <span>{item.done || index < step ? <Check size={12} /> : index + 1}</span>
                <em>
                  {item.title}
                  <small className="setup-step-kind">{item.kind === 'required' ? 'Zorunlu' : 'İsteğe bağlı'}</small>
                </em>
              </li>
            ))}
          </ol>
          <div className="setup-rail-foot">
            <ListChecks size={14} />
            <span>{pending === 0 ? 'Zorunlu adımlar tamam' : `${pending} zorunlu adım açık`}</span>
          </div>
        </aside>

        <section className="setup-panel">
          <button className="setup-close icon-button" onClick={finish} aria-label="Close page guide">
            <X size={16} />
          </button>
          <div className="setup-progress"><i style={{ width: `${progress}%` }} /></div>
          <div className="setup-kicker">
            {current.kind === 'required' ? 'Zorunlu adım' : 'İsteğe bağlı'} · {step + 1} / {steps.length}
          </div>
          <div className={`page-guide-status-pill ${current.done ? 'ok' : 'todo'}`}>
            {current.done ? <Check size={13} /> : <CircleAlert size={13} />}
            {current.done ? 'Bu adım tamam' : 'Bu adım açık'}
          </div>
          <h2 id="page-guide-title">{current.title}</h2>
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
            <button className="button secondary" onClick={() => setStep((value) => Math.max(0, value - 1))} disabled={step === 0}>
              <ArrowLeft size={14} /> Geri
            </button>
            <div className="setup-actions-right">
              <button className="text-button" onClick={finish}>Kapat</button>
              {current.actionLabel && current.action && (
                <button type="button" className="button secondary" onClick={runAction}>
                  {current.actionLabel}
                </button>
              )}
              <button
                className="button primary"
                onClick={() => {
                  if (isLast) finish();
                  else setStep((value) => Math.min(steps.length - 1, value + 1));
                }}
              >
                {isLast ? 'Tamam' : 'İleri'}
                {!isLast && <ArrowRight size={14} />}
              </button>
            </div>
          </div>
        </section>
      </div>
    </div>
  );
}
