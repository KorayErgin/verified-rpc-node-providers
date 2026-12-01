# Unified Custody Infrastructure

Kurumsal blockchain RPC sağlayıcılarını tek bir kontrol düzlemi altında yöneten, provider
yanıtlarını doğrulayan ve yalnız doğrulanmış zincir verisini standart JSON-RPC arayüzüyle sunan
Spring Boot + React uygulamasıdır.

Bu sistem bir cüzdan veya imzalama servisi değildir. Private key, seed, nonce ownership veya
transaction signing sorumluluğu taşımaz. Temel amacı RPC bağlantılarını yönetmek, provider
bağımlılığını azaltmak, zincir verisini ağın özelliklerine uygun şekilde doğrulamak ve operasyonel
kanıt üretmektir.

## İçindekiler

- [Temel özellikler](#temel-özellikler)
- [Güvenlik modeli](#güvenlik-modeli)
- [Desteklenen ağlar](#desteklenen-ağlar)
- [Mimari](#mimari)
- [Hızlı kurulum](#hızlı-kurulum)
- [İlk konfigürasyon](#ilk-konfigürasyon)
- [Provider konfigürasyonu](#provider-konfigürasyonu)
- [Bitcoin verified RPC](#bitcoin-verified-rpc)
- [Ethereum ve Solana verified RPC](#ethereum-ve-solana-verified-rpc)
- [Servis token ve RPC kullanımı](#servis-token-ve-rpc-kullanımı)
- [Normal proxy, quorum verify ve verified RPC farkı](#normal-proxy-quorum-verify-ve-verified-rpc-farkı)
- [RPS ve 429 yönetimi](#rps-ve-429-yönetimi)
- [Transaction broadcast](#transaction-broadcast)
- [Ekran görüntüleri](#ekran-görüntüleri)
- [UI ekranları](#ui-ekranları)
- [Audit, log ve hassas veri güvenliği](#audit-log-ve-hassas-veri-güvenliği)
- [P2P gateway](#p2p-gateway)
- [Ortam değişkenleri](#ortam-değişkenleri)
- [Yerel geliştirme](#yerel-geliştirme)
- [Testler](#testler)
- [API özeti](#api-özeti)
- [Sorun giderme](#sorun-giderme)
- [Üretim kontrol listesi](#üretim-kontrol-listesi)
- [Bilinen sınırlar](#bilinen-sınırlar)

## Temel özellikler

- Birden fazla RPC provider’ı ağ bazında yönetme.
- Provider enable/disable, öncelik, operatör ve sözleşmesel RPS konfigürasyonu.
- HTTP(S) ve WS(S) RPC erişimi.
- Ağ kimliği, yükseklik, finalized head, gecikme ve sağlık kontrolleri.
- Read-only RPC için öncelik tabanlı failover.
- İsteğe bağlı canlı quorum doğrulama API’si.
- Bitcoin Mainnet, Testnet3 ve Testnet4 için bağımsız header/PoW doğrulaması.
- Ethereum Mainnet, Sepolia ve Hoodi için finalized checkpoint quorum.
- Solana Mainnet ve Devnet için finalized slot/block quorum.
- Canonical checkpoint veritabanı ve fail-closed verified RPC.
- Custody için şeffaf custom read verified RPC (`/verified-rpc`: tip store + request-time quorum).
- Provider observation, mismatch, hata ve quorum audit kayıtları.
- Hassas veri içermeyen operasyonel event kayıtları.
- Provider bazlı RPS koruması ve adaptif HTTP 429 recovery.
- Idempotent transaction broadcast ve belirsiz sonuç reconciliation.
- Admin ve read-only kullanıcı rolleri.
- Kısa ömürlü, scope bazlı service JWT’leri.
- Provider, routing, quorum, node monitoring, audit, analytics ve alert UI ekranları.
- Opsiyonel UTXO P2P TCP gateway.

## Güvenlik modeli

### Fail-closed yaklaşımı

Doğruluk zincir ilerlemesinden önceliklidir:

- Gerekli quorum oluşmazsa canonical checkpoint ilerlemez.
- Provider’lar farklı veri döndürürse çoğunluk koşulu sağlanmadan veri kabul edilmez.
- Tek provider yanıtı verified veri olarak kullanılmaz.
- `latest`, `confirmed` veya normal proxy cevabına otomatik downgrade yapılmaz.
- Doğrulanmamış block/slot veya custom read sonucu verified RPC’de yokmuş / error gibi davranır.
- Son doğrulanmış checkpoint korunur; stale sınırı aşıldığında verified tip servisi hata döndürür.

### Provider bağımsızlığı

Ethereum ve Solana için policy’de üç **bağımsız operatör** configure edilir; runtime’da biri
düşerse kalan iki operator majority (`2/2`) ile sync/verified-RPC devam eder.

Her provider’a bir `operatorKey` atanır:

```text
quicknode
alchemy
chainstack
```

Aynı şirketin farklı URL’leri aynı `operatorKey` değerini kullanmalıdır. Aynı operatörden gelen
birden fazla endpoint yalnız bir quorum oyu alır.

Üç bağımsız operatör kullanıldığında eşik strict majority `2/3`’tür. Bir provider:

- cevap vermezse,
- rate limit’e girerse,
- stale veya unhealthy olursa,

diğer iki operator anlaşırsa ilerleme devam eder. Hiçbir değer majority’ye ulaşmazsa
Ethereum/Solana canonical checkpoint ilerlemesi durur.

Eşik:

```text
M = max(2, floor(N / 2) + 1)
```

Örnekler:

```text
2 operatör -> 2/2
3 operatör -> 2/3
4 operatör -> 3/4
5 operatör -> 3/5
7 operatör -> 4/7
```

### Ağ bazlı doğrulama

Bitcoin tarafında provider quorum’una ek olarak header kriptografik ve konsensüs kurallarıyla yerel
olarak doğrulanır. Ethereum ve Solana standart RPC’leri aynı seviyede bağımsız state proof
sağlamadığı için bu ağlarda güvenlik modeli bağımsız operatör quorum’u, finalized commitment ve
zincir sürekliliğidir.

## Desteklenen ağlar

Verified canonical sync:

- `BITCOIN_MAINNET`
- `BITCOIN_TESTNET3`
- `BITCOIN_TESTNET4`
- `ETHEREUM_MAINNET`
- `ETHEREUM_SEPOLIA`
- `ETHEREUM_HOODI`
- `SOLANA_MAINNET`
- `SOLANA_DEVNET`

Normal proxy ve sağlık adaptörü kataloğunda ayrıca:

- `BITCOIN_SIGNET`
- `DOGECOIN_MAINNET`
- `LITECOIN_MAINNET`
- `BASE_MAINNET`
- `AVALANCHE_C_MAINNET`
- `XRPL_MAINNET`
- `CARDANO_MAINNET`
- `POLKADOT_MAINNET`

Canonical ağ kimlikleri otomatik kontrol edilir. Örnekler:

```text
Ethereum Mainnet: 0x1
Ethereum Sepolia: 0xaa36a7
Ethereum Hoodi:   0x88bb0
Solana Mainnet:   5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d
Solana Devnet:    EtWTRABZaYq6iMfeYKouRu166VU2xqa1
```

## Mimari

```text
Custody / Core System
        |
        | scoped JWT
        v
Unified RPC Gateway
        |
        +-- /rpc/{network}             normal proxy + failover
        +-- /api/v1/verify/{network}   request-time provider quorum
        +-- /verified-rpc/{network}    tip store + tip-pinned request-time quorum
        |
        +-- Provider health / routing / RPS limiter
        +-- Bitcoin header synchronizer
        +-- Ethereum/Solana finalized synchronizer
        +-- Audit / alerts / analytics
        |
        v
Independent contracted RPC providers
```

Backend:

- Java 17+
- Spring Boot
- Spring Security + JWT
- Spring Data JPA
- Flyway
- PostgreSQL; yerel geliştirmede H2

Frontend:

- React
- TypeScript
- Vite

## Hızlı kurulum

### Gereksinimler

Compose kullanımı için:

- Docker
- Docker Compose

Compose olmadan geliştirme için:

- Java 17+
- Maven
- Node.js 20+
- npm

### 1. Ortam dosyasını oluşturun

```bash
cp .env.example .env
```

`.env` içindeki örnek secret ve şifreleri değiştirin:

```dotenv
JWT_SECRET=replace-with-at-least-32-random-bytes
BOOTSTRAP_ADMIN_PASSWORD=replace-with-a-strong-admin-password
BOOTSTRAP_VIEWER_PASSWORD=replace-with-a-strong-viewer-password
SERVICE_CLIENT_ID=custody-core
SERVICE_CLIENT_SECRET=replace-with-a-long-random-service-secret
P2P_GATEWAY_ENABLED=false
```

`JWT_SECRET` en az 32 byte olmalıdır.

Bootstrap kullanıcıları yalnız kullanıcı tablosu boşken oluşturulur. İlk çalıştırmadan sonra environment
değerini değiştirmek mevcut kullanıcı şifresini otomatik değiştirmez.

### 2. Servisleri başlatın

```bash
docker compose up --build
```

Arka planda çalıştırmak için:

```bash
docker compose up --build -d
```

Durum kontrolü:

```bash
docker compose ps
curl http://localhost:8080/actuator/health
```

Adresler:

```text
UI:      http://localhost:5173
Backend: http://localhost:8080
```

### 3. İlk giriş

Fresh database için kullanıcılar:

```text
admin
viewer
```

Şifreler `.env` içindeki bootstrap değerleridir.

- `admin`: provider, routing ve sync policy değiştirebilir.
- `viewer`: kontrol düzlemini read-only görüntüler.

## İlk konfigürasyon

Önerilen ilk kurulum sırası:

1. Admin olarak giriş yapın.
2. Her ağ için üç farklı şirketten provider ekleyin.
3. Her provider’a doğru ve aynı şirket içinde tutarlı `operatorKey` verin.
4. Provider sözleşmesindeki RPS limitini `maxRps` olarak girin.
5. Provider’ların `HEALTHY` ve doğru chain identity ile görünmesini bekleyin.
6. Routing ekranından ilgili verified sync policy’sini açın.
7. Ethereum/Solana için üç bağımsız operatörü seçin; UI `2/3` göstermelidir.
8. Bitcoin için de en az üç provider seçin; UI configure’da `2/3`, bir node düşünce runtime `2/2` olur.
9. İlk quorum ve canonical checkpoint oluşana kadar status ekranını izleyin.
10. Service token alın ve `/verified-rpc/{networkCode}` çağrısını test edin.
11. Operations & Audit ekranında provider observation kayıtlarını kontrol edin.

## Provider konfigürasyonu

### UI üzerinden provider ekleme

**RPC endpoints** ekranından **Add provider** seçin.

Gerekli alanlar:

- Provider adı.
- Ağ kodu.
- RPC endpoint URL’si.
- Independent operator key.
- Sözleşmesel RPS limiti.
- Gerekliyse batch, archive, debug ve WebSocket capability bilgileri.

Ethereum ve Solana provider’larında `operatorKey` zorunludur.

### API üzerinden provider ekleme

Admin JWT ile:

```bash
curl -X POST http://localhost:8080/api/v1/providers \
  -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Provider A Ethereum",
    "networkCode": "ETHEREUM_MAINNET",
    "rpcUrl": "https://rpc.example.invalid/secret-path",
    "priority": 1,
    "operatorKey": "provider-a",
    "maxRps": 75,
    "archiveCapable": true,
    "debugCapable": false,
    "batchCapable": true,
    "webSocketCapable": false,
    "maxRequestBytes": 1048576
  }'
```

Gerçek credentials veya endpoint URL’lerini dokümana, ticket’a ve loglara koymayın.

### Mevcut provider’ın operatörünü değiştirme

UI’daki provider action üzerinden veya:

```bash
curl -X PATCH http://localhost:8080/api/v1/providers/42/operator-key \
  -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"operatorKey":"provider-a"}'
```

### RPS limitini değiştirme

```bash
curl -X PATCH http://localhost:8080/api/v1/providers/42/max-rps \
  -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"maxRps":75}'
```

Desteklenen aralık `1..10000` RPS’tir.

### Provider enable/disable

```bash
curl -X PATCH http://localhost:8080/api/v1/providers/42/enabled \
  -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"enabled":false}'
```

## Bitcoin verified RPC

### Doğrulanan kurallar

Bitcoin canonical header synchronizer:

- `getblockcount`
- `getblockhash(height)`
- `getblockheader(hash, false)`

çağrılarını provider’lara paralel gönderir.

Quorum sonrası yerel olarak:

- raw header codec,
- header hash eşleşmesi,
- parent linkage,
- SHA-256d proof-of-work,
- target ve difficulty,
- difficulty retarget,
- median-time-past,
- timestamp,
- cumulative chainwork

doğrulanır.

Testnet3 minimum-difficulty kuralı ve Testnet4 BIP94 davranışı desteklenir.

### Bitcoin quorum

Aktif ve sağlıklı seçili provider sayısı `N` için:

```text
M = max(2, floor(N / 2) + 1)
```

Örnek:

```text
1 aktif -> 2/1, ilerleme yok
2 aktif -> 2/2
3 aktif -> 2/3
4 aktif -> 3/4
```

Bitcoin’de provider quorum’una ek olarak PoW bağımsız doğrulandığı için Ethereum/Solana’dan farklı eşik
uygulanır.

### Bitcoin policy API

```bash
curl -X PUT http://localhost:8080/api/v1/utxo-sync/BITCOIN_MAINNET \
  -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{
    "enabled": true,
    "pollIntervalMs": 15000,
    "batchSize": 25,
    "reorgLookback": 12,
    "staleAfterMs": 60000,
    "providerIds": [11, 12, 13]
  }'
```

Status:

```bash
curl -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  http://localhost:8080/api/v1/utxo-sync/BITCOIN_MAINNET
```

Observation:

```bash
curl -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  "http://localhost:8080/api/v1/utxo-sync/BITCOIN_MAINNET/observations?limit=50"
```

### Bitcoin verified metodları

Canonical store:

```text
getblockcount
getbestblockhash
getblockhash
getblockheader
```

Request-time (Option-1 bind): `gettxoutproof`, `getrawtransaction`, verbose `getblock`.
UTXO spentness (`gettxout`) ve hex `getblock` fail-closed.

## Ethereum ve Solana verified RPC

### Majority quorum

Minimum iki sağlıklı bağımsız oy gerekir. Üç operator konfigürasyonunda eşik:

```text
2/3
```

Bir node kaybolursa kalan iki operator anlaşırsa `2/2` ile devam edilir.

### Ethereum doğrulanan metadata

- block number
- block hash
- parent hash
- timestamp
- state root
- transactions root
- receipts root
- varsa withdrawals root

Yalnız `finalized` tag kullanılır; `latest` fallback yoktur.

Desteklenen verified Ethereum ağları:

```text
ETHEREUM_MAINNET
ETHEREUM_SEPOLIA
ETHEREUM_HOODI
```

### Solana doğrulanan metadata

- finalized slot
- blockhash
- previousBlockhash
- parentSlot
- blockHeight
- blockTime

Skipped slot’lar açıkça işlenir. Sistem `slot - 1` varsaymaz; `parentSlot` zincirini takip eder.
`confirmed` ve `processed` fallback yoktur.

Desteklenen verified Solana ağları:

```text
SOLANA_MAINNET
SOLANA_DEVNET
```

### Ethereum/Solana policy API

Ethereum örneği:

```bash
curl -X PUT http://localhost:8080/api/v1/chain-sync/ETHEREUM_MAINNET \
  -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{
    "enabled": true,
    "pollIntervalMs": 15000,
    "batchSize": 25,
    "staleAfterMs": 60000,
    "providerIds": [21, 22, 23]
  }'
```

Solana örneği:

```bash
curl -X PUT http://localhost:8080/api/v1/chain-sync/SOLANA_MAINNET \
  -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{
    "enabled": true,
    "pollIntervalMs": 15000,
    "batchSize": 100,
    "staleAfterMs": 60000,
    "providerIds": [31, 32, 33]
  }'
```

Status ve observations:

```bash
curl -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  http://localhost:8080/api/v1/chain-sync/ETHEREUM_MAINNET

curl -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  "http://localhost:8080/api/v1/chain-sync/ETHEREUM_MAINNET/observations?limit=50"
```

### Ethereum verified metodları

```text
eth_blockNumber
eth_getBlockByNumber
eth_getBlockByHash
```

### Solana verified metodları

```text
getSlot
getBlockHeight
getBlock
```

## Servis token ve RPC kullanımı

### Service token alın

```bash
curl -X POST http://localhost:8080/api/v1/auth/service-token \
  -H "Content-Type: application/json" \
  -d '{
    "clientId": "custody-core",
    "clientSecret": "replace-with-your-service-secret"
  }'
```

Response:

```json
{
  "accessToken": "eyJ...",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "scopes": [
    "rpc:*:read",
    "rpc:*:broadcast",
    "rpc:*:verify"
  ]
}
```

Service token 15 dakika geçerlidir.

### Bitcoin verified RPC çağrısı

```bash
curl -X POST http://localhost:8080/verified-rpc/BITCOIN_MAINNET \
  -H "Authorization: Bearer ${SERVICE_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{
    "jsonrpc": "2.0",
    "id": 1,
    "method": "getblockcount",
    "params": []
  }'
```

### Ethereum verified RPC çağrısı

```bash
curl -X POST http://localhost:8080/verified-rpc/ETHEREUM_MAINNET \
  -H "Authorization: Bearer ${SERVICE_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{
    "jsonrpc": "2.0",
    "id": 1,
    "method": "eth_getBlockByNumber",
    "params": ["finalized", false]
  }'
```

### Solana verified RPC çağrısı

```bash
curl -X POST http://localhost:8080/verified-rpc/SOLANA_MAINNET \
  -H "Authorization: Bearer ${SERVICE_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{
    "jsonrpc": "2.0",
    "id": 1,
    "method": "getSlot",
    "params": [{"commitment":"finalized"}]
  }'
```

### Custody custom read (şeffaf verified RPC)

Aynı `/verified-rpc/{network}` endpoint’i custom read method’larını da kabul eder.
Quorum sağlanırsa raw JSON-RPC `result` döner:

```bash
curl -X POST http://localhost:8080/verified-rpc/ETHEREUM_MAINNET \
  -H "Authorization: Bearer ${SERVICE_TOKEN}" \
  -H "Content-Type: application/json" \
  -H "X-Correlation-Id: custody-deposit-42" \
  -d '{
    "jsonrpc": "2.0",
    "id": "custody-42",
    "method": "eth_getTransactionReceipt",
    "params": ["0xabc..."]
  }'
```

```bash
curl -X POST http://localhost:8080/verified-rpc/BITCOIN_MAINNET \
  -H "Authorization: Bearer ${SERVICE_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{
    "jsonrpc": "2.0",
    "id": 7,
    "method": "getrawtransaction",
    "params": ["txid", true]
  }'
```

Broadcast için `/rpc/{network}` kullanın; verified endpoint yazma işlemini bilerek reddeder.

Verified response header’ları:

```text
X-Verified-Mode
X-Request-Id
X-Verified-Height
X-Verified-Hash
X-Verified-Quorum
X-Verified-At
X-Verified-Finality
```

`X-Verified-Mode` değerleri: `canonical-store`, `request-time-quorum`, `rejected`.
`X-Verified-Finality` Ethereum/Solana canonical cevaplarında `provider-quorum-finalized` değerini taşır.

## Normal proxy, quorum verify ve verified RPC farkı

### `/rpc/{networkCode}`

- Standart JSON-RPC proxy’dir.
- Priority sırasındaki uygun provider’a gider.
- Güvenli read metodlarında transport hatası sonrası failover yapabilir.
- Broadcast istekleri otomatik tekrar edilmez.
- Her cevap canonical olarak doğrulanmış sayılmaz.

### `/api/v1/verify/{networkCode}`

- Read-only isteği uygun provider’lara paralel yollar.
- Sync ağlarında `/verified-rpc` ile aynı provider seti / operator / canlı eşik kurallarını kullanır.
- Deterministic sonuçlarda canonical JSON digest karşılaştırır.
- Latest height metodlarında policy lag toleransını uygular.
- Request-time doğrulama yapar.
- `VERIFIED`, `DISAGREEMENT` veya `INSUFFICIENT_QUORUM` envelope döndürür.

### `/verified-rpc/{networkCode}`

Custody için şeffaf doğrulanmış JSON-RPC uç noktasıdır.

- Tip / finalized method’ları canonical store’dan cevaplar.
- Diğer izinli **read** method’ları request-time multi-provider quorum ile doğrular.
- Ethereum `latest/safe/pending/finalized` tag’leri verified tip yüksekliğine pinlenir.
- Solana commitment zorla `finalized` yapılır.
- Volatile method’lar (`eth_gasPrice`, mempool vb.) reddedilir (`-32020`).
- Checkpoint root/slot’a bağlanamayan method’lar fail-closed reddedilir (`-32031` `UNBOUND_METHOD_NOT_ALLOWED`):
  `eth_call`, `eth_estimateGas`, `eth_getLogs`, `gettxout`, Solana account/balance/program
  okumaları, `getSignatureStatuses`, `simulateTransaction` vb.
- Batch istekler item bazında işlenir; custom read’ler fallthrough alır.
- Historical Eth/Solana read’ler `archiveCapable` provider ister; tip stale olsa da yürüyebilir.
- Tip-pin’li read’ler stale tip’te fail-closed olur.
- Confirmation-sensitive read’ler (`getrawtransaction`, receipt, `getTransaction`) fresh tip ister.
- **Trust model (verified-RPC):** yalnız sync-supported ağlar (BTC main/testnet3/4, ETH main/sepolia/hoodi,
  SOL main/devnet). Diğer network kodları `-32031 VERIFIED_RPC_NETWORK_NOT_SUPPORTED`.
  Strict majority (3’te **2/3**, runtime 2 healthy → **2/2**) + bootstrap. Light-client / UTXO set /
  Solana account proof / signing-policy yok.
- Bitcoin: create+admin ≥3 distinct `operatorKey`; PATCH cannot collapse sync below 3 operators;
  runtime blank keys excluded; header sync majority + `onePerOperator`.
  Store methods never fall through on miss. Confirm: `gettxoutproof` + `getrawtransaction`
  (txid=hash(raw) + proof; verbose vout bind, vin stripped, exact sats).
  `getblock` verbose: merkle + full-tx `hex`→txid. Hex `getblock` / `gettxout` fail-closed.
- Ethereum sync: header seal `keccak(rlp(header)) == hash` → `stateRoot`/`receiptsRoot`/`transactionsRoot`
  tip hash’e kilitlenir.
- Ethereum receipt/tx: `receiptsRoot` recomputed (EIP-2718 dahil); receipt trie alanları eşleşir,
  trie-dışı alanlar strip edilir. Tx JSON → raw keccak + sender recovery + to/value/input/nonce/gas/
  fee/chainId/type bind; index method’ları receipt `transactionIndex` ile zorlanır.
  Block read’ler header seal + roots; `fullTx` object body unbound deny.
  Balance/nonce/code/storage/`eth_getProof` ↔ **istek bloğunun** sealed `stateRoot`’u.
- Solana: sync full tx details → `signaturesCommitment` + `transactionsCommitment` (message fingerprint);
  `getTransaction` message + meta (err/status/fee/balances/…) block tx ile eşler.
  `getSlot`/`getBlockHeight` tip’e bind; `getGenesisHash` canonical identity’ye pin.
  Store method miss fallthrough yok. Consecutive skip ≤32. Account/balance/version/epoch unbound deny.
- Identity: `eth_chainId`/`net_version` canonical chain id’ye pin; `web3_clientVersion` deny.
- Secondary proofs (gettxoutproof / eth_getProof / getBlock) sync quorum setini yeniden kullanır
  (ayrı proof seti yok; tip honesty varsayımı).
- Eth/Sol ilk tip için `bootstrapCheckpointHash` zorunludur.
- Başarıda raw JSON-RPC `result` döner; wrapper envelope yoktur.
- Quorum yoksa veya provider’lar anlaşamazsa fail-closed JSON-RPC `error` döner.
- Broadcast, subscription ve node-admin method’ları reddedilir (`/rpc` kullanın).
- Sync provider seti + canlı sync eşiği (`N` healthy’ye göre) uygulanır.
- Ethereum/Solana’da operator-aware (bir operatör = bir oy) doğrulama kullanılır.
- Response header: `X-Verified-Mode=canonical-store|request-time-quorum|rejected`.

## RPS ve 429 yönetimi

Her provider için `maxRps`, provider sözleşmesindeki toplam limittir.

Sistem normal durumda en fazla `%80` kullanır:

```text
maxRps = 75
uygulama bütçesi = 60 RPS
reserved kapasite = 15 RPS
```

Bu bütçe şu trafiklerin tamamı tarafından paylaşılır:

- normal proxy,
- request-time verification,
- canonical synchronization,
- health-check,
- broadcast reconciliation.

Yerel limit aşılırsa upstream’e gitmeden `LOCAL_RATE_LIMITED` oluşur.

Upstream HTTP 429 davranışı:

1. `Retry-After` varsa uygulanır.
2. Header yoksa 60 saniye cooldown başlar.
3. Tekrarlayan 429 için otomatik backoff `60 -> 120 -> 180 saniye` olur.
4. Otomatik cooldown sırasında dakikada bir recovery probe yapılabilir.
5. Başarılı probe cooldown’u anında temizler.
6. Provider bir dakika boyunca `%25` RPS ile kontrollü ramp-up yapar.
7. Sonra normal `%80` bütçesine döner.
8. Açık `Retry-After` değerleri en fazla 15 dakikaya kadar korunur.

Cooldown state veritabanında saklanır. Rate limit veri mismatch olarak değerlendirilmez. Provider
geçici olarak routing/quorum dışında kalır.

Üç provider’lı Ethereum/Solana `2/3` policy’sinde tek provider cooldown’a girerse kalan iki
operator anlaşmaya devam ettiği sürece canonical ilerleme sürer. İki operator birden düşerse
ilerleme durur; recovery sonrası cursor’dan catch-up yapılır, ara block/slot atlanmaz.

Uygulama RPS sayacı instance-local’dir. Birden fazla backend instance aynı provider kotasını
paylaşacaksa Redis veya eşdeğer distributed limiter eklenmelidir.

## Transaction broadcast

Broadcast metodlarında `X-Idempotency-Key` zorunludur:

```bash
curl -X POST http://localhost:8080/rpc/ETHEREUM_MAINNET \
  -H "Authorization: Bearer ${SERVICE_TOKEN}" \
  -H "Content-Type: application/json" \
  -H "X-Idempotency-Key: withdrawal-2026-000001" \
  -H "X-Transaction-Hash: 0xexpectedhash" \
  -d '{
    "jsonrpc": "2.0",
    "id": 1,
    "method": "eth_sendRawTransaction",
    "params": ["0xsignedtransaction"]
  }'
```

Outcome:

- `ACCEPTED`: provider başarı cevabı verdi.
- `REJECTED`: provider JSON-RPC error döndürdü.
- `UNKNOWN`: dispatch sonrası transport sonucu belirsiz; kör retry yapılmamalıdır.

Header:

```text
X-Broadcast-Outcome
```

Status sorgusu:

```bash
curl -H "Authorization: Bearer ${SERVICE_TOKEN}" \
  "http://localhost:8080/api/v1/broadcasts/withdrawal-2026-000001?networkCode=ETHEREUM_MAINNET"
```

Reconciliation:

```bash
curl -X POST \
  -H "Authorization: Bearer ${SERVICE_TOKEN}" \
  "http://localhost:8080/api/v1/broadcasts/withdrawal-2026-000001/reconcile?networkCode=ETHEREUM_MAINNET"
```

## Ekran görüntüleri

Aşağıdaki görseller yerel boş sistem üzerinden alınmıştır (Türkçe UI, mock provider yok).

### Giriş

![Giriş ekranı](docs/screenshots/01-login.png)

### Aktivasyon klavuzu

Boş kontrol düzleminde admin girişinde açılan adım adım aktivasyon sihirbazı. Sol listede tamamlanma durumu, sağda **Neden** / **Nasıl yapılır** anlatımı görünür.

![Aktivasyon klavuzu](docs/screenshots/02-activation-wizard.png)

### Genel bakış

Aktivasyon ilerleme kartı, bekleyen adım rozetleri ve altyapı özeti.

![Genel bakış](docs/screenshots/03-overview.png)

### RPC uç noktaları

![RPC uç noktaları](docs/screenshots/04-providers.png)

### Yönlendirme / verified sync

![Yönlendirme politikaları](docs/screenshots/05-routing.png)

### Düğüm izleme

![Düğüm izleme](docs/screenshots/06-node-monitoring.png)

### Operasyonlar ve denetim

![Operasyonlar ve denetim](docs/screenshots/07-operations.png)

### Ayarlar

![Ayarlar](docs/screenshots/08-settings.png)

### Aktivasyon ilerleme görünümü

![Aktivasyon ilerleme](docs/screenshots/09-activation-progress.png)

## UI ekranları

### Overview

- Aktivasyon ilerleme kartı ve sıradaki zorunlu adım.
- Aktif provider ve ağ özeti.
- Sağlık ve alert göstergeleri.
- Son gateway metrikleri.
- Sayfa klavuzu (yapılması gerekenler / yapılabilecekler).

### RPC endpoints

- Provider ekleme/silme.
- Enable/disable.
- Priority sıralaması.
- Operator key.
- Contracted RPS.
- Capability bilgileri.

### Routing policies

- Ağ bazlı routing policy.
- Bitcoin verified sync panelleri.
- Ethereum/Solana finalized sync panelleri.
- Provider seçimi.
- Configured ve active quorum.
- Canonical tip ve son hata.
- Provider observation audit.
- Verified RPC konsolu (SERVICE JWT).

### Node monitoring

- Node sağlık durumu.
- Height/finality/lag.
- Latency.
- Quorum üyeliği.
- Son provider verdict.
- Configured RPS ve aktif cooldown.

### Operations & Audit

- Quorum acceptance.
- Provider mismatch.
- Sync cycle failure.
- Stable error code.
- Provider ve network bilgisi.
- Latency, height ve timestamp.

### Analytics ve Alerts

- Request başarı oranı.
- Provider kullanım dağılımı.
- Failover.
- Aktif ve resolved provider uyarıları.

## Audit, log ve hassas veri güvenliği

Audit/event kayıtlarına şunlar yazılmaz:

- RPC URL ve URL credentials.
- JWT veya service secret.
- Request/response body.
- Signed transaction.
- Raw upstream response.
- Raw Bitcoin header.
- Exception message içindeki provider detayları.

Saklanan güvenli metadata:

- event ID,
- category ve event type,
- network code,
- provider ID ve güvenli adı,
- sync run ID,
- block/slot height,
- digest/hash,
- verdict,
- stable error code,
- latency,
- quorum sayıları,
- timestamp.

Operational event retention varsayılan 90 gündür:

```dotenv
REPORTING_RETENTION_DAYS=90
```

Event API:

```bash
curl -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  "http://localhost:8080/api/v1/operations/events?networkCode=ETHEREUM_MAINNET&limit=100"
```

## P2P gateway

RPC gateway’den ayrı, opsiyonel TCP relay katmanıdır.

Desteklenen listener’lar:

```text
Bitcoin Mainnet: 8333
Bitcoin Signet:  38333
Dogecoin:        22556
Litecoin:        9333
```

Compose varsayılanında P2P kapalıdır:

```dotenv
P2P_GATEWAY_ENABLED=false
```

Etkinleştirme:

```bash
P2P_GATEWAY_ENABLED=true docker compose up -d --force-recreate backend
```

Bir upstream P2P bağlantısı koptuğunda mevcut downstream TCP session başka node’a şeffaf biçimde
taşınamaz; peer yeniden bağlanmalıdır.

## Ortam değişkenleri

Temel değişkenler:

```dotenv
JWT_SECRET=minimum-32-byte-secret
BOOTSTRAP_ADMIN_PASSWORD=strong-admin-password
BOOTSTRAP_VIEWER_PASSWORD=strong-viewer-password
SERVICE_CLIENT_ID=custody-core
SERVICE_CLIENT_SECRET=strong-service-secret
P2P_GATEWAY_ENABLED=false
REPORTING_RETENTION_DAYS=90
```

Database:

```dotenv
SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/custody
SPRING_DATASOURCE_USERNAME=custody
SPRING_DATASOURCE_PASSWORD=replace-me
```

P2P:

```dotenv
P2P_LISTEN_ADDRESS=0.0.0.0
P2P_BITCOIN_PORT=8333
P2P_BITCOIN_SIGNET_PORT=38333
P2P_DOGECOIN_PORT=22556
P2P_LITECOIN_PORT=9333
P2P_MAX_CONNECTIONS=64
P2P_FAILOVER_COOLDOWN_MS=30000
```

Frontend:

```dotenv
VITE_PRODUCT_NAME=Unified Infrastructure
VITE_API_BASE_URL=
VITE_PROXY_TARGET=http://backend:8080
```

## Yerel geliştirme

### Backend

```bash
cd backend
mvn spring-boot:run
```

Varsayılan backend geliştirme veritabanı H2 in-memory’dir.

### Frontend

```bash
cd frontend
npm install
npm run dev
```

Vite development server varsayılan olarak backend’i `http://127.0.0.1:8080` adresinde bekler.

### Production build

```bash
cd backend
mvn clean package

cd ../frontend
npm ci
npm run build
```

## Testler

Backend:

```bash
cd backend
mvn test
```

Frontend:

```bash
cd frontend
npm test
npm run build
```

Whitespace/diff:

```bash
git diff --check
```

Test kapsamı:

- Bitcoin Mainnet/Testnet3/Testnet4 header ve PoW kuralları.
- M-of-N quorum.
- Reorg ve restart.
- Verified RPC authorization.
- Ethereum Mainnet/Sepolia/Hoodi finalized quorum.
- Solana Mainnet/Devnet finalized quorum.
- Solana skipped slot ve parentSlot.
- Üç bağımsız operator ile 2/3 majority.
- Aynı operator endpoint’lerinin tek oy sayılması.
- Split vote ve fail-closed.
- RPS budget.
- HTTP 429 cooldown.
- Exponential backoff sınırı.
- Early recovery ve ramp-up.
- Broadcast idempotency ve reconciliation.
- Sensitive audit veri güvenliği.

## API özeti

Authentication:

```text
POST /api/v1/auth/login
POST /api/v1/auth/service-token
```

Provider:

```text
GET    /api/v1/providers
POST   /api/v1/providers
PATCH  /api/v1/providers/{id}/enabled
PATCH  /api/v1/providers/{id}/priority
PATCH  /api/v1/providers/{id}/operator-key
PATCH  /api/v1/providers/{id}/max-rps
DELETE /api/v1/providers/{id}
```

Network ve health:

```text
GET /api/v1/networks
GET /api/v1/health/providers
GET /api/v1/health/history
```

Routing:

```text
GET /api/v1/routing/policies
PUT /api/v1/routing/policies/{networkCode}
```

Bitcoin sync:

```text
GET /api/v1/utxo-sync/{networkCode}
PUT /api/v1/utxo-sync/{networkCode}
GET /api/v1/utxo-sync/{networkCode}/observations
```

Ethereum/Solana sync:

```text
GET /api/v1/chain-sync/{networkCode}
PUT /api/v1/chain-sync/{networkCode}
GET /api/v1/chain-sync/{networkCode}/observations
```

RPC:

```text
POST /rpc/{networkCode}
POST /api/v1/verify/{networkCode}
POST /verified-rpc/{networkCode}
```

Broadcast:

```text
GET  /api/v1/broadcasts/{idempotencyKey}?networkCode=...
POST /api/v1/broadcasts/{idempotencyKey}/reconcile?networkCode=...
```

Operations:

```text
GET /api/v1/operations/events
GET /api/v1/analytics/summary
GET /api/v1/analytics/events
GET /api/v1/alerts
```

## Sorun giderme

### `INSUFFICIENT_INDEPENDENT_OPERATORS`

- Runtime’da en az **2** sağlıklı bağımsız operator gerekir (3 configure / 1 down → `2/2` ile devam).
- Policy enable için hâlâ en az üç provider + üç `operatorKey` seçilir.
- Aynı şirketin endpoint’lerine farklı operator key vererek quorum’u yapay olarak büyütmeyin.
- Provider’ların enabled ve healthy olduğunu kontrol edin.

### `FINALIZED_HEAD_DISAGREEMENT`

- Provider finalized block/slot’ları karşılaştırın.
- Operations & Audit ekranında metadata digest ve verdict kayıtlarını inceleyin.
- Chain identity’nin doğru ağ olduğunu doğrulayın.
- Quorum sağlanmadan policy threshold’u düşürmeyin.

### `UPSTREAM_RATE_LIMITED`

- Provider `rateLimitedUntil` değerini UI’dan kontrol edin.
- Sözleşmedeki gerçek RPS değerini `maxRps` alanına girin.
- Sistem otomatik recovery probe yapar; manuel yoğun retry göndermeyin.

### `LOCAL_RATE_LIMITED`

- Sistem configured RPS’in `%80` bütçesini kullanmıştır.
- Catch-up batch boyutunu veya dış RPC trafiğini azaltın.
- RPS değerini yalnız provider sözleşmesi gerçekten destekliyorsa yükseltin.

### Verified RPC stale hatası

- Sync policy enabled mı kontrol edin.
- Son quorum zamanını kontrol edin.
- Üç provider’ın health ve cooldown durumunu inceleyin.
- `staleAfterMs` değerini operasyonel finality beklentinize göre ayarlayın.

### Provider `MISCONFIGURED`

- Network code ve endpoint’in aynı zincire ait olduğundan emin olun.
- `eth_chainId` veya `getGenesisHash` sonucunu kontrol edin.

### 401/403

- Token süresini kontrol edin.
- Service token’ın gerekli `read`, `broadcast` veya `verify` scope’una sahip olduğunu doğrulayın.
- UI mutation işlemleri için `ROLE_ADMIN` gerekir.

### Migration hatası

```bash
docker compose logs backend
```

Flyway migration’larını elle değiştirmeyin. Uygulanmış migration dosyasını düzenlemek yerine yeni
versiyonlu migration ekleyin.

## Üretim kontrol listesi

- Development secret ve şifrelerini değiştirin.
- PostgreSQL şifresini Compose örneğinden farklılaştırın.
- Provider credentials’ı Vault/KMS/secret manager üzerinden yönetin.
- Provider egress adreslerini allowlist edin.
- UI ve API’yi TLS arkasında yayınlayın.
- Admin erişimine kurumsal identity/MFA ekleyin.
- Üç provider’ın gerçekten farklı şirketler ve failure domain’ler olduğunu sözleşmeyle doğrulayın.
- Aynı cloud/region bağımlılığını azaltın.
- Provider `maxRps` değerlerini sözleşmeye göre ayarlayın.
- Alert ve audit event’lerini merkezi SIEM’e aktarın.
- PostgreSQL backup, retention ve restore testleri yapın.
- Service client secret rotation süreci tanımlayın.
- Load test uygulayın.
- Çoklu backend instance için Redis tabanlı global rate limiter ve cache invalidation ekleyin.
- P2P kullanılacaksa firewall ve source-IP gereksinimlerini ayrıca değerlendirin.

## Bilinen sınırlar

- Ethereum provider-quorum finality, uygulama içinde Beacon BLS/SSZ light-client doğrulaması değildir.
- Solana standart RPC bağımsız account/state proof sağlamaz.
- Bitcoin UTXO spentness / script execution yoktur; inclusion + raw/verbose field bind vardır.
- Üç node `2/3` majority tek provider arızasında ilerlemeyi sürdürür; iki oy’un aynı yalanı
  paylaşması riskini (3/3’e göre) artırır.
- RPS sayacı process-local, cooldown state ise veritabanında kalıcıdır.
- Provider config cache’leri instance-local ve kısa ömürlüdür.
- In-memory analytics buffer ani process kaybında pending batch’i kaybedebilir.
- Established P2P TCP session başka upstream’e şeffaf taşınamaz.
- Private key custody ve transaction signing bu sistemin kapsamı dışındadır.
