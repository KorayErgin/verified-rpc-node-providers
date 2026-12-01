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
import { isBootstrapStepDone, missingFinalizedBootstrapCount } from '../../lib/activationStatus';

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
  const finalizedEnabled = ctx.finalizedSyncs.filter((item) => item.enabled);
  const missingBootstrap = missingFinalizedBootstrapCount(ctx.finalizedSyncs);
  const bootstrapDone = isBootstrapStepDone(ctx.bitcoinSyncs, ctx.finalizedSyncs);

  switch (page) {
    case 'overview':
      return {
        page,
        title: 'Genel bakış klavuzu',
        summary: 'Sağlık özetinden eksikleri gör, sonra ilgili sayfaya geç.',
        steps: [
          {
            id: 'ov-read',
            kind: 'optional',
            title: 'Metrik kartlarını oku',
            why: 'Sağlayıcı sağlığı, etkin sayısı, 24s trafik ve aktif alarm buradan görünür.',
            how: [
              'Üstteki 4 metriği sırayla kontrol et (sağlıklı / etkin / istekler / alarmlar).',
              '“İlk RPC kontrolü bekleniyor” görürsen henüz uç nokta yok veya kontrol gelmemiş demektir.',
              'Aktif alarm > 0 ise Alarmlar sayfasına inmeden önce Genel bakıştaki uyarı kartına bak.',
            ],
            tip: 'Yenile ile 15 sn beklemeden anlık durumu çekebilirsin.',
            done: true,
          },
          {
            id: 'ov-providers',
            kind: 'required',
            title: 'RPC sağlayıcısı ekle',
            why: 'Boş sistemde tip kilitli quorum ve verified okuma üretilmez.',
            how: [
              'Sol menüden RPC uç noktalarına gir veya aşağıdaki butonu kullan.',
              'Sağlayıcı ekle ile ad, ağ, RPC URL, operatör anahtarı ve maxRPS doldur.',
              'Aynı şirketin URL’leri için aynı operatör anahtarını kullan (tek oy).',
              'Kaydettikten sonra Genel bakışta Etkin uç noktalar artmalı.',
            ],
            tip: 'Hedef: her sync ağı için ≥3 bağımsız operatör anahtarı.',
            done: providerCount > 0,
            actionLabel: 'RPC uç noktalarına git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'ov-sync',
            kind: 'required',
            title: 'Verified sync’i aç',
            why: 'Tip ancak çoğunluk quorum sync açıkken ilerler; aksi halde fail-closed kalır.',
            how: [
              'Yönlendirme politikaları sayfasına git.',
              'Bitcoin için UTXO sync panelinde ≥3 bağımsız operatör seçip Etkinleştir.',
              'ETH/SOL için finalized sync panelinde sağlayıcı seç, bootstrap checkpoint hash gir, Etkinleştir.',
              'Genel bakış / Düğüm izlemede tip yüksekliği ve quorum zamanını doğrula.',
            ],
            done: syncNetworksReady(ctx),
            actionLabel: 'Yönlendirmeye git',
            action: { type: 'goto', page: 'routing' },
          },
          {
            id: 'ov-setup',
            kind: 'optional',
            title: 'Aktivasyon klavuzunu çalıştır',
            why: 'Uçtan uca adım adım yol haritası; boş sistemde hızlı başlangıç.',
            how: [
              'Ayarlar → Kontrol listesini aç veya bu adımdaki Kurulum butonuna bas.',
              'Her adımı İleri ile geç; Sağlayıcı ekle / Yönlendirme düğmelerini kullan.',
              'Sistem aktif olana kadar her girişte aktivasyon klavuzu tekrar açılır.',
            ],
            done: providerCount > 0 && syncNetworksReady(ctx),
            actionLabel: 'Aktivasyon klavuzu',
            action: { type: 'replay-setup' },
          },
        ],
      };
    case 'providers':
      return {
        page,
        title: 'RPC uç noktaları klavuzu',
        summary: 'Bağımsız operatör kaydı, RPS ve etkinleştirme — quorum’un temeli.',
        steps: [
          {
            id: 'pr-add',
            kind: 'required',
            title: 'Bağımsız RPC operatörü ekle',
            why: 'Verified sync ≥3 farklı operatör anahtarı ister; aynı anahtar tek oy sayılır.',
            how: [
              'Sağ üstteki Sağlayıcı ekle butonuna tıkla.',
              'Sağlayıcı adı ve blokzincir ağını seç.',
              'Bağımsız operatör anahtarı gir (ör. quicknode, alchemy, chainstack — küçük harf).',
              'Sözleşmeli RPS limitini sözleşme değerine yaz; ağ geçidi en fazla %80 kullanır.',
              'RPC uç nokta URL’sini yapıştır (kimlik bilgili URL’lerden kaçın).',
              'Toplu RPC / Arşiv / Debug kutularını ihtiyaca göre işaretle → Sağlayıcı ekle.',
            ],
            tip: ctx.isAdmin
              ? `Şu an ${distinctOperators} bağımsız operatör, ${providerCount} kayıt.`
              : 'Görüntüleyici hesabı sağlayıcı ekleyemez; yönetici gerekir.',
            done: distinctOperators >= 3,
            actionLabel: ctx.isAdmin ? 'Sağlayıcı ekle formunu aç' : undefined,
            action: ctx.isAdmin ? { type: 'add-provider' } : undefined,
          },
          {
            id: 'pr-operator',
            kind: 'required',
            title: 'Operatör anahtarı ve maxRPS düzenle',
            why: 'Eksik operatör anahtarı sync politika kaydını ve bağımsızlık kontrolünü bozar.',
            how: [
              'Sağlayıcılar tablosunda satırdaki kalkan (Operatör ve RPS) ikonuna tıkla.',
              'Operatör anahtarını [a-z0-9._-] formatında, 2–64 karakter olacak şekilde yaz.',
              'maxRPS’i sözleşmendeki değerle güncelle (1–10000).',
              'Hız sınırı uyarısı görünüyorsa kapasiteyi düşür veya soğumasını bekle.',
              'Kontrolleri kaydet → tabloda OPERATÖR / RPS kolonunu doğrula.',
            ],
            tip: missingOperator
              ? `${missingOperator} sağlayıcıda operatör anahtarı hâlâ eksik.`
              : 'Sync ağlarında operatör anahtarı dolu görünüyor.',
            done: missingOperator === 0 && providerCount > 0,
          },
          {
            id: 'pr-enable',
            kind: 'required',
            title: 'Uç noktayı etkinleştir',
            why: 'Devre dışı sağlayıcı kontrol edilmez, sync seçimine girmez, yönlendirmeye aday olmaz.',
            how: [
              'Tabloda ilgili satırın etkinleştir anahtarını aç.',
              'Birkaç saniye sonra sağlık etiketinin SAĞLIKLI / DÜŞÜK / SAĞLIKSIZ güncellendiğini gör.',
              'Yanlış yapılandırılmışsa URL, zincir kimliği veya ağ seçimini düzelt.',
              'Gerekmeyen uç noktaları kapatarak quorum gürültüsünü azalt.',
            ],
            tip: `${enabledCount}/${providerCount} uç nokta etkin.`,
            done: enabledCount > 0,
          },
          {
            id: 'pr-reorder',
            kind: 'optional',
            title: 'Öncelik sırasını sürükle',
            why: 'Öncelik, yedek geçiş sırasında deneme sırasını etkiler.',
            how: [
              'Satırın solundaki tutamacı (⋮⋮) basılı tut.',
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
        title: 'Yönlendirme ve sync klavuzu',
        summary: 'Yedek geçiş politikası, tip kilitli sync ve verified konsol.',
        steps: [
          {
            id: 'rt-providers',
            kind: 'required',
            title: 'Önce yeterli bağımsız operatörü hazırla',
            why: 'Sync etkinleştirme backend’de bağımsızlık + çoğunluk (2/3) ister.',
            how: [
              'RPC uç noktalarında aynı ağ için en az 3 farklı operatör anahtarlı etkin sağlayıcı olsun.',
              'Operatör ve RPS kolonunu kontrol et; boş operatör anahtarlarını doldur.',
              'Bu adımdan sonra Yönlendirme’ye dön.',
            ],
            tip: `Bağımsız operatör: ${distinctOperators}`,
            done: distinctOperators >= 3,
            actionLabel: 'Sağlayıcılara git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'rt-policy',
            kind: 'optional',
            title: 'Yedek geçiş yönlendirme politikasını ayarla',
            why: 'Gecikme / blok geriliği eşikleri sağlıksız sağlayıcıyı eler.',
            how: [
              'Ağ politikası kartında strateji, max gecikme ve max blok geriliği değerlerini gözden geçir.',
              'Otomatik yedek geçiş açık olsun; minimum sağlıklı sağlayıcıyı quorum ihtiyacına göre ayarla.',
              'Kaydet — güncelleme zamanı kartta görünür.',
            ],
            tip: `${ctx.policies.length} politika kayıtlı.`,
            done: ctx.policies.length > 0,
          },
          {
            id: 'rt-btc',
            kind: 'required',
            title: 'Bitcoin UTXO sync’i aç (veya ETH/SOL finalized)',
            why: 'Verified tip ancak sync döngüsü quorum ürettiğinde oluşur.',
            how: [
              'Bitcoin paneli: sağlayıcı kutularından bağımsız operatörleri seç (≥3).',
              'Yoklama aralığı / toplu boyut / reorg geri bakışı ihtiyaca göre bırak veya sıkılaştır.',
              'Etkinleştir → Kaydet. Tip yüksekliği / hash / son quorum zamanı dolmaya başlamalı.',
              'ETH veya SOL kullanıyorsan finalized panelde aynı şekilde sağlayıcı seç.',
            ],
            tip: anySyncEnabled ? 'En az bir sync etkin.' : 'Henüz sync etkin değil.',
            done: anySyncEnabled,
          },
          {
            id: 'rt-bootstrap',
            kind: 'required',
            title: 'ETH/SOL bootstrap checkpoint hash gir',
            why: 'Finalized sync ilk etkinleştirmede güvenli kök hash olmadan ilerleyemez.',
            how: [
              'Finalized sync panelinde bootstrap checkpoint hash alanını bul.',
              'Güvendiğin finalized checkpoint hash’ini yapıştır (0x… / base58 ağın formatına göre).',
              'Sağlayıcı kümesini ≥3 bağımsız operatör olacak şekilde işaretle.',
              'Etkinleştir + Kaydet. Eksik bootstrap varsa durum/hata alanında uyarı görürsün.',
            ],
            tip: !bootstrapDone
              ? (finalizedEnabled.length === 0
                ? 'ETH/SOL için bootstrap gir veya yalnızca BTC sync aç.'
                : `${missingBootstrap} finalized sync bootstrap bekliyor.`)
              : (finalizedEnabled.length === 0
                ? 'BTC-only: bootstrap gerekmiyor.'
                : 'Aktif finalized sync’lerde bootstrap tamam.'),
            done: bootstrapDone,
          },
          {
            id: 'rt-console',
            kind: 'optional',
            title: 'Verified RPC konsolu ile dene',
            why: 'Admin JWT /verified-rpc çağırmaz; SERVICE token + başlık doğrulaması gerekir.',
            how: [
              'POST /api/v1/auth/service-token ile rpc:*:verify kapsamlı kısa token al.',
              'Yönlendirmedeki Verified RPC konsoluna JWT’yi yapıştır.',
              'Örnek eth_getBlockByNumber / getBlock gibi tip bağlı metodu çalıştır.',
              'Yanıt başlıklarında X-Verified-Mode / Height / Hash / Quorum’u kontrol et.',
              'Quorum yoksa fail-closed hata beklenir — bu doğru davranıştır.',
            ],
            done: syncNetworksReady(ctx),
          },
        ],
      };
    case 'networks':
      return {
        page,
        title: 'Ağlar klavuzu',
        summary: 'Katalog ağları ve bağlı uç nokta sağlığını oku.',
        steps: [
          {
            id: 'nw-bind',
            kind: 'required',
            title: 'Bir ağa sağlayıcı bağla',
            why: 'Ağ kartları ancak o ağa bağlı uç noktalarla dolar.',
            how: [
              'RPC uç noktaları → Sağlayıcı ekle.',
              'Blokzincir ağı seçiminden hedef ağı seç (ör. ETHEREUM_MAINNET).',
              'Kaydettikten sonra Ağlar’da kartın SAĞLAYICILAR sayısı artar.',
            ],
            done: providerCount > 0,
            actionLabel: 'Sağlayıcılara git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'nw-toggle',
            kind: 'optional',
            title: 'Tüm katalog ağlarını göster',
            why: 'Varsayılan yalnızca aktif ağlar; katalog genişliğini anahtar açar.',
            how: [
              'Sayfa üstündeki “Tüm ağları göster” anahtarını aç.',
              'Sağlayıcısı olmayan ağlar DEVRE DIŞI etiketiyle listelenir.',
              'İhtiyacın olan ağa uç nokta eklemek için Sağlayıcılara dön.',
            ],
            done: true,
          },
          {
            id: 'nw-health',
            kind: 'optional',
            title: 'Yükseklik, gecikme ve sağlıklı sayısını oku',
            why: 'Kartlar kontrol özetini gösterir; yönlendirme/sync kararını destekler.',
            how: [
              'Kartta SAĞLAYICILAR / SAĞLIKLI / ORT. GECİKME değerlerini oku.',
              'Gözlemlenen son zincir yüksekliği satırına bak — “bekleniyor…” ise kontrol gelmemiş.',
              'Alttaki sağlayıcı mini listede her uç noktanın yükseklik · gecikme · durum noktasını gör.',
            ],
            done: enabledCount > 0,
          },
        ],
      };
    case 'p2p':
      return {
        page,
        title: 'P2P düğümleri klavuzu',
        summary: 'İsteğe bağlı eş sayısı gözlemi — verified tip için zorunlu değil.',
        steps: [
          {
            id: 'p2p-rpc-first',
            kind: 'required',
            title: 'Önce RPC quorum’unu kur',
            why: 'Saklama seviyesi verified okumalar RPC çoğunluğu ile çalışır; P2P yedek gözlemdir.',
            how: [
              'RPC uç noktalarında ≥3 bağımsız operatör ekle ve etkinleştir.',
              'Yönlendirmede ilgili sync’i aç.',
              'Sonra P2P yoklayıcıyı isteğe bağlı etkinleştir.',
            ],
            done: distinctOperators >= 3,
            actionLabel: 'Sağlayıcılara git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'p2p-toggle',
            kind: 'optional',
            title: 'P2P yoklayıcıyı yönet',
            why: 'Eş sayısı / best-block sapması ek sinyal verir.',
            how: [
              ctx.isAdmin
                ? 'Yönetici kontrollerinden P2P yoklayıcıyı aç/kapat.'
                : 'Görüntüleyici hesabı salt okunur — değişiklik için yönetici gerekir.',
              'Eş sayısı anomalisi görürsen önce RPC sağlığı ve sync gözlemine bak.',
              'P2P kapalı olsa bile verified RPC çalışmaya devam eder.',
            ],
            done: true,
          },
        ],
      };
    case 'nodes':
      return {
        page,
        title: 'Düğüm izleme klavuzu',
        summary: 'Sağlık skorları ve sync gözlem zaman çizelgesi.',
        steps: [
          {
            id: 'nd-data',
            kind: 'required',
            title: 'İzlenecek veriyi hazırla',
            why: 'Sağlayıcı ve sync olmadan izleme boş kalır.',
            how: [
              'En az bir etkin sağlayıcı ekle.',
              'Yönlendirmede sync’i aç ki gözlem satırları aksın.',
              'Bu sayfaya dönüp Yenile ile güncelle.',
            ],
            done: providerCount > 0,
            actionLabel: 'Sağlayıcılara git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'nd-health',
            kind: 'optional',
            title: 'SAĞLIKSIZ / YANLIŞ YAPILANDIRILMIŞ ayıkla',
            why: 'Düşük sağlık skoru yönlendirme seçimini ve quorum adaylığını bozar.',
            how: [
              'Sağlayıcı sağlık listesinde durum ve hata mesajını oku.',
              'YANLIŞ YAPILANDIRILMIŞ → URL / zincir kimliği / ağ uyumsuzluğunu düzelt.',
              'SAĞLIKSIZ → gecikme, gerilik veya sağlayıcı kesintisi; devre dışı bırak veya değiştir.',
              'Düzeltince skorun yükselmesini bekle veya Yenile’ye bas.',
            ],
            done: enabledCount > 0,
          },
          {
            id: 'nd-mismatch',
            kind: 'optional',
            title: 'UYUŞMAZLIK / ANLAŞMAZLIK tara',
            why: 'Quorum bozulursa tip fail-closed kalır; kök neden burada görünür.',
            how: [
              'Gözlem zaman çizelgesinde karar kolonunu filtrele: EŞLEŞME dışı satırlar.',
              'Aynı yükseklikte farklı hash → operatör sapması veya bayat düğüm.',
              'HATA satırlarında hata kodu / gecikmeye bak.',
              'Kötü sağlayıcıyı sync sağlayıcı kümesinden çıkar veya düzelt.',
            ],
            done: anySyncEnabled,
          },
        ],
      };
    case 'operations':
      return {
        page,
        title: 'Operasyonlar ve denetim klavuzu',
        summary: 'Sync döngüsü ve operasyonel olayların denetim kaydı.',
        steps: [
          {
            id: 'op-sync',
            kind: 'required',
            title: 'Denetim üreten sync’i aç',
            why: 'Sync döngüleri BİLGİ/UYARI/HATA olayları basar; kapalıysa kayıt boş kalır.',
            how: [
              'Yönlendirmede UTXO veya finalized sync’i etkinleştir + kaydet.',
              'Birkaç yoklama aralığı bekle.',
              'Operasyonlar’da kategori / olay tipi / ağ kodu satırlarının aktığını gör.',
            ],
            tip: ctx.operationalEvents ? `${ctx.operationalEvents} olay kayıtlı.` : 'Henüz olay yok.',
            done: ctx.operationalEvents > 0 || anySyncEnabled,
            actionLabel: 'Yönlendirmeye git',
            action: { type: 'goto', page: 'routing' },
          },
          {
            id: 'op-filter',
            kind: 'optional',
            title: 'HATA / UYARI olaylarını incele',
            why: 'Fail-closed ve quorum kaybı nedenleri önem derecesiyle ayrılır.',
            how: [
              'Önem kolonu HATA / UYARI olan satırları bul.',
              'sonuç, hata kodu, aktif sağlayıcı / gerekli anlaşma alanlarını oku.',
              'Kök neden sağlayıcı veya sync yapılandırmasıysa ilgili sayfaya dönüp düzelt.',
              'BİLGİ satırları normal döngü kanıtıdır — silme.',
            ],
            done: ctx.operationalEvents > 0,
          },
        ],
      };
    case 'analytics':
      return {
        page,
        title: 'Analitik klavuzu',
        summary: 'Ağ geçidi trafiği, yedek geçiş ve 24s sağlık geçmişi.',
        steps: [
          {
            id: 'an-traffic',
            kind: 'required',
            title: 'Ölçüm için sağlayıcı / trafik hazırla',
            why: 'Analitik, kontroller ve ağ geçidi isteklerinden beslenir.',
            how: [
              'Etkin sağlayıcılar ekle — sağlık kontrolü skor üretir.',
              'SERVICE JWT ile /verified-rpc veya ağ geçidi üzerinden istek at.',
              '24s özet kartlarında istek / başarı / yedek geçiş güncellenir.',
            ],
            tip:
              ctx.analyticsRequests && ctx.analyticsRequests > 0
                ? `Son 24s: ${ctx.analyticsRequests} istek.`
                : 'Henüz ağ geçidi isteği yok; kontroller yine skor üretir.',
            done: providerCount > 0,
            actionLabel: 'Sağlayıcılara git',
            action: { type: 'goto', page: 'providers' },
          },
          {
            id: 'an-failover',
            kind: 'optional',
            title: 'Yedek geçiş oranını yorumla',
            why: 'Yüksek yedek geçiş kötü sağlık veya sıkı politika demektir.',
            how: [
              'Özette yedek geçiş istekleri / başarı oranına bak.',
              'Sağlayıcı kırılım tablosunda deneme ve başarıları karşılaştır.',
              'Kötü sağlayıcıyı kapat veya gecikme/gerilik eşiklerini Yönlendirmede gevşet/sıkılaştır.',
            ],
            done: true,
          },
          {
            id: 'an-history',
            kind: 'optional',
            title: '24s sağlık geçmişini oku',
            why: 'Trend, tekil sıçrama ile kalıcı bozulmayı ayırır.',
            how: [
              'Geçmiş grafiğinde sağlıklı / düşük / sağlıksız dilimleri oku.',
              'Düşüş anını Operasyonlar / Alarmlar zaman damgasıyla eşleştir.',
              'Kalıcı düşüşte Düğüm izlemeden kök nedeni bul.',
            ],
            done: true,
          },
        ],
      };
    case 'alerts':
      return {
        page,
        title: 'Alarmlar klavuzu',
        summary: 'Aktif olayları kök nedenine indir.',
        steps: [
          {
            id: 'al-read',
            kind: 'optional',
            title: 'Alarm satırını oku',
            why: 'Önem, sağlayıcı, ağ ve mesaj kök nedeni işaret eder.',
            how: [
              'AKTİF satırları üstte / öne çıkan önem ile tara.',
              'sağlayıcı adı + ağ kodu + mesaj üçlüsünü not et.',
              'oluşturulma / son görülme ile tekrarlayan mı tek seferlik mi ayır.',
            ],
            tip: activeAlerts ? `${activeAlerts} aktif alarm.` : 'Aktif alarm yok.',
            done: true,
          },
          {
            id: 'al-fix',
            kind: 'required',
            title: 'Kök nedeni gider',
            why: 'Alarmlar kendiliğinden “çözülmez”; sağlayıcı/sync düzelince çözülür.',
            how: [
              'Sağlık / hız sınırı ise Sağlayıcılarda uç noktayı düzelt veya kapat.',
              'Sync / quorum ise Yönlendirme + Düğüm izlemede gözleme bak.',
              'Düzeltmeden sonra Yenile; durum AKTİF → Çözüldü olmalı.',
              'Tekrarlıyorsa yoklama aralığı veya sağlayıcı kümesini gözden geçir.',
            ],
            done: activeAlerts === 0,
            actionLabel: 'Sağlayıcılara git',
            action: { type: 'goto', page: 'providers' },
          },
        ],
      };
    case 'settings':
      return {
        page,
        title: 'Ayarlar klavuzu',
        summary: 'Tema, dil ve aktivasyon klavuzu.',
        steps: [
          {
            id: 'st-setup',
            kind: 'required',
            title: 'Boş sistemde aktivasyonu bitir',
            why: 'Sağlayıcı yoksa verified yığın çalışmaz; aktivasyon klavuzu yolu gösterir.',
            how: [
              'Hesap bölümünde Kontrol listesini aç’a bas.',
              'Sağlayıcı ekle → operatör/RPS → sync → SERVICE JWT adımlarını İleri ile geç.',
              'Düğmeler ilgili formu/sayfayı açar; iş bitince Genel bakışa dön.',
            ],
            tip: providerCount === 0 ? 'Hâlâ sağlayıcı yok.' : 'Temel kurulum tamam.',
            done: providerCount > 0,
            actionLabel: 'Aktivasyon klavuzu',
            action: { type: 'replay-setup' },
          },
          {
            id: 'st-theme',
            kind: 'optional',
            title: 'Temayı değiştir',
            why: 'Açık/koyu tercihi bu cihazda saklanır.',
            how: [
              'Görünüm kartında Açık veya Koyu seç.',
              'Önizleme kutusu seçimi doğrular; sayfa anında yenilenir.',
            ],
            done: true,
          },
          {
            id: 'st-lang',
            kind: 'optional',
            title: 'Dili değiştir',
            why: 'Arayüz metinleri EN/TR arasında geçer.',
            how: [
              'Dil seçiminden İngilizce veya Türkçe seç.',
              'Menü, başlık ve form etiketlerinin güncellendiğini kontrol et.',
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
              <b>sayfa<span>klavuzu</span></b>
              <small>ADIM ADIM</small>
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
          <button className="setup-close icon-button" onClick={finish} aria-label="Sayfa klavuzunu kapat">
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
