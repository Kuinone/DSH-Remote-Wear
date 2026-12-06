# DSH Remote — network wire specification for a native Android client

Authority order: (1) shipped code in `packages/*/src`, (2) `docs/protocol.md` (normative), (3) other
`docs/*.md`, (4) `fixtures/`. Conflicts are called out in §8. `UNVERIFIED` = not provable from this
checkout. "Reference client" = `packages/app-core/src/**`, which is the code `apps/android` actually runs
(`apps/android/index.ts` is an 18-line Expo entry).

## 1. Server base URL

| What | Exact string | Citation |
|---|---|---|
| Production default | `https://dsh.r2049.cn` | `packages/app-core/src/screens/setup-screens.tsx:45`, `packages/plugin/src/config.ts:6` |
| "Pro" gateway | `https://pro.r2049.cn` | `packages/app-core/src/lib/server-url.ts:60` |
| Test base → pro | `https://test-dsh.r2049.cn` → `https://test-pro.r2049.cn` | `packages/app-core/src/lib/server-url.ts:61` |
| Self-hosted dev | `http://localhost:8080` (`DSH_SERVER_PORT` default `8080`) | `apps/server/README.md:90,92` |
| Emulator loopback | `10.0.2.2` (treated as local) | `packages/app-core/src/lib/server-url.ts:4` |

Resolution order for the stored value: `config?.baseUrl ?? process.env.EXPO_PUBLIC_DSH_REMOTE_SERVER ?? defaultServerUrl`
(`setup-screens.tsx:89`) — persisted user choice → build-time default → `https://dsh.r2049.cn`.

`normalizeServerUrl()` (`server-url.ts:38-57`) must be reproduced: trim and strip trailing `/`; prepend
`https://` when no `scheme://`; reject unless `https:`, or `http:` **and** `isPrivateHostname(hostname)`
(`:50`); reject `username`/`password`/`search`/`hash` (`:53-55`); return without a trailing slash.
Private hosts: `LOCAL_HOSTS = new Set(['127.0.0.1','localhost','10.0.2.2','::1','[::1]'])` (`:4`),
IPv4 10/8, 172.16–31, 192.168/16, 169.254/16, 100.64–100.127 (`:29-35`), IPv6 `fc00::/7`, `fe80::/10`,
`::1` (`:12-18`). `docs/network.md:55` says production MUST be HTTPS and only localhost may be HTTP;
the code is more permissive (see §8).

Derived URLs:
- REST origin = normalized base URL; every path below is absolute on it.
- Control WebSocket = `websocketUrl(baseUrl)` (`server-url.ts:65-70`): `https:`→`wss:`, `http:`→`ws:`,
  `url.pathname = '/ws/v1/connect'` ⇒ `wss://dsh.r2049.cn/ws/v1/connect`. Docs agree
  (`docs/protocol.md:370`: ``URL：`wss://<REMOTE_PUBLIC_URL>/ws/v1/connect` ``).
- **No query string, no fragment, no subprotocol.** The self-hosted gateway 403s unless `req.url` is
  exactly `/ws/v1/connect` (`apps/server/src/gateway.ts:158-186`); the reference client calls
  `new WebSocket(this.url)` (`packages/webrtc/src/adaptive-transport.ts:169`). Tokens never appear in
  URLs (`docs/protocol.md:447`).
- Custom server: editable field on the login screen (`setup-screens.tsx:89-92`), validated with the rules
  above, persisted as `dshremote.server.v1`. Deep link `dshremote://pair?v=1&server=<url>` — accepted only
  when protocol `dshremote:`, hostname `pair`, `v=1`, and `server` present (`server-url.ts:72-82`).

## 2. REST / HTTP

### 2.0 Conventions

Headers on every call (`packages/app-core/src/services/api.ts:366-433`): `Accept: application/json`,
`Content-Type: application/json`, `Authorization: Bearer <token>` when a token applies. 10 s timeout by
default. Server rejects a non-`application/json` content type with 415 `INVALID_MESSAGE` and bodies
> 16384 bytes with 413 `FRAME_TOO_LARGE` (`apps/server/src/server.ts:101-111`); responses are
`Cache-Control: no-store`.

Error envelope (`docs/protocol.md:141-151`):
```json
{"error":{"code":"HOST_REGISTRATION_CODE_EXPIRED","message":"The host registration code has expired.","requestId":"01K...","retryable":false,"details":{}}}
```
`details` optional. Self-hosted deviation: `message` equals `code` and `retryable = status===429 || status>=500`
(`server.ts:209`) — always read `error.code`. Pagination: `{"items":[],"nextCursor":null}`
(`docs/protocol.md:157-162`).

Status→code map used by the client (`api.ts:535-542`): 429→`RATE_LIMITED` (even for a non-JSON body);
a Server `error.code` wins; 401→`AUTH_INVALID`; 403→`AUTH_REQUIRED`; 404→`DEVICE_NOT_FOUND`;
≥500→`CONNECTION_FAILED`; other non-JSON→`INVALID_MESSAGE`. `retryable = error.retryable===true || status>=500 || status===429`.
Times are Unix ms in `*At` fields (`docs/protocol.md:113`); keys/nonces/handshake/ciphertext are unpadded
Base64URL (`:117`); `deviceId` is UUID or ULID, UUIDv4 must be accepted (`:102-103`); duplicate JSON
members are rejected (`:96-98`).

### 2.1 Login

```
POST /api/v1/auth/login            (no Authorization)
{"email":"user@example.com","password":"..."}
```
`api.ts:246-259` (email trimmed, password not); self-hosted schema `{email:1..254, password:1..1024}` `.strict()`
(`apps/server/src/server.ts:88`). 200:
```json
{"token":"<opaque>","expiresAt":1786000000000,"account":"user@example.com","isAdmin":false}
```
Validation: `token` length ≥16, `expiresAt` safe integer, `account` non-empty, `isAdmin` boolean
(`api.ts:268-282`). Self-hosted also sets `dsh_session` cookie with 8 h TTL — ignore it in a native client.
Errors: `401 AUTH_INVALID`; `429 RATE_LIMITED` with `Retry-After: 60` (20 logins/min/IP, `server.ts:179-184`).

### 2.2 Two-factor (hosted only)

Triggered only when the login body has `"twoFactorRequired": true`; `challenge` must match
`/^[A-Za-z0-9_-]{43}$/` (`api.ts:252-257`):
```json
{"twoFactorRequired":true,"challenge":"<43 chars>"}
```
Then `POST /api/v1/auth/2fa/verify` with `{"challenge":"<same>","code":"123456"}` (no Authorization) →
the §2.1 success body (`api.ts:261-266`). `apps/server` has no such route.

### 2.3 OAuth / QR login (optional, hosted only)

`GET /api/v1/auth/oauth/providers` → `{"items":[{"id","displayName","startUrl","qrStartUrl"?}],"capabilities"?:{...}}`;
on 404 fall back to `GET /api/v1/auth/oauth/status`, `GET /api/v1/auth/oauth/github/status`,
`POST /api/v1/auth/oauth/start`, `POST /api/v1/auth/oauth/github/start`, QR start
`/api/v1/auth/oauth/qr/start?provider=<id>` (`api.ts:122-168`). `POST <qrStartUrl>` body `{}` →
`{"qrId":"<len>=20>","scanUrl":"...","expiresIn":<s>}` (`api.ts:171-185`);
`GET /api/v1/auth/oauth/qr/{qrId}` → `{"status":"pending"}` | `{"status":"expired"}` |
`{"status":"complete","token":"..."}` (`api.ts:188-196`). Then `GET /api/v1/auth/me` with that web token
→ `{"account":...}` (`api.ts:198-202`) and continue at §2.4 using it as the registration bearer.

### 2.4 Device registration → device tokens

```
POST /api/v1/devices/register
Authorization: Bearer <account/web token>
{"v":1,"device":{"deviceId":"<uuid>","name":"Pixel 9 · DSH Remote","role":"client","platform":"android","identityKey":"<43-char base64url X25519 pubkey>","clientVersion":"0.6.9"}}
```
`api.ts:284-301` (`role:'client'`, `clientVersion: ANDROID_CLIENT_VERSION` = app version); normative text
`docs/protocol.md:200-236`. 200 = token pair:
```json
{"accessToken":"<opaque>","accessTokenExpiresAt":1786000000000,"refreshToken":"<opaque>","refreshTokenExpiresAt":1789000000000}
```
Tokens 16–8192 UTF-8 bytes, expiries positive safe integers (`:235-236`). Descriptor rules
(`docs/protocol.md:177-191`): `name` non-blank ≤128 UTF-8 bytes; `platform` `/^[a-z0-9][a-z0-9._-]*$/`
≤64 bytes; `identityKey` exactly 43 chars unpadded Base64URL of a 32-byte X25519 key; `clientVersion`/
`harnessVersion` 1–64 bytes; `role` only `host`|`client`; no undefined fields; Server MUST reject the same
`deviceId` with a different `identityKey`. Related: `POST /api/v1/devices/register-with-code`
`{"v":1,"code":"ABCD-EFGH","device":{...host...}}` (code 10 min, single use, `XXXX-XXXX`)
(`:241-269`); `POST /api/v1/devices/register-owned-role` with a *device* Bearer, new deviceId + own key +
opposite role (`:271-284`); `POST /api/v1/auth/browser-authorizations/exchange` (browser only, `:303-338`).
Errors: 401 `AUTH_REQUIRED`/`AUTH_INVALID`; 409 `INVALID_MESSAGE` (ownership/role conflict);
`DEVICE_OWNERSHIP_REQUIRED` / `DEVICE_REVOKED` are non-retryable and make the client **regenerate the
identity and re-register** (`packages/app-core/src/services/server-session-manager.ts:55-87`).

### 2.5 Refresh

```
POST /api/v1/auth/refresh          (no Authorization)
{"deviceId":"<deviceId>","refreshToken":"<refreshToken>"}
```
`api.ts:303-309`; normative `docs/protocol.md:286-301`. Response = §2.4 token pair, rotated. Replace both
tokens atomically; the Server recovers a non-revoked direct successor idempotently and rejects stale
tokens without revoking the live credential; DB busy → retryable 503. HTTP `401/403` with empty or
non-JSON body MUST NOT be read as "device revoked" — keep credentials and back off (`:297-300`).
WebSocket `1013` during an auth-snapshot race = retry later. Reference policy: refresh when
`accessTokenExpiresAt <= now + 30_000` and `refreshTokenExpiresAt > now + 30_000`, else force re-login
(`server-session-manager.ts:127-149`).

### 2.6 Device list (reachable Hosts)

```
GET /api/v1/devices[?limit=50&cursor=<opaque>]
Authorization: Bearer <device access token>
```
`api.ts:311-316`; normative `docs/protocol.md:350-358`. Response
`{"items":[{deviceId,name,role,platform,membershipId,online?,lastSeenAt?,clientVersion?,harnessVersion?}],"nextCursor":null}`
— **no `identityKey`** (`:353`). The reference parser drops any item that is not
`role === 'host'` with a non-empty string `membershipId` and sets `identityKey: ''`
(`api.ts:451-460,469`). Follow
`nextCursor` to completion, ≤8 concurrent pages; legacy servers may ignore `limit`. Malformed cursor →
400 `INVALID_MESSAGE`; bad `limit`/oversized cursor → 422. Self-hosted: same shape for `role=client`,
else 403 `MEMBERSHIP_REQUIRED`.

### 2.7 Authorized peer descriptor (source of the pinned Host key)

```
GET /api/v1/devices/{deviceId}
Authorization: Bearer <device access token>
```
`api.ts:318-322`, parser `:479-503`:
```json
{"deviceId":"...","name":"Workstation","role":"host","platform":"linux","identityKey":"<43 chars>","membershipId":"...","online":true,"lastSeenAt":1786000000000,"clientVersion":"0.6.9","harnessVersion":"0.1.0"}
```
Pin `identityKey`; a pinned key that differs from the descriptor is a hard failure (fail closed)
(`packages/app-core/src/services/device-directory.ts:30-33,61-73`). Hosts mirror this by querying
`GET /api/v1/devices/{clientDeviceId}` with their own token (`docs/protocol.md:361-363`).

### 2.8 Presence

```
GET /api/v1/devices/{deviceId}/presence
```
→ `{"deviceId":"...","online":true,"lastSeenAt":1786000000000,"attentionDigest":{...}?}` (`api.ts:324-339`;
`attentionDigest` parsed only when `online===true`). Display only — the reference client swallows failures
(`device-directory.ts:74,96`).

### 2.9 Gateway discovery (lane routing)

`GET /api/v1/routing/hosts/{hostId}` with device Bearer, `redirect:'error'`, `cache:'no-store'`
(`api.ts:341-356`). 404 with `error.code` ∈ `METHOD_NOT_FOUND|NOT_FOUND|REQUEST_FAILED|INVALID_MESSAGE` →
use the configured base URL (self-hosted case). `{"lane":"standard"}` → base URL. Otherwise the body must
be exactly `{"lane":"pro","apiBaseUrl":"https://pro.r2049.cn","deviceWsUrl":"wss://pro.r2049.cn/ws/v1/connect"}`
matching `proGateway(baseUrl)` / `websocketUrl(proGateway(baseUrl))`, else fail closed. A cached choice is
reused only if it equals base URL or the pro gateway (`packages/app-core/src/state/connection-actions.ts:102-105`).

### 2.10 TURN credentials (WebRTC only)

`GET /api/v1/turn/credentials?connection_id=<connectionId>` → `{"iceServers":[{"urls":[...],"username":"...","credential":"..."}]}`
(`api.ts:358-364`, 5 s budget `connection.ts:172`). `404 CONNECTION_NOT_FOUND` when not yours;
`TURN_UNAVAILABLE` when unconfigured. Relay-only clients skip this.

### 2.11 Logout / revoke / account

| Purpose | Request | Citation |
|---|---|---|
| Revoke this device | `DELETE /api/v1/devices/self` (device Bearer) → `{"status":"revoked"}` | `api.ts:222-224` |
| Revoke another device | `DELETE /api/v1/account/devices/{deviceId}` (account Bearer) → `{"status":"revoked"}` | `api.ts:227-229` |
| Rename | `PATCH /api/v1/account/devices/{deviceId}` `{"name":"..."}` → `{"name":"..."}` | `api.ts:232-244` (`name` ≤128 bytes) |
| Account devices | `GET /api/v1/account/devices` → `{"items":[descriptor...],"serverUrl":"...","transport":"webrtc"}` | `apps/server/src/server.ts` |
| Web logout | `POST /api/v1/auth/logout` → `{"status":"ok"}` | `apps/server/src/server.ts` |
| Membership state (hosted) | `GET /api/v1/devices/self/membership` → `{"status":"none"\|"active"\|"expired"\|"revoked","expiresAt":...}` | `api.ts:211-220` |
| Membership page | `POST /api/v1/auth/device-web-login` → `{"token":...}`, open `https://<base>/pricing?token=<token>` | `api.ts:204-209` |

Hosted-only routes (absent from `apps/server`): `self/membership`, `device-web-login`,
`devices/self/push-target`, `devices/self/live-activities/:hostId` (`docs/server.md`).

### 2.12 Exact order the reference client runs

1. login (§2.1/§2.2/§2.3) → 2. `POST /api/v1/devices/register` (§2.4), persist identity+credentials →
3. `GET /api/v1/devices` paged (`device-directory.ts:39`) → 4. per Host `GET /api/v1/devices/{id}` and
pin (`device-directory.ts:51-59,91-95`) → 5. `GET .../presence` for display (`:74,96`) → 6. on connect:
refresh if due, `GET /api/v1/routing/hosts/{id}`, open Control WS (`connection-actions.ts:100-122`) →
7. only if WebRTC: `GET /api/v1/turn/credentials?connection_id=...` (`connection-actions.ts:129-133`).

## 3. Relay WebSocket (Control Channel)

### 3.1 Framing rules

URL `wss://<host>/ws/v1/connect`. Every frame is a WebSocket **text** message; binary MUST be rejected
(`docs/protocol.md:387`; reference error "Adaptive control frames must be text JSON"). Envelope
(`docs/protocol.md:376-384`; `controlFrameSchema` in `packages/protocol/src/index.ts`):
```json
{"v":1,"id":"01K...","type":"hello","timestamp":1786000000000,"payload":{}}
```
`v` must be `1` (else `UNSUPPORTED_VERSION` + close, `:130`), `id` a non-empty string (reference uses
`crypto.randomUUID()`), `timestamp` positive int ms. Ceilings: 64 KiB per control frame, 1 MiB per `relay`
control frame (`docs/protocol.md:389-390`; `MAX_CONTROL_FRAME_BYTES`/`MAX_RELAY_FRAME_BYTES`
`index.ts:68-69`). `hello` within 5 s (`docs/protocol.md:372`; `HELLO_TIMEOUT_MS = 5_000` `index.ts:99`;
gateway `apps/server/src/gateway.ts:458-499`); before `hello.ack` every non-hello frame is rejected.

### 3.2 `hello` (client → server)

```json
{"v":1,"id":"<uuid>","type":"hello","timestamp":1786000000000,"payload":{"role":"client","deviceId":"<deviceId>","accessToken":"<accessToken>","protocols":[1],"capabilities":["transport.lan","transport.p2p","transport.turn","transport.relay","transport.relay.attach","harness.api.v1"]}}
```
Sent exactly as `{role, deviceId, accessToken, protocols:[1], capabilities}` (`adaptive-transport.ts:186-192`);
`clientVersion` optional and not sent by the app. Android advertises
`transport.webrtc.resume.v1`, `transport.relay.resume.v1`, `transport.lan`, `transport.p2p`,
`transport.turn`, `transport.relay`, `transport.relay.attach`, `gateway.discovery.v1`, `harness.api.v1`,
`ATTENTION_SIGNAL_CAPABILITY`, `PUSH_WAKE_CAPABILITY` (`connection.ts:148-160`); transport defaults
`adaptive-transport.ts:99`. Relay-only clients may send `["transport.relay"]`. `role` must match the device
record, `protocols` must contain `1`, unknown capabilities are ignored, clients never send `harnessVersion`
(`docs/protocol.md:412-423`). A second `hello` is `INVALID_MESSAGE`.

### 3.3 `hello.ack` (server → client)

```json
{"v":1,"id":"...","type":"hello.ack","timestamp":1786000000000,"payload":{"protocol":1,"serverVersion":"0.1.0","connectionSessionId":"01KWS...","heartbeatIntervalMs":25000,"maxControlFrameBytes":65536,"maxRelayFrameBytes":1048576,"capabilities":["transport.relay","transport.p2p"],"webrtcEnabled":true,"webrtcFallbackTimeoutMs":12000}}
```
(`docs/protocol.md:427-445`; `helloAckPayloadSchema` in `packages/protocol/src/index.ts`.) Duties
(`:449-462`): `protocol` must be `1`; `capabilities` is the intersection with what you offered and is the
only usable set (absent → only `transport.relay`); declared frame limits may only lower the defaults and
must then be enforced; `heartbeatIntervalMs` positive safe int; `webrtcEnabled:false` → Relay only, absent
→ WebRTC allowed; `webrtcFallbackTimeoutMs` → use `max(server, local)`. Self-hosted:
`serverVersion:'self-hosted/0.1.0'`, `connectionSessionId: randomUUID()` (`apps/server/src/gateway.ts`).

### 3.4 `connect.request` (client → server)

```json
{"v":1,"id":"...","type":"connect.request","timestamp":1786000000000,"payload":{"hostDeviceId":"<host deviceId>","preferredTransports":["lan","p2p","turn","relay"]}}
```
(`docs/protocol.md:474-485`; 1–4 entries from `lan|p2p|turn|relay`.) Sent immediately after a valid
`hello.ack` (`adaptive-transport.ts:347-350`); relay-only = `["relay"]` (`connection.ts:161-164`).

### 3.5 `connect.incoming` / `connect.accepted` / `connect.rejected`

```json
{"v":1,"id":"...","type":"connect.incoming","timestamp":1786000000000,"payload":{"connectionId":"01KCONN...","clientDeviceId":"01KCLIENT...","clientIdentityKey":"<43 chars>","authorization":"account","preferredTransports":["lan","p2p","turn","relay"],"relayEndpoint":"wss://relay.example/ws","relayTicket":"dshrt.<payload>.<signature>","relayNodeId":"relay-bj-1","relayEpoch":7}}
```
(`docs/protocol.md:489-507`; `authorization` MUST be `"account"`, `:540`.) `connect.accepted` carries the
same optional relay fields plus `webrtcFallbackTimeoutMs?`, `parallelConnections?`, `recoveryTicket?`,
`relayRecoveryTicket?` (`ConnectAcceptedPayload` in `packages/protocol/src/index.ts`;
`docs/protocol.md:509-517`). Client handling (`adaptive-transport.ts`): take `connectionId` from
`connect.accepted`, store `parallelConnections`/tickets, create a relay assignment **only when both
`relayEndpoint` and `relayTicket` are strings**, then negotiate. `connect.rejected` =
`{connectionId, code?, message?}`; `error` = `{code,message,retryable?,connectionId?}`. Missing relay
fields ⇒ legacy Control-WebSocket relay path (`docs/protocol.md:512`), which is all that `apps/server`
supports. Server errors here: `MEMBERSHIP_REQUIRED`, `{"code":"HOST_OFFLINE","message":"Host is offline.","retryable":true}`,
`CAPABILITY_NOT_SUPPORTED`, `CONNECTION_NOT_FOUND`, `INVALID_MESSAGE` (bad step/counter/foreign target)
(`apps/server/src/gateway.ts:556-642`).

### 3.6 `transport.selected` (client → server → host)

```json
{"v":1,"id":"...","type":"transport.selected","timestamp":1786000000000,"payload":{"connectionId":"...","targetDeviceId":"<host>","transport":"relay"}}
```
`transport` ∈ `lan|p2p|turn|relay`; optional `turnNode` ≤253 chars, diagnostics only, forwarded verbatim
(`docs/protocol.md:527-532`). Must be sent **before** the Noise handshake; the Host applies it before
creating the authenticated channel (`:519-525`).

### 3.7 WebRTC signalling (only when WebRTC is attempted)

`signal.offer` / `signal.answer` payload `{connectionId, targetDeviceId, sdp}`; `signal.ice` payload
`{connectionId, targetDeviceId, candidate:{candidate, sdpMid, sdpMLineIndex}}` (`docs/protocol.md:666-714`;
`signalPayloadSchema` / `signalIcePayloadSchema`). DataChannel label `dsh`, `ordered:true`. Relay-only
clients never advertise `transport.lan/p2p/turn` and ignore these frames.

### 3.8 Noise handshake frames

```json
{"v":1,"id":"...","type":"secure.handshake","timestamp":1786000000000,"payload":{"connectionId":"01KCONN...","targetDeviceId":"01KHOST...","step":1,"data":"base64url-noise-handshake"}}
```
(`docs/protocol.md:580-593`.) `step` is only `1` (client→host) or `2` (host→client); `data` is canonical
unpadded Base64URL. The Server checks ownership, step order and size, never parses (`:595-596`;
`gateway.ts:606-642`). The client sends step 1 and requires inbound `step === 2`, 10 s budget
(`packages/app-core/src/services/secure-transport.ts:370-412`). When a relay data socket is open the frame
may arrive there instead (§4.4).

### 3.9 Encrypted transport frames

```json
{"v":1,"id":"...","type":"relay","timestamp":1786000000000,"payload":{"connectionId":"01KCONN...","targetDeviceId":"01KHOST...","counter":42,"ciphertext":"base64url-noise-transport-message"}}
```
(`docs/protocol.md:624-636`.) `counter` = non-negative safe int, strictly increasing per sender, rate
limit/diagnostic only — **never the AEAD nonce** (`:638-640`); `ciphertext` canonical unpadded Base64URL.
Server must not decrypt, parse, persist or log it (`:642`); the self-hosted gateway rejects
`counter <= last` and only routes at stage `ready` (`gateway.ts:606-642`). Client: counter starts at `0`,
increments per sent message; carrier is the data socket when open, else a `relay` control frame
(`adaptive-transport.ts` `send()`).

### 3.10 Heartbeat, closes, backoff

Server-driven ping every `heartbeatIntervalMs` (default 25 s); disconnect after 75 s without a valid pong
(`docs/protocol.md:1896`; `index.ts:103-105`). Frames:
```json
{"v":1,"id":"...","type":"ping","timestamp":1786000000000,"payload":{"nonce":"01K..."}}
```
`pong` echoes the identical payload; `nonce` is a non-empty string and the payload has no other fields
(`docs/protocol.md:1933-1943`; `pingPongPayloadSchema`). The reference client answers any `ping`
immediately and re-arms its liveness timer to `max(15_000, intervalMs*3)` once secure.

Classify closes by **(code, reason)**, never code alone (`docs/protocol.md:1899-1916`;
`packages/protocol/src/close-semantics.ts`):

| Situation | Signal | Action |
|---|---|---|
| Server restart / graceful shutdown | reason `server shutdown` + code `4009` (self-hosted) / `4001` (hosted) / `1013` | retryable; may retain lease-backed data plane |
| Heartbeat expiry | `4009`+`heartbeat timeout`, or legacy `4001`+`CONNECTION_FAILED` | retryable; never treat as restart |
| Connection replaced | `4003` | terminal |
| Device revoked | `4004` | terminal |
| Invalid control frame | `4008` | stop auto-recovery |
| Unsupported version | `4011` | stop / upgrade |
| Credential invalid | `4002` | run refresh (§2.5) |

Constants: `SERVER_SHUTDOWN_REASON='server shutdown'`, `SERVER_SHUTDOWN_CLOSE_CODES=[4009,4001,1013]`,
`HEARTBEAT_TIMEOUT_CLOSE_CODE=4009`, `HEARTBEAT_TIMEOUT_REASON='heartbeat timeout'`,
`HEARTBEAT_CONNECTION_FAILED_REASON='CONNECTION_FAILED'`,
`TRANSIENT_CONTROL_CLOSE_CODES=[1000,1001,1006,1011,1012,1013]`, `TERMINAL_CONTROL_CLOSE_CODES=[4003,4004]`,
`classifyControlClose(code,reason) → {serverShutdown,heartbeatTimeout,retryable,replaced}`
(`close-semantics.ts:24-42,76,104-114`). Self-hosted gateway: `4001` + reason = error code for protocol
violations, `4001`+`CONNECTION_FAILED` for heartbeat failure, `4003` replacement, `4009` shutdown
(`gateway.ts:513-539,187-211,758`).

Reconnect with AWS full jitter over `[0, cap]`: cap 30 s for Host and client carriers, 15 s for
WebRTC/Relay control planes; first attempt uses the same window (`docs/protocol.md:1918-1929`). Client
code: `CONTROL_RECOVERY_MAX_DELAY_MS = 15_000`, `recoveryDelayMs() = Math.random() * 15_000`
(`adaptive-transport.ts:999,1014-1016`). Also enforce a local control-handshake budget (hello →
accepted → secure ready) of 15 s by default: `handshakeTimer` with error `'Adaptive control handshake
timed out'` and code `TRANSPORT_SETUP_FAILED` (`adaptive-transport.ts:178-181`).

## 4. Carrying Noise handshake and ciphertext

### 4.1 Handshake

Suite fixed: `Noise_IK_25519_ChaChaPoly_SHA256`; Client = initiator, Host = responder; do not modify the
pattern or re-implement the state machine (`docs/protocol.md:562-570`). Static keys are the registered
X25519 `identityKey`s. Prologue (`packages/crypto/src/noise.ts:170-177`) is the UTF-8 of

```
DSH-REMOTE\0v=1\0connection=<connectionId>\0host=<hostDeviceId>\0client=<clientDeviceId>
```
(docs: "Prologue 绑定：`DSH-REMOTE`, protocol v1, connectionId, Host deviceId, Client deviceId",
`docs/protocol.md:569`). Empty or NUL-containing values are rejected; both keys must be 32 bytes.
Message 1 ⇒ `secure.handshake step:1`, message 2 ⇒ `step:2`, `data` = raw handshake bytes as canonical
unpadded Base64URL (`:576-596`). After step 2 the channel is complete. Cross-implementation baseline:
`fixtures/crypto/v1/noise-ik.json` (`docs/protocol.md:614-617`,
`docs/end-to-end-encryption.md:135`); frame-level conformance: `fixtures/protocol/v1/control/handshake.json`
(accepts `step` 1/2, rejects `3` and non-canonical `data` such as `"AQIDBB"`).

### 4.2 Transport messages

Plaintext of each Noise transport message is a Remote message JSON. Ceiling **65,535 bytes including the
AEAD tag** (`docs/protocol.md:604`). If the encoded JSON exceeds **48 KiB**, split first into DSH secure
fragments (binary plaintext: `DSHF` = `44 53 48 46`, 1-byte version `1`, uint32 `messageId`, uint16
`index`, uint16 `total`, uint32 `totalBytes`, then ≤48 KiB payload) and encrypt each fragment
(`:605-610`; `SecureMessageCodec` in `packages/protocol/src/index.ts`, 17-byte header,
`SECURE_FRAGMENT_CHUNK_BYTES = 48*1024`, `MAX_SECURE_MESSAGE_BYTES = 4*1024*1024`,
`MAX_IN_FLIGHT_SECURE_MESSAGES = 8`). Reassembly is per `messageId` within one authenticated channel;
duplicates, reordering, length mismatch or overflow close the channel. Each direction keeps its own Noise
nonce/counter; repeated, stale, unauthenticated, oversized or mismatched messages are fatal (`:612`).

### 4.3 Which frame carries ciphertext

| Negotiated | Carrier | Citation |
|---|---|---|
| `relay` with data socket (`transport.relay.attach`) | `relay` frame on the data WebSocket | `docs/protocol.md:600-602`; `adaptive-transport.ts:218-229` |
| `relay` legacy / no attach | `relay` control frame on `/ws/v1/connect` | `docs/protocol.md:601-602` |
| `lan`/`p2p`/`turn` (WebRTC) | binary DataChannel message, no Base64 | `docs/protocol.md:602,117` |

JSON carriers use unpadded Base64URL (`toBase64Url`: `+`→`-`, `/`→`_`, `=` stripped,
`packages/webrtc/src/util.ts:1-12`).

### 4.4 Relay data socket (only when `connect.accepted` had `relayEndpoint` + `relayTicket`)

1. `new WebSocket(<relayEndpoint>)` — no query, no subprotocol. 2. First frame after open
(`docs/protocol.md:646-659`):
```json
{"v":1,"id":"...","type":"relay.attach","timestamp":1786000000000,"payload":{"connectionId":"01KCONN...","deviceId":"<own deviceId>","peerDeviceId":"<peer deviceId>","ticket":"dshrt.<payload>.<signature>"}}
```
3. Await `relay.ready`, validating `payload.connectionId === connectionId` and, when assigned,
`payload.epoch === relayEpoch` (`adaptive-transport.ts:796-804`); attach timeout 15 s (`:775-781`).
4. Then only target-matching `relay`, `secure.handshake`, `ping`/`pong` and `relay.detach` are legal.
`relay.detach` = peer gone: close the Noise connection and rebuild the whole connection, never reuse old
Noise state (`docs/protocol.md:661-664`). 5. Tickets are per device, per connection, bound to `aud`,
`nodeId`, `connectionId`, device pair, `epoch` and expiry; never send them on the Control WebSocket
(`:509-517,661`). 6. One active attach per device per connection (`:662`).

## 5. Pairing / QR (device-pairing v1)

Normative: `docs/device-pairing-v1.md`. Not implemented by `apps/server` (no `device-pairing` routes), so
offer QR pairing only when `GET /api/v1/auth/oauth/providers` returns
`capabilities.devicePairing === "dsh-pairing-v1"` (`:295-303`).

QR payloads (§`:304-322`): preferred `fragment-ticket-v1` = `https://<server>/pair#v1.<ticket>` where
`<ticket>` is the session `scanSecret` (32 random bytes, canonical unpadded Base64URL, 43 chars). Accept
only path `/pair`, no userinfo, no query, fragment `^v1\.[A-Za-z0-9_-]{43}$`, total text ≤2048 bytes,
HTTPS unless local-dev; never open a browser. Legacy JSON (`:13-27`):
```json
{"type":"dsh.remote.pairing","v":1,"serverUrl":"https://dsh.r2049.cn","sessionId":"<UUID>","expiresAt":1790000000000,"serverPublicKey":"<43 chars>","scanSecret":"<43 chars>","host":{"deviceId":"...","name":"...","role":"host","platform":"desktop","identityKey":"...","clientVersion":"..."}}
```
`serverUrl` must be a canonical origin. Show fingerprint `lowercaseHex(SHA256(decodedIdentityKey))`
(`:28-51`).

Proof on every POST except session creation (`:52-83`):
```
X-DSH-Pairing-Proof: <base64url(HMAC-SHA256(proofKey, message))>
shared   = X25519(localDevicePrivateKey, serverPublicKey)
proofKey = HKDF-SHA256(IKM=shared, salt=UTF8(sessionId), info=UTF8("dsh-pairing-v1/"+side), L=32)
bodyHash = lowercaseHex(SHA256(UTF8(rootJsonText)))        # exact bytes sent, NOT JCS
message  = UTF8("POST\n" + exactPath + "\n" + bodyHash)    # e.g. ".../sessions/<id>/mobile/status"
```
`side` is `"mobile"` for all phone requests (`"host"` for the desktop). Golden vector
`fixtures/pairing/v1/proof.json`: `sessionId 019a0000-0000-7000-8000-000000000001`,
`devicePrivateKey "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA"`,
`serverPublicKey "WGmv9FBUlzLLqu1eXfmzCm2jHLDldCutWtShp2jxpns"`; host status (`{}`) →
`proofKey "agYkw6R_tCbGdoMvyfLpezYAYzBr7JM2pKse6XfOmR0"`, proof
`"91fmfY_gpU9ToA2cU13yoyRb9IdFqoqChvDUu11Befg"`; mobile status proof `"3izg2tEapIkukkVFqJc7cPhHHtGLUEgHzs8f_O0r-Ag"`;
host confirm `{"submissionId":"fixed-submission-0001","verificationCode":"00123456"}` →
bodyHash `6afb352cc3d384d4459c5f8162ab3053507cd474ba9262fc2c96ca5dbc4f3a2f`.

Order (phone side):
1. Host creates `POST /api/v1/device-pairing/sessions` (no Bearer/proof) →
   `{"v":1,"sessionId":"<UUID>","expiresAt":1790000000000,"serverPublicKey":"<43>","scanSecret":"<43>","host":{...}}`,
   TTL 180 s (`:87-126`). For fragment tickets the phone instead calls
   `POST /api/v1/device-pairing/resolve` `{"ticket":"<43 chars>"}` → same shape; read-only, does not
   consume the claim (`:323-339`).
2. Phone claims: `POST /api/v1/device-pairing/sessions/{id}/claim` (mobile proof) with
   `{"scanSecret":"<from QR>","device":{"deviceId":"<uuid>","name":"My phone","role":"client","platform":"android","identityKey":"<43>"},"deepseekUserId":"optional"}`
   → `{"state":"claimed","verificationCode":"00123456","expiresAt":...}`. Code = exactly 8 ASCII digits
   (leading zeros kept); first valid claim fixes the phone identity; retries must resend identical bytes to
   recover the same code (`:127-146`).
3. Phone shows the code and polls `POST .../{id}/mobile/status` (mobile proof, body `{}`) every 2–3 s,
   honouring 429 `RATE_LIMITED`/`PAIRING_BUSY` (`:147-204`) →
   `{"v":1,"sessionId","state","expiresAt","recoverUntil","failureReason","attemptConsumed","submissionId","host","mobile","credentials"}`;
   `state` ∈ `created|claimed|approved|completed|failed|cancelled|expired`; `mobile` null before claim; on
   `completed`, `credentials` holds **your** side only:
   `{"account":"dsh-device:<UUID>","accountKind":"device_only","device":{...},"inboundOnly":false,"pairingRestricted":true,"tokens":{"accessToken","accessTokenExpiresAt","refreshToken","refreshTokenExpiresAt"}}`.
4. Host confirms: `POST .../{id}/host/confirm` (host proof) `{"submissionId":"<16-128 chars>","verificationCode":"00123456"}`;
   wrong code → HTTP 200 `state:"failed", failureReason:"verification_failed"`; malformed → 422; different
   submission/content → `409 PAIRING_ATTEMPT_USED` (`:205-227`).
5. Phone finishes on `completed`: verify own `deviceId`/`identityKey`/`role:"client"`, the pinned Host
   identity and the token pair, persist, then auto-connect that Host. It never calls `host/confirm`
   (`:340-352`).
6. Relations: `GET /api/v1/device-memberships?limit=50&cursor=<last-membership-id>` (device Bearer)
   → `{"items":[{"membershipId","authorizedAt","peer":{...}}],"nextCursor":null}`;
   `DELETE /api/v1/device-memberships/{peerDeviceId}` (`:237-253`). Later refreshes use §2.5.

Keys: X25519 keypair from 32 random bytes plus `deviceId = Crypto.randomUUID()`, generated locally and
never exported beyond the public key (`packages/app-core/src/services/storage.ts:80-91`); identity is
isolated per Server origin and per role (`docs/end-to-end-encryption.md:39,129`).

Pairing errors (`:254-279`): `422 INVALID_MESSAGE`; `401 PAIRING_PROOF_INVALID`/`PAIRING_SCAN_INVALID`;
`404 PAIRING_NOT_FOUND`; `409 PAIRING_NOT_CLAIMED`/`PAIRING_CLOSED`/`PAIRING_ATTEMPT_USED`/`PAIRING_DEVICE_CONFLICT`;
`403 WEB_ACCESS_DENIED`/`DEVICE_SCOPE_REQUIRED`/`PAIRING_REQUIRED`; `429 RATE_LIMITED`/`PAIRING_BUSY`;
`503 AUTHORIZATION_SYNC_PENDING`; `PAIRING_ACCOUNT_CONFLICT` / `HOST_DEVICE_LIMIT_REACHED` arrive as HTTP
200 `state:"failed"` + `failureReason`. Limits: create 5/min/IP, requests 120/min/IP, resolve 30/min/IP.

## 6. What to persist between launches

Reference: Expo SecureStore, `keychainAccessible: WHEN_UNLOCKED_THIS_DEVICE_ONLY`
(`packages/app-core/src/services/storage.ts`).

| Key | Content | Rule |
|---|---|---|
| `dshremote.server.v1` | normalized base URL | user-editable, re-validate with §1 rules on load |
| `dshremote.identity.v1` | `{deviceId,name,platform:"android",publicKey,privateKey}` | private key never leaves the device; regenerate only on `DEVICE_OWNERSHIP_REQUIRED`/`DEVICE_REVOKED` |
| `dshremote.credentials.v1` | `{serverUrl,deviceId,authorizationMethod:"account"\|"owned_device",account?,accessToken,accessTokenExpiresAt,refreshToken,refreshTokenExpiresAt}` | valid only when **both** `serverUrl` and `deviceId` match; replace atomically; never persist the account/web token (`server-session-manager.ts:32`) |
| `dshremote.trusted-hosts.v1` | pinned `{deviceId,identityKey,fingerprint,name}` | pin on first authorized use; a changed key for a known `deviceId` fails closed (`device-directory.ts:61-73`) |
| `dshremote.last-connected-device.v1` | last Host `deviceId` | convenience |
| `dshremote.gateway.v1.<sha256(scope)>` | `standard` vs pro gateway | may only hold base URL or `proGateway(baseUrl)` (`connection-actions.ts:102-105`; key built at `storage.ts:142`) |

Types: `DeviceIdentity`, `DeviceCredentials`, and `RemoteDevice` whose `identityKey` is documented as
"Pinned Noise static X25519 public key; never replaced by a Server response" plus `membershipId`,
`online`, `trusted`, `fingerprint?`, `attentionDigest?` (`packages/app-core/src/types.ts`).
Expiry rules: refresh at `accessTokenExpiresAt <= now + 30_000`, and only while
`refreshTokenExpiresAt > now + 30_000`; otherwise force re-login (`server-session-manager.ts:127-149`).
Trust the Server's absolute `expiresAt`, never a local countdown (`docs/protocol.md:113`). Never log
tokens; the Server filters `hello.payload.accessToken` (`docs/protocol.md:447`).

Not persisted: account/web tokens, `scanSecret` after pairing, Noise session keys and fragment buffers
(memory only, destroyed on close — `docs/end-to-end-encryption.md:132`), `relayTicket` (per connection).

## 7. Limits and error codes

| Limit | Value | Citation |
|---|---|---|
| `hello` deadline | 5 s | `docs/protocol.md:2009`, `index.ts:99` |
| Control JSON frame / relay control frame | 64 KiB / 1 MiB | `docs/protocol.md:2011-2012`, `index.ts:68-69` |
| Reassembled secure message | 4 MiB | `docs/protocol.md:2013` |
| Secure fragment payload | 48 KiB | `docs/protocol.md:605-607`, `index.ts:70` |
| Noise transport message | 65,535 bytes incl. tag | `docs/protocol.md:604` |
| Heartbeat interval / disconnect | 25 s / 75 s | `docs/protocol.md:2033-2034`, `index.ts:103-105` |
| RPC text input | 64 KiB | `docs/protocol.md:2019` |
| Pending RPC per connection | 128 | `docs/protocol.md:2030`, `index.ts:107` |
| ICE candidates per connection | 256 | `docs/protocol.md:2032`, `index.ts:111` |
| Host registration code TTL | 10 min | `docs/protocol.md:2010`, `index.ts:101` |
| Pairing session TTL / recovery window | 180 s / +300 s | `docs/device-pairing-v1.md:87-126` |
| Pairing request body | 8192 bytes | `docs/device-pairing-v1.md:13-27` |

Codes (`docs/protocol.md:1945-2003`): protocol/version `INVALID_MESSAGE`, `UNSUPPORTED_VERSION`,
`CAPABILITY_NOT_SUPPORTED`, `METHOD_NOT_FOUND`, `METHOD_NOT_ALLOWED`, `REQUEST_CONFLICT`,
`FRAME_TOO_LARGE`, `RATE_LIMITED` (`:1947`); auth/device `AUTH_REQUIRED`, `AUTH_INVALID`,
`ACCOUNT_AUTH_REQUIRED`, `TOKEN_EXPIRED`, `DEVICE_NOT_FOUND`, `DEVICE_REVOKED`,
`DEVICE_OWNERSHIP_REQUIRED`, `MEMBERSHIP_REQUIRED`, `PEER_IDENTITY_MISMATCH`,
`HOST_REGISTRATION_CODE_NOT_FOUND|EXPIRED|CONSUMED` (`:1958`); connection/transport `HOST_OFFLINE`,
`CONNECTION_NOT_FOUND`, `CONNECTION_FAILED`, `CONNECTION_REPLACED`, `P2P_FAILED`, `TURN_UNAVAILABLE`,
`RELAY_UNAVAILABLE`, `SLOW_CONSUMER`, `SECURE_CHANNEL_FAILED` (`:1973`); harness `HARNESS_UNAVAILABLE`,
`HARNESS_VERSION_INCOMPATIBLE`, `RESPONSE_TOO_LARGE`, `SESSION_NOT_FOUND`, `SESSION_NOT_READY`,
`AGENT_BUSY`, `PERMISSION_DENIED`, `PERMISSION_NOT_PENDING`, `RPC_TIMEOUT`, `FULL_RESYNC_REQUIRED`,
`INTERNAL_ERROR` (`:1985`). Extension prefixes `CODEX_*`, `FILE_VIEWER_*`, `UPLOAD_*`.

## 8. Conflicts and UNVERIFIED items

1. **Shutdown close code** — `docs/protocol.md:1904-1906` (self-hosted `4009`, hosted `4001`) matches
   `apps/server/src/gateway.ts:758` with `SERVER_SHUTDOWN_CLOSE_CODE` = `4009`
   (`packages/protocol/src/index.ts:64`). Rule stands: classify by `(code, reason)` and treat
   `4001|4009|1013` with reason `server shutdown` as one semantic.
2. **`hello.ack.capabilities` absent** — docs say "only `transport.relay`" (`docs/protocol.md:451`); the
   reference client recomputes the intersection instead
   (`acceptNegotiatedCapabilities(offered, payload.capabilities)`, `adaptive-transport.ts:347-350`).
   Relay-only code is unaffected; WebRTC code should follow the docs' conservative reading.
3. **HTTP for private hosts** — `docs/network.md:55` allows HTTP only for localhost, while
   `server-url.ts:50` allows any private/CGNAT IPv4 and ULA/link-local IPv6. Code is more permissive;
   choose deliberately.
4. **Hosted-vs-self-hosted REST surface** — `docs/protocol.md` documents 2FA, OAuth, `register-with-code`,
   `register-owned-role`, `browser-authorizations/exchange`, `host-registration-codes`,
   `routing/hosts`, `turn/credentials` and pairing, but `apps/server/src/server.ts` implements only a
   subset (no 2FA, OAuth, pairing, `routing/hosts`, `host-registration-codes`,
   `browser-authorizations/exchange`). A client MUST tolerate `404 METHOD_NOT_FOUND` and fall back (§2.3,
   §2.9, §5).
5. **Relay node** — no relay implementation ships here; only the client side
   (`packages/webrtc/src`) and the contract (`docs/protocol.md:509-517,621-664`). **UNVERIFIED**: `relayTicket`
   byte layout (`dshrt.<payload>.<signature>`), signature algorithm, `epoch` semantics, and the node's own
   error frames/close codes.
6. **Hosted Server internals** — the multi-account Server, Remote Web, Admin and the relay fleet live in a
   separate repository (`docs/server.md`); their status codes for hosted-only routes are **UNVERIFIED**
   beyond the envelope and code list in `docs/protocol.md`.
7. **`clientVersion` in `hello`** — normative text asks plugins to report it (`docs/protocol.md:412-414`)
   and it is optional on the wire; the Android `AdaptiveTransport` does not send it. Sending it is safe;
   the Server must not require it. **UNVERIFIED**: whether the hosted Server's last-client-wins path
   (`docs/protocol.md:553-554`) actually keys off `hello.clientVersion`.
8. **Hosted-only membership routes** — `/api/v1/devices/self/membership` statuses and
   `device-web-login` are known only from the app parser (`api.ts:204-220`); field names are
   authoritative, their error codes are **UNVERIFIED**.
