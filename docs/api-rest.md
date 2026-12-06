# DSH Remote — HTTP / WebSocket API contract for a third-party Android (watch) client

Every claim carries a `path:line` reference. **All paths are relative to the checkout `ds-harness-remote/`** (this file lives one level above it). `docs/*.md` there is the *normative* protocol text; `apps/server/**` is the *minimal single-account self-host* implementation; `packages/app-core/src/services/api.ts` is the *production Android/iOS client* and is the best evidence of what the real hosted service (`https://dsh.r2049.cn`) returns.

Legend: **[SPEC]** = normative doc statement, **[CODE]** = verified implementation behaviour, **[GAP]** = not found in repo.

---

## 1. Base URL & transport

### 1.1 Default origin

| What | Value | Evidence |
|---|---|---|
| Default server | `https://dsh.r2049.cn` | `docs/protocol.md:204`; `packages/plugin/src/server-api.ts:611-613` |
| "Pro" data plane for that host | `https://pro.r2049.cn` | `packages/app-core/src/lib/server-url.ts:59-63` |
| Test pair | `https://test-dsh.r2049.cn` → `https://test-pro.r2049.cn` | same |

The origin is the *only* configurable part. Both client implementations refuse anything but a bare origin: `normalizeServerUrl` rejects userinfo, query, fragment and any non-`/` path, and returns `url.origin` (`packages/app-core/src/lib/server-url.ts:38-57`; `packages/plugin/src/config.ts:312-329`).

```
https://<host>[:port]        ← stored and used verbatim; no path prefix exists
```

### 1.2 TLS expectations

- **[SPEC]** "生产 Server 必须使用 HTTPS；只有 localhost 开发环境允许 HTTP" (`docs/network.md:55`).
- **[CODE]** Android client: `http:` is accepted only for `127.0.0.1`, `localhost`, `10.0.2.2`, `::1`, RFC1918, `169.254.0.0/16`, `100.64.0.0/10`, `fc00::/7`, `fe80::/10` (`packages/app-core/src/lib/server-url.ts:41-52`).
- **[CODE]** Host/plugin additionally allows an explicit CIDR allowlist (`httpServerAllowlist`, env `DSH_REMOTE_HTTP_SERVER_ALLOWLIST`) (`docs/network.md:57-69`, `packages/plugin/src/config.ts:312-318`).
- Token must never travel in a URL or be logged (`docs/network.md:45-55`). Redirects are errors: the plugin fetches with `redirect: 'error'` (`packages/plugin/src/host-pairing.ts:190-215`).

### 1.3 Common headers

Request headers actually sent (and all that the server needs):

| Header | Value | Evidence |
|---|---|---|
| `Accept` | `application/json` | `packages/app-core/src/services/api.ts:387-392` |
| `Content-Type` | `application/json` (required, else **415**) | `packages/app-core/src/services/api.ts:387-392`; `apps/server/src/server.ts:101-111` |
| `Authorization` | `Bearer <accessToken>` — **either an account token or a device token**, never both | `packages/plugin/src/server-api.ts:804-851`; `docs/protocol.md:200-236` |
| `Origin` | must equal the configured origin for **API** and **WS** calls | `apps/server/src/server.ts:254-255`; `apps/server/src/gateway.ts:163-176` |
| `X-DSH-Pairing-Proof` | base64url HMAC, pairing POSTs only (§5.5) | `docs/device-pairing-v1.md:56-79` |
| `X-DSH-Native-Origin` | only for runtimes whose native WS omits the port (HarmonyOS). Omit on Android. | `apps/server/src/gateway.ts:163-176`; `docs/harmony-client.md:11` |

**[GAP] No `User-Agent` is set or validated. No device-id / client-id / API-key header exists. There is no `X-Request-Id` request header** (the server *generates* one in the error body).

Browser-only cookie (ignored by native clients): `Set-Cookie: dsh_session=<token>; Path=/; HttpOnly; SameSite=Strict; Max-Age=28800` (`apps/server/src/server.ts:198`).

Response headers on every API response: `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, strict CSP (`apps/server/src/server.ts:201-204`); on throttled responses `Retry-After: 60` (`apps/server/src/server.ts:208`).

### 1.4 Envelope shape — there is **no** `{ok,data}` wrapper

**[SPEC]** "成功响应直接返回 endpoint 定义的 schema（不使用 `{ok,data}` 包装）" (`docs/protocol.md:137-153`). A successful `POST /api/v1/auth/login` returns the token object at the top level; a list endpoint returns `{ "items": [...], "nextCursor": null }`.

### 1.5 Error body

Error envelope (`docs/protocol.md:139-153`; same shape produced by `apps/server/src/server.ts:209`, parsed by `packages/app-core/src/services/api.ts:422-431`):

```json
{
  "error": {
    "code": "HOST_REGISTRATION_CODE_EXPIRED",
    "message": "The host registration code has expired.",
    "requestId": "01K2W6Z9Y8Q4V3T2S1R0P9N8M7",
    "retryable": false,
    "details": {}
  }
}
```

- `code` — stable machine string (list below); `message` — human text; `requestId` — server-generated, quote it in bug reports; `retryable` — retry the *same* request only when `true`; `details` — optional, endpoint specific.
- The minimal self-host server returns `message` equal to `code` and `requestId` as a UUIDv4 (`apps/server/src/server.ts:209`) — do not depend on `message` wording.
- Legacy fallback the Android client still tolerates: `{ "detail": "...", "code": "..." }` (`packages/app-core/src/services/api.ts:16-24`, `422-431`).
- **401/403 without a parseable envelope must not be read as "token revoked"**; the Android client treats it as `CONNECTION_FAILED` / `invalid_error_envelope` (`packages/plugin/src/server-api.ts:804-851`; `docs/protocol.md:286-301`).

Status conventions: `401` auth missing/invalid · `403` wrong scope (e.g. `DEVICE_SCOPE_REQUIRED`, `WEB_ACCESS_DENIED`) · `404` unknown object · `409` conflict · `413` body too large · `415` bad content type · `422` schema violation (`INVALID_MESSAGE`) · `429` throttled · `503` authorization sync pending.

### 1.6 Error code list (complete, from the normative table)

`docs/protocol.md:1945-2003`:

```
INVALID_MESSAGE              UNSUPPORTED_VERSION        CAPABILITY_NOT_SUPPORTED
METHOD_NOT_FOUND             METHOD_NOT_ALLOWED         REQUEST_CONFLICT
FRAME_TOO_LARGE              RATE_LIMITED
AUTH_REQUIRED                AUTH_INVALID               ACCOUNT_AUTH_REQUIRED
TOKEN_EXPIRED                DEVICE_NOT_FOUND           DEVICE_REVOKED
DEVICE_OWNERSHIP_REQUIRED    MEMBERSHIP_REQUIRED        PEER_IDENTITY_MISMATCH
HOST_REGISTRATION_CODE_NOT_FOUND  HOST_REGISTRATION_CODE_EXPIRED  HOST_REGISTRATION_CODE_CONSUMED
HOST_OFFLINE                 CONNECTION_NOT_FOUND       CONNECTION_FAILED
CONNECTION_REPLACED          P2P_FAILED                 TURN_UNAVAILABLE
RELAY_UNAVAILABLE            SLOW_CONSUMER              SECURE_CHANNEL_FAILED
HARNESS_UNAVAILABLE          HARNESS_VERSION_INCOMPATIBLE  RESPONSE_TOO_LARGE
SESSION_NOT_FOUND            SESSION_NOT_READY          AGENT_BUSY
PERMISSION_DENIED            PERMISSION_NOT_PENDING     RPC_TIMEOUT
FULL_RESYNC_REQUIRED         INTERNAL_ERROR
```

Pairing adds (`docs/device-pairing-v1.md:256-270`): `PAIRING_PROOF_INVALID`, `PAIRING_SCAN_INVALID`, `PAIRING_NOT_FOUND`, `PAIRING_NOT_CLAIMED`, `PAIRING_CLOSED`, `PAIRING_ATTEMPT_USED`, `PAIRING_DEVICE_CONFLICT`, `PAIRING_BUSY`, `WEB_ACCESS_DENIED`, `DEVICE_SCOPE_REQUIRED`, `PAIRING_REQUIRED`, `AUTHORIZATION_SYNC_PENDING`.
Business failures that arrive **inside HTTP 200** as `state=failed` + `failureReason`: `PAIRING_ACCOUNT_CONFLICT`, `HOST_DEVICE_LIMIT_REACHED`, `verification_failed` (`docs/device-pairing-v1.md:176-181`, `256-270`).
Reserved extension prefixes: `CODEX_*`, `FILE_VIEWER_*`, `UPLOAD_*` (`docs/protocol.md:1945-2003`).

---

## 2. Email/password auth

Two credential classes exist and are **not interchangeable**:

| Credential | Header | Grants | Evidence |
|---|---|---|---|
| **Account (web) token** from `/auth/login` | `Authorization: Bearer` | account-scoped calls; **only** authorises device registration + pairing discovery. Cannot open a WS. | `packages/app-core/src/services/api.ts:246`; `docs/protocol.md:200-236` |
| **Device token pair** from `/devices/register` or pairing | `Authorization: Bearer` | that one device: `/api/v1/devices`, presence, WS `hello.accessToken` | `docs/protocol.md:200-236`, `394-423` |

### 2.1 Login

`POST /api/v1/auth/login` — `packages/app-core/src/services/api.ts:247-259`; `packages/plugin/src/server-api.ts:267-271`; `apps/server/src/server.ts:272-278`.

```json
{ "email": "user@example.com", "password": "hunter2" }
```

`email` 1..254 chars (trimmed client-side), `password` 1..1024, `.strict()` — extra keys are a 422 (`apps/server/src/server.ts:88`).

Success (HTTP 200):

```json
{
  "token": "eyJhbGciOi…",
  "expiresAt": 1767225600000,
  "account": "user@example.com",
  "profile": { "displayName": "user@example.com" },
  "isAdmin": false
}
```

- `token` ≥16 chars, `expiresAt` = Unix **milliseconds**, `account` 1..254, `isAdmin` boolean (`packages/plugin/src/server-api.ts:910-925`; `packages/app-core/src/services/api.ts:268-282`).
- `profile.displayName` is the only nested field read; treat `profile` as optional (`apps/server/src/server.ts:199` supplies `{displayName: account}`, `packages/app-core/src/services/api.ts:198-202` only reads `account`).
- Self-host session lifetime is **8 h** (`expiresAt = Date.now() + 8*3600_000`, `apps/server/src/server.ts:278`).

### 2.2 2FA / challenge flow

**[SPEC]** The login endpoint may answer with a challenge instead of a token. The Android client detects exactly this shape (`packages/app-core/src/services/api.ts:247-259`; `packages/plugin/src/server-api.ts:273-278`):

```json
{
  "twoFactorRequired": true,
  "challenge": "VJ0k…43-chars-of-base64url…9Q"
}
```

`challenge` must match `^[A-Za-z0-9_-]{43}$` (32 raw bytes, canonical base64url, no padding). Then:

`POST /api/v1/auth/2fa/verify` — `packages/app-core/src/services/api.ts:261-266`; `packages/plugin/src/server-api.ts:267-272`:

```json
{ "challenge": "VJ0k…43-chars-of-base64url…9Q", "code": "123456" }
```

Success = the **same** body as §2.1 (`token`, `expiresAt`, `account`, `profile`, `isAdmin`).

**[GAP]** No TOTP/2FA implementation exists in `apps/server` — the endpoint and the challenge contract are client-side only (the challenge is issued by the hosted service). No enrolment endpoint, no backup codes, no `otpauth://` URI is present in this repo.

### 2.3 Register this device (account token → device token)

`POST /api/v1/devices/register` with the **account** Bearer (`docs/protocol.md:200-236`; `packages/app-core/src/services/api.ts:285-301`; `packages/plugin/src/server-api.ts:718-752`):

```json
{
  "v": 1,
  "device": {
    "deviceId": "018f4c1e-6f0f-7a3b-9d2e-5c1b8a7f0001",
    "name": "Pixel Watch 3",
    "role": "client",
    "platform": "android",
    "identityKey": "B6N8vBQgk8i3VdwbEOhstCY3StFqqFPtC9_AsrhtHHw",
    "clientVersion": "1.4.2"
  }
}
```

Field rules (`docs/protocol.md:166-191`): `deviceId` UUID/ULID; `name` ≤128 **bytes** (`MAX_DEVICE_NAME_LENGTH = 128`, `packages/protocol/src/index.ts:86`); `role` `host|client`; `platform` must match `[a-z0-9][a-z0-9._-]*` and ≤64 bytes; `identityKey` = 32-byte X25519 public key, canonical base64url, exactly 43 chars; `clientVersion` 1..64 bytes; **a client descriptor must not carry `harnessVersion`**; re-registering the same `deviceId` with a different `identityKey` must be rejected.

Response (HTTP 200) — `docs/protocol.md:200-236`:

```json
{
  "accessToken": "dsha_…",
  "accessTokenExpiresAt": 1767225600000,
  "refreshToken": "dshr_…",
  "refreshTokenExpiresAt": 1769817600000
}
```

Tokens are 16..8192 UTF-8 bytes, opaque; expiries are positive safe integers (ms).

### 2.4 Refresh

`POST /api/v1/auth/refresh` (`docs/protocol.md:286-301`; `packages/app-core/src/services/api.ts:303-309`; `packages/plugin/src/server-api.ts:517-568`):

```json
{ "deviceId": "018f4c1e-6f0f-7a3b-9d2e-5c1b8a7f0001", "refreshToken": "dshr_…" }
```

→ same four-field pair object as §2.3. The server rotates the refresh token; re-submitting the *direct predecessor* is idempotent and returns its successor. A 401/403 that is not a valid error envelope must **not** be treated as revocation — retry once, then surface it.

### 2.5 Logout

Two distinct operations:

- Device sign-out: `DELETE /api/v1/devices/self` → `{ "status": "revoked" }` (`apps/server/src/server.ts:320-321`; `packages/app-core/src/services/api.ts:222-224`; `packages/plugin/src/server-api.ts:244-247` drops all local credentials afterwards).
- Web session: `POST /api/v1/auth/logout` → `{ "status": "ok" }` an d clears the cookie (`apps/server/src/server.ts:284-286`).

### 2.6 Who am I

- `GET /api/v1/auth/me` (**account** token) → `{ "account": "user@example.com", "profile": { "displayName": "user@example.com" }, "isAdmin": false }` (`apps/server/src/server.ts:283`, `199`; `packages/app-core/src/services/api.ts:198-202` reads only `account`).
- `GET /api/v1/me` (**device** token) → this device's own descriptor, same schema as `GET /api/v1/devices/{id}` (`apps/server/src/server.ts:323`).

### 2.7 Account-level extras (optional for a watch)

```json
// POST /api/v1/auth/device-web-login  (device Bearer)
{ "token": "eyJ…" }        // then open  <baseUrl>/pricing?token=<token>
// GET /api/v1/devices/self/membership
{ "status": "active", "expiresAt": 1769817600000 }
```

`status` ∈ `none | active | expired | revoked` (`packages/app-core/src/services/api.ts:204-220`). `GET /api/v1/auth/oauth/providers` is the capability-discovery endpoint (§5.8).

**[GAP]** Sign-up, password reset, E-mail verification, "login with refresh token only" and account deletion endpoints: **not found in repo**.

---

## 3. Device list

### 3.1 List hosts

`GET /api/v1/devices?limit=50&cursor=<opaque>` — device Bearer (`docs/protocol.md:340-364`; `packages/app-core/src/services/api.ts:312-316`; `packages/plugin/src/server-api.ts:576-601`).

```json
{
  "items": [
    {
      "deviceId": "018f4c1e-6f0f-7a3b-9d2e-5c1b8a7f0002",
      "name": "Studio PC",
      "role": "host",
      "platform": "win32",
      "membershipId": "account:9f2c1d7a4b6e8c03",
      "online": true,
      "lastSeenAt": 1767225599000,
      "clientVersion": "0.9.14",
      "harnessVersion": "0.9.14",
      "attentionDigest": "…"
    }
  ],
  "nextCursor": null
}
```

- Only **same-account hosts** are returned; a client token sees hosts, not other clients (`docs/protocol.md:340-364`; `apps/server/src/server.ts:331-338` returns 403 `MEMBERSHIP_REQUIRED` when the caller is a host).
- `limit` 1..100 default 50; `cursor` opaque ≤512 chars; cursor-only request defaults to 50; ordering is keyset by `deviceId` ascending; read all pages (8 concurrent max).
- **`identityKey` is deliberately absent from list items** (`docs/protocol.md:340-364`; `apps/server/src/server.ts:331-338`).
- `online` = live WS peer today (`apps/server/src/gateway.ts` peer set; `apps/server/src/server.ts:240-249`), `lastSeenAt` ms epoch, `attentionDigest` present only when the Host published one.
- Bad cursor → `400 INVALID_MESSAGE`; bad limit/cursor syntax → `422`.

### 3.2 Single device / presence

```json
// GET /api/v1/devices/{deviceId}
{ "deviceId": "018f…0002", "name": "Studio PC", "role": "host", "platform": "win32",
  "identityKey": "WGmv9FBUlzLLqu1eXfmzCm2jHLDldCutWtShp2jxpns",
  "clientVersion": "0.9.14", "harnessVersion": "0.9.14", "online": true,
  "lastSeenAt": 1767225599000, "membershipId": "account:9f2c1d7a4b6e8c03" }
// GET /api/v1/devices/{deviceId}/presence
{ "deviceId": "018f…0002", "online": true, "lastSeenAt": 1767225599000, "attentionDigest": "…" }
```

(`packages/app-core/src/services/api.ts:319-339`; `packages/plugin/src/server-api.ts:603-606`, `653`, `1018-1025`; `apps/server/src/server.ts:347-359`.) This is the endpoint that returns `identityKey`, and it is the one the **Host** uses to verify the client (`docs/protocol.md:340-364`).

Host routing (hosted service only): `GET /api/v1/routing/hosts/{hostId}` → `{ "lane": "standard" | "pro", "apiBaseUrl": "...", "deviceWsUrl": "..." }`; 404 means "use the origin you already have" (`packages/app-core/src/services/api.ts:341-356`).

### 3.3 Revoke / rename

| Operation | Call | Response |
|---|---|---|
| Account revokes one of its devices | `DELETE /api/v1/account/devices/{deviceId}` | `{ "status": "revoked" }` |
| Rename from account | `PATCH /api/v1/account/devices/{deviceId}` `{ "name": "…" }` | device object |
| Rename via legacy path | `POST /api/v1/devices/{deviceId}/name` `{ "name": "…" }` (1..80) | device object |
| Leave / revoke self | `DELETE /api/v1/devices/self` | `{ "status": "revoked" }` |
| Revoke one pairing relation | `DELETE /api/v1/device-memberships/{peerDeviceId}` | `{ "status": "revoked" }` (403 if none) |
| Account device list (web) | `GET /api/v1/account/devices` | `{ "items": [...], "serverUrl": "https://…", "transport": "webrtc" }` |

Evidence: `apps/server/src/server.ts:287-321`, `340-345`; `packages/app-core/src/services/api.ts:222-244`; `docs/device-pairing-v1.md:240-252`.

---

## 4. Relay / WebSocket

There are **two** sockets. Only the first has a fixed URL.

### 4.1 Control socket (fixed template)

```
wss://<server-origin>/ws/v1/connect
```

Exact construction in `packages/app-core/src/lib/server-url.ts:65-70` (`protocol = https ? 'wss:' : 'ws:'`; `pathname = '/ws/v1/connect'`), normative in `docs/protocol.md:368-372`, `docs/network.md:71-77`. No query string, no sub-protocol.

First frame **must** be `hello` within 5 s (`docs/protocol.md:368-372`, `394-423`); nothing else is accepted before `hello.ack`:

```json
{
  "v": 1,
  "id": "01K2W6Z9Y8Q4V3T2S1R0P9N8M7",
  "type": "hello",
  "timestamp": 1767225600000,
  "payload": {
    "role": "client",
    "deviceId": "018f4c1e-6f0f-7a3b-9d2e-5c1b8a7f0001",
    "accessToken": "dsha_…",
    "protocols": [1],
    "clientVersion": "1.4.2",
    "capabilities": ["transport.relay", "transport.relay.attach", "harness.api.v1"]
  }
}
```

`apps/server/src/gateway.ts:461` authenticates the socket by `store.authenticate(p.accessToken).descriptor` — the same **device** token as REST; there is no separate WS ticket for the control socket. `role:"client"` must not send `harnessVersion` (`docs/protocol.md:394-423`).

```json
{
  "v": 1, "id": "01K2W6…", "type": "hello.ack", "timestamp": 1767225600100,
  "payload": {
    "protocol": 1,
    "serverVersion": "0.9.14",
    "connectionSessionId": "01K2W7AB…",
    "heartbeatIntervalMs": 25000,
    "maxControlFrameBytes": 65536,
    "maxRelayFrameBytes": 1048576,
    "capabilities": ["transport.relay", "transport.relay.attach"],
    "webrtcEnabled": true,
    "webrtcFallbackTimeoutMs": 4000
  }
}
```

`protocol` must be `1`; a client must only use capabilities present in the ack (intersection of both sides). Missing intersection ⇒ only `transport.relay` is usable (`docs/protocol.md:427-445`; `packages/webrtc/src/index.ts:164-179`).

WS close codes: `4003` = `CONNECTION_REPLACED` (stop auto-reconnect), `4001` = other protocol close (`apps/server/src/gateway.ts:309`; `docs/network.md:191`).

### 4.2 Relay data socket (server-assigned URL + ticket)

There is **no URL template** in the repo for the relay data plane: the client uses the absolute `wss://…` string the server hands it. `docs/protocol.md:502` example value `wss://relay.example/ws`; `packages/webrtc/src/adaptive-transport.ts:765-845` does `new WebSocket(assignment.relayEndpoint)` verbatim.

How the client obtains it — `connect.request` on the control socket (`docs/protocol.md:472-507`; `packages/webrtc/src/adaptive-transport.ts:347-350`):

```json
{
  "v": 1, "id": "01K2W8…", "type": "connect.request", "timestamp": 1767225601000,
  "payload": { "hostDeviceId": "018f…0002",
               "preferredTransports": ["lan", "p2p", "turn", "relay"] }
}
```

Server → Host `connect.incoming`, then the client receives `connect.accepted` carrying the same assignment (`docs/protocol.md:472-517`; `packages/webrtc/src/adaptive-transport.ts:353-374`):

```json
{
  "v": 1, "id": "01K2W9…", "type": "connect.accepted", "timestamp": 1767225601500,
  "payload": {
    "connectionId": "01K2WA…",
    "relayEndpoint": "wss://relay.example/ws",
    "relayTicket": "dshrt.eyJ2IjoxLCJhdWQiOiJjb25uZWN0In0.c2lnbmF0dXJl",
    "relayNodeId": "relay-bj-1",
    "relayEpoch": 7
  }
}
```

- **Ticket format**: `dshrt.<payload>.<signature>` — a signed, opaque, "short-lived" token bound to `aud`, `nodeId`, `connectionId`, the **device pair** and `epoch` (`docs/protocol.md:472-517`, `644-664`). It is *not* a JWT you should parse; treat it as an opaque string.
- **Expiry**: **[GAP]** no numeric TTL is defined in the repo — the relay node decides. Practical rule: request a fresh `connect.request` rather than caching a ticket, and treat `relay.attach` rejection as "assignment expired".
- **[GAP]** No query parameters are appended by the client; the endpoint string is used as-is.

Attach — **first frame on the data socket** (`docs/protocol.md:644-664`; `packages/webrtc/src/adaptive-transport.ts:782-800`):

```json
{
  "v": 1, "id": "01K2WB…", "type": "relay.attach", "timestamp": 1767225602000,
  "payload": {
    "connectionId": "01K2WA…",
    "deviceId": "018f…0001",
    "peerDeviceId": "018f…0002",
    "ticket": "dshrt.eyJ2IjoxLCJhdWQiOiJjb25uZWN0In0.c2lnbmF0dXJl"
  }
}
```

The node answers `relay.ready`; the client must check `payload.connectionId` and `payload.epoch === relayEpoch` before sending data (`packages/webrtc/src/adaptive-transport.ts:796-800`). Attach timeout default 15 s. One active attach per device per connection; a peer disconnect means full reconnect after `relay.detach` (`docs/protocol.md:644-664`).

Relay frames are the same envelope with `type:"relay"` and a Base64URL Noise ciphertext — the relay never sees plaintext (`docs/protocol.md:644-664`; `docs/network.md:145-151`):

```json
{ "v": 1, "id": "01K2WC…", "type": "relay", "timestamp": 1767225603000,
  "payload": { "connectionId": "01K2WA…", "targetDeviceId": "018f…0002",
               "counter": 42, "ciphertext": "q8Z…" } }
```

Limits: control JSON ≤ 64 KiB, relay control JSON ≤ 1 MiB, reassembled secure message ≤ 4 MiB, business message fragmentation above 48 KiB (`docs/protocol.md:374-390`, `2005-2035`; `docs/network.md:179-187`).

**Minimum protocol version**: v1 only. Server picks the highest common member of `protocols`; if none, `UNSUPPORTED_VERSION` + close (`docs/protocol.md:121-135`).

---

## 5. Device pairing (QR)

Reference implementation of the QR: `packages/plugin/src/host-pairing.ts`; contract types: `packages/plugin/src/pairing-contract.ts`; normative text: `docs/device-pairing-v1.md`; byte-exact vectors: `fixtures/pairing/v1/proof.json`.

**Pairing yields device credentials directly** — no password, no OAuth, no web token, and **no separate `devices/register` call** (`docs/device-pairing-v1.md:349`; the completed state itself carries the token pair, `docs/device-pairing-v1.md:185-199`).

### 5.1 Two QR formats, selected by capability

Discovery first: `GET /api/v1/auth/oauth/providers` (no auth). If its top-level `capabilities` contains `"devicePairing": "dsh-pairing-v1"`, pairing exists; if it *also* contains `"devicePairingQr": "fragment-ticket-v1"` the QR is the compact form (`docs/device-pairing-v1.md:295-337`; `packages/plugin/src/host-pairing.ts:49-70`).

```json
{
  "capabilities": { "devicePairing": "dsh-pairing-v1", "devicePairingQr": "fragment-ticket-v1" },
  "items": []
}
```

### 5.2 Format A (legacy, still valid) — full JSON QR, schema v1

Rendered by `packages/plugin/src/host-pairing.ts:180-185` as `JSON.stringify({ type:'dsh.remote.pairing', ...session, serverUrl })`:

```json
{
  "type": "dsh.remote.pairing",
  "v": 1,
  "serverUrl": "https://dsh.r2049.cn",
  "sessionId": "019a1234-5678-7abc-8def-0123456789ab",
  "expiresAt": 1767225780000,
  "serverPublicKey": "WGmv9FBUlzLLqu1eXfmzCm2jHLDldCutWtShp2jxpns",
  "scanSecret": "Zj3c0V9mS2pQxR8tLk4bN7wYgH1dA6eF5uI0oP",
  "host": {
    "deviceId": "018f4c1e-6f0f-7a3b-9d2e-5c1b8a7f0002",
    "name": "Studio PC",
    "role": "host",
    "platform": "win32",
    "identityKey": "B6N8vBQgk8i3VdwbEOhstCY3StFqqFPtC9_AsrhtHHw",
    "clientVersion": "0.9.14",
    "harnessVersion": "0.9.14"
  }
}
```

Rules: `type` exact string `"dsh.remote.pairing"`; `v` must be `1` (any other version is unsupported); `serverUrl` is a canonical origin (no userinfo/path/query/fragment); `scanSecret` = 32 random bytes, canonical base64url, exactly 43 chars; `serverPublicKey` = ephemeral X25519, 43 chars; `expiresAt` is Unix ms and the session TTL is fixed at **180 s** (`docs/device-pairing-v1.md:89-108`, `112-125`). Host fingerprint shown to the user = `lowercaseHex(SHA256(raw 32-byte identityKey))` (`docs/device-pairing-v1.md:125`; `packages/plugin/src/host-pairing.ts:33`).

### 5.3 Format B — `fragment-ticket-v1`

The QR contains **only a URL**; session id, host descriptor and keys are *not* in the QR and must be fetched from the server (`docs/device-pairing-v1.md:304-337`):

```
https://dsh.r2049.cn/pair#v1.<ticket>
```

- `ticket` **is** the `scanSecret` (same 32 bytes, 43 base64url chars, no padding). Rendered at `packages/plugin/src/host-pairing.ts:180-185` as `` `${serverUrl}/pair#v1.${scanSecret}` ``.
- Client validation, in order: parse the scanned text **directly** (no browser, no redirect following); scheme `https` (http only for the private-host dev case); no userinfo and no query; **path exactly `/pair`**; fragment matches `^v1\.[A-Za-z0-9_-]{43}$`; decoded length 32 and re-encoding is byte-identical; total scan text ≤ 2048 bytes.
- The ticket lives in the URL **fragment**, so it never reaches web servers or logs; the server stores only its SHA-256 digest.

### 5.4 Resolve the ticket (Format B only)

`POST /api/v1/device-pairing/resolve` — no Bearer, no proof (`docs/device-pairing-v1.md:322-331`):

```json
{ "ticket": "Zj3c0V9mS2pQxR8tLk4bN7wYgH1dA6eF5uI0oP" }
```

Response is the *same object* as session creation (§5.6 `pairingCreatedSchema`):

```json
{
  "v": 1,
  "sessionId": "019a1234-5678-7abc-8def-0123456789ab",
  "expiresAt": 1767225780000,
  "serverPublicKey": "WGmv9FBUlzLLqu1eXfmzCm2jHLDldCutWtShp2jxpns",
  "scanSecret": "Zj3c0V9mS2pQxR8tLk4bN7wYgH1dA6eF5uI0oP",
  "host": { "…": "same host descriptor as 5.2" }
}
```

Client checks: `v === 1`; `scanSecret` byte-equals the ticket from the QR; `expiresAt` in the future; host `role === "host"`; canonical base64url key lengths. Only `state=created` sessions resolve; unknown/claimed/cancelled/failed/completed/expired ⇒ `404 PAIRING_NOT_FOUND`; malformed ⇒ `422`; >30 requests/min/IP ⇒ `429 PAIRING_BUSY`. Resolve is **read-only** and does not consume the claim.

### 5.5 Proof of possession (every POST except create and resolve)

Header on every pairing POST: `X-DSH-Pairing-Proof: <base64url(HMAC-SHA256(proofKey, message))>` (`docs/device-pairing-v1.md:52-79`; `packages/plugin/src/host-pairing.ts:20-32`).

Exact derivation:

```
shared     = X25519(localDevicePrivateKey, serverPublicKey)          // 32-byte output
side       = "mobile" | "host"                                       // claim/status(mobile)/cancel(mobile)
info       = UTF8("dsh-pairing-v1/" + side)
proofKey   = HKDF-SHA256(IKM = shared, salt = UTF8(sessionId), info = info, L = 32)

bodyHash   = lowercaseHex(SHA256(UTF8(rootJsonText)))                // root JSON of the body, exact bytes sent
message    = UTF8("POST\n" + exactPath + "\n" + bodyHash)
proof      = base64url_no_padding(HMAC-SHA256(proofKey, message))
```

- `exactPath` = the request path only, e.g. `/api/v1/device-pairing/sessions/<sessionId>/host/confirm` — no origin, no query, case-sensitive.
- Sign **once** and send the identical bytes; no JSON canonicalisation, no key reordering (`docs/device-pairing-v1.md:66-79`).
- Keys are X25519; reject non-32-byte, non-canonical and low-order points (`docs/device-pairing-v1.md:30`).

Byte-exact vectors from `fixtures/pairing/v1/proof.json` (use these as Kotlin unit tests):

| Case | Input | Expected |
|---|---|---|
| sessionId | `019a0000-0000-7000-8000-000000000001` | — |
| device private / public | `AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA` / `B6N8vBQgk8i3VdwbEOhstCY3StFqqFPtC9_AsrhtHHw` | — |
| server private / public | `ISIjJCUmJygpKissLS4vMDEyMzQ1Njc4OTo7PD0-P0A` / `WGmv9FBUlzLLqu1eXfmzCm2jHLDldCutWtShp2jxpns` | — |
| host status, body `{}` | path `…/host/status` | proofKey `agYkw6R_tCbGdoMvyfLpezYAYzBr7JM2pKse6XfOmR0`, proof `91fmfY_gpU9ToA2cU13yoyRb9IdFqoqChvDUu11Befg` |
| mobile status, body `{}` | path `…/mobile/status` | proofKey `ODTTY63GYngXCFPEeyAxH0CBCHSisdMUYwzkVSlv_HI`, proof `3izg2tEapIkukkVFqJc7cPhHHtGLUEgHzs8f_O0r-Ag` |
| host confirm | body `{"submissionId":"fixed-submission-0001","verificationCode":"00123456"}` | bodyHash `6afb352cc3d384d4459c5f8162ab3053507cd474ba9262fc2c96ca5dbc4f3a2f`, proof `G3Ujz3E507BAwAtWVyPZCN8KJNb4-sGy84ff4nLGi18` |

(for the `{}` bodies the bodyHash is `44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a`.)

### 5.6 Session creation (Format A path; also used by the Host)

`POST /api/v1/device-pairing/sessions` — no Bearer, no proof (`docs/device-pairing-v1.md:89-108`; rendered at `packages/plugin/src/host-pairing.ts:49-70`):

```json
{
  "v": 1,
  "device": {
    "deviceId": "018f4c1e-6f0f-7a3b-9d2e-5c1b8a7f0002",
    "name": "Studio PC",
    "role": "host",
    "platform": "win32",
    "identityKey": "B6N8vBQgk8i3VdwbEOhstCY3StFqqFPtC9_AsrhtHHw",
    "clientVersion": "0.9.14",
    "harnessVersion": "0.9.14"
  },
  "deepseekUserId": "optional-1..256-chars"
}
```

→ the `pairingCreated` object shown in §5.4 (`v`, `sessionId`, `expiresAt`, `serverPublicKey`, `scanSecret`, `host`). TTL 180 s; creating a session registers no device and issues no token.

### 5.7 Claim (phone side) and polling

Claim — `POST /api/v1/device-pairing/sessions/{sessionId}/claim`, **mobile** proof (`docs/device-pairing-v1.md:129-145`):

```json
{
  "scanSecret": "Zj3c0V9mS2pQxR8tLk4bN7wYgH1dA6eF5uI0oP",
  "device": {
    "deviceId": "018f4c1e-6f0f-7a3b-9d2e-5c1b8a7f0001",
    "name": "Pixel Watch 3",
    "role": "client",
    "platform": "android",
    "identityKey": "WGmv9FBUlzLLqu1eXfmzCm2jHLDldCutWtShp2jxpns"
  },
  "deepseekUserId": "optional"
}
```

```json
{ "state": "claimed", "verificationCode": "00123456", "expiresAt": 1767225780000 }
```

The **first valid claim fixes the phone identity**; repeating identical bytes + proof recovers the same code. The code is **exactly 8 ASCII digits** and may start with `0` — keep the leading zeros. The phone must show it to the user; the Host never receives it from the server and the phone never calls `host/confirm`.

Poll — `POST /api/v1/device-pairing/sessions/{sessionId}/host/status` or `.../mobile/status`, body `{}`, respective proof (`docs/device-pairing-v1.md:149-172`; `packages/plugin/src/pairing-contract.ts:12-16`):

```json
{
  "v": 1,
  "sessionId": "019a1234-5678-7abc-8def-0123456789ab",
  "state": "completed",
  "expiresAt": 1767225780000,
  "recoverUntil": 1767226080000,
  "failureReason": null,
  "attemptConsumed": true,
  "submissionId": null,
  "host": { "…": "device descriptor" },
  "mobile": { "…": "device descriptor, null before claim" },
  "credentials": {
    "account": "dsh-device:0f3c…",
    "accountKind": "device_only",
    "device": { "…": "this phone's descriptor" },
    "inboundOnly": false,
    "pairingRestricted": true,
    "tokens": {
      "accessToken": "dsha_…",
      "accessTokenExpiresAt": 1767227400000,
      "refreshToken": "dshr_…",
      "refreshTokenExpiresAt": 1770000000000
    }
  }
}
```

- `state` ∈ `created → claimed → approved → completed`, plus `failed | cancelled | expired`. `approved` means "code verified, authorization not finished" — keep polling.
- **Polling cadence**: every 2–3 s while the sheet is open; stop/slow in background; a `429` is expected under load (`docs/device-pairing-v1.md:149-154`).
- Wrong code ⇒ **HTTP 200** with `state:"failed"`, `failureReason:"verification_failed"` — not an HTTP error.
- `submissionId` is returned **only** to the host; `credentials` are returned only to the matching side, only in `completed`.
- `account` is a device account string (`dsh-device:<uuid>`) with `accountKind:"device_only"` for a fresh Host (which is also `inboundOnly:true`); an existing account yields `accountKind:"standard"`. `pairingRestricted:true` means "this device may not perform account-level actions" (`docs/device-pairing-v1.md:185-199`).
- **Recovery window**: the terminal result (credentials included) stays retrievable until `expiresAt + 300 s` (480 s total), after which the server answers 404; afterwards use normal `/api/v1/auth/refresh` (`docs/device-pairing-v1.md:201-203`).

Host-side confirmation (only the PC does this) — `POST /api/v1/device-pairing/sessions/{sessionId}/host/confirm`, **host** proof (`docs/device-pairing-v1.md:205-226`; `packages/plugin/src/host-pairing.ts:72-90`):

```json
{ "submissionId": "9c3f4a62-1b7e-4c58-9a10-7d2e6f8b0a13", "verificationCode": "00123456" }
```

`submissionId` 16..128 chars; one final submission only; same id + identical bytes is idempotent; a different id or content ⇒ `409 PAIRING_ATTEMPT_USED`; malformed body ⇒ `422` **without** consuming the attempt. Cancel: `POST .../host/cancel` or `.../mobile/cancel`, body `{}` (`docs/device-pairing-v1.md:230-235`).

### 5.8 After pairing — what the client stores and does next

1. Verify `credentials.device.deviceId`/`identityKey`/`role:"client"` match the local identity, and that `host.deviceId` + `host.identityKey` match the fingerprint the user approved (`docs/device-pairing-v1.md:340-351`).
2. Persist **keyed by server origin**: `serverUrl`, `deviceId`, `identityKey` (private key in Keystore/StrongBox), the four token fields, pinned `host.deviceId` + `host.identityKey`.
3. Only then report login success, then open `wss://<origin>/ws/v1/connect` (§4.1) and `connect.request` the pinned host.
4. Membership list / rotate / leave: `GET /api/v1/device-memberships?limit=50&cursor=…`, `POST /api/v1/auth/refresh`, `DELETE /api/v1/devices/self` (`docs/device-pairing-v1.md:240-252`):

```json
{
  "items": [
    { "membershipId": "01K2WD…", "authorizedAt": 1767225600000,
      "peer": { "deviceId": "018f…0002", "name": "Studio PC", "role": "host",
                "platform": "win32", "identityKey": "B6N8…HHw",
                "clientVersion": "0.9.14", "harnessVersion": "0.9.14" } }
  ],
  "nextCursor": null
}
```

5. Alternative deep link (not the QR): `dshremote://pair?v=1&server=https%3A%2F%2Fdsh.r2049.cn` → `{server}` (`packages/app-core/src/lib/server-url.ts:72-82`).

---

## 6. What a watch client must know that a phone client does

1. **No `client` / `platform` query parameters exist.** **[GAP]** The only query strings in the whole surface are `limit`+`cursor` (device lists), `connection_id` (`/api/v1/turn/credentials`), `provider` (OAuth QR start), and the `token` query on the web `pricing` link. Everything else is body/header (`packages/app-core/src/services/api.ts:198-364`).
2. **Platform is a header-less descriptor field, and there is no `wear`/`watch` value.** It must match `[a-z0-9][a-z0-9._-]*` and be ≤64 bytes (`docs/protocol.md:166-191`). The Android client hard-codes `'android'` (`packages/app-core/src/types.ts:37`). A watch client is **not found in repo** — using `"android"` is the safe choice; anything else is accepted syntactically but untested against Host capability gates.
3. **Minimum protocol version = 1, both REST and WS.** WS `hello.protocols:[1]`; a server that shares no version closes with `UNSUPPORTED_VERSION` (`docs/protocol.md:121-135`). REST has no version header — `"v":1` appears only inside bodies (`/devices/register`, pairing).
4. **Rate limits** (`apps/server/src/server.ts:179-184`, `271-273`; `docs/device-pairing-v1.md:272-278`): 240 req/min/IP generic; 20/min login; pairing create 5/min/IP; pairing requests (incl. polling) 120/min/IP; resolve 30/min/IP; max 1000 concurrent pairing sessions. On 429 honour `Retry-After: 60` and back off exponentially; `RATE_LIMITED` is `retryable:true`.
5. **Small screens / long-lived ticks**: heartbeat `heartbeatIntervalMs` from `hello.ack` (25000 ms), hard disconnect at 75 s without traffic (`docs/protocol.md:2005-2035`). A watch backgrounding the socket must reconnect with a **new** `connect.request`; returning to a stale socket yields `RELAY_UNAVAILABLE` / `CONNECTION_FAILED`.
6. **Pairing is the only credential path that does not need a password or a keyboard-less OAuth dance.** It is also the only path that works on a device that cannot type an E-mail: `POST /devices/register` requires an account Bearer which itself requires the password login (§2.1). Pairing is broker-free — the phone does everything, the watch only scans (§5).
7. **Do not invent a `device-id` header or a per-request nonce**; identity is entirely the Bearer token + `hello.deviceId` (`packages/plugin/src/server-api.ts:804-851`).
8. **Origin discipline**: a client must send an `Origin` equal to the configured origin, or omit it (native clients that send a mismatched `Origin` are rejected with `403 origin_mismatch`, `apps/server/src/gateway.ts:163-176`). `CONNECTION_REPLACED` (close code `4003`) means another session for the same device took over — stop reconnecting until the user acts (`docs/network.md:191`).
9. **Device-token scope**: a `device_only` + `pairingRestricted` device cannot list/rename/revoke other devices of the account — only `GET /api/v1/devices*`, presence, TURN, WS, and `DELETE /api/v1/devices/self` (`docs/device-pairing-v1.md:185-199`, `252`). Account-scoped helpers (`/api/v1/account/devices`, `/auth/device-web-login`) return `403 DEVICE_SCOPE_REQUIRED`.
10. **Not found in repo (do not code against them)**: account sign-up, password reset, E-mail verification, WebSocket sub-protocols, push notifications, per-client presence precision, watch-specific endpoints, relay ticket TTL constants, `client`/`platform` query params, `/api/v1/devices/{id}/revoke` (revocation is `DELETE` on the collection paths above).
