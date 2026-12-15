# Redis key catalog — ServiYa

> **Mandatory** registry of EVERY key **before** it is used in code (rule §3.1 of the guide).

**Rules (§3.1):** separator `:`, kebab-case, lowercase; **hash tag `{...}`** over the main
entity (so that related keys fall into the same Cluster slot); no personal data in
clear (truncated SHA-256 hash if the subject is PII/IP); **every key with a TTL** except for documented
exceptions here; no `SELECT` (everything in database 0); no environment prefix (each environment has its own instances);
max ~200 characters. The `v<N>` version increases when the **format** of the stored value changes.

## Keys in use

> Locks of the 6 `@Scheduled` (debt #1, **Phase 2** — implemented). Mutual exclusion to run on ≥2
> instances without double execution. Value = UUID token of the acquisition (string). **No `fence:`**: idempotent
> maintenance tasks (ADR-003). The TTL is the safety net if the instance dies mid-run;
> generous relative to the real duration (review when measuring p99 in Phase 5). Written/read by
> `RedisDistributedLock` (`lock_acquire` / `lock_release` / `lock_renew`).

| Key pattern | Instance | Type | TTL | Task (class) | Version |
|---|---|---|---|---|---|
| `lock:{sched:reject-expired-pending}` | coord | string | 10 min | `RequestMaintenanceScheduler` — reject expired PENDING | v1 |
| `lock:{sched:mark-stale-accepted}` | coord | string | 10 min | `RequestMaintenanceScheduler` — mark stale ACCEPTED | v1 |
| `lock:{sched:reject-expired-proposals}` | coord | string | 10 min | `RequestMaintenanceScheduler` — reject expired proposals | v1 |
| `lock:{sched:finalize-unconfirmed}` | coord | string | 10 min | `RequestMaintenanceScheduler` — finalize without confirmation | v1 |
| `lock:{sched:notif-retry-failed}` | coord | string | 10 min | `NotificationRetryScheduler` — retry failed deliveries | v1 |
| `lock:{sched:reset-token-cleanup}` | coord | string | 5 min | `PasswordResetCleanupScheduler` (`identity-service`) — delete expired tokens | v1 |
| `lock:{sched:refresh-token-cleanup}` | coord | string | 5 min | `RefreshTokenCleanupScheduler` (`identity-service`) — delete expired/revoked refresh tokens | v1 |
| `lock:{sched:email-verification-cleanup}` | coord | string | 5 min | `EmailVerificationCleanupScheduler` (`identity-service`, M27/S2-07) — delete expired verification tokens | v1 |

> Note: the "resource" of these locks is the **task** (singleton), not an entity with an id; that is why the hash
> tag wraps `sched:<task-name>`. No associated fencing token.

## Keys in use — rate limiting (debt #6 / M13, **Phase 3** — implemented)

> Quota distributed via `rl:v1:{<subject-type>:<id>}:<policy>` (see `protocolo-rate-limit.md`). Hash tag
> `{<type>:<id>}` for Cluster; version `v1` to migrate the algorithm. Type according to algorithm: **hash**
> (token bucket: `tokens`, `ts` fields) or **zset** (sliding window: timestamps of each attempt). TTL
> per script; the key cleans itself up after inactivity. Written/read by `RedisRateLimiter`
> (`ratelimit_token_bucket` / `ratelimit_sliding_window`). IP/email subject = potentially PII data: it goes
> in clear in the key inside `redis-coord` (internal network, no exposure); evaluate hashing if hardened.

| Key pattern | Instance | Type | TTL | Policy (algorithm) | Version |
|---|---|---|---|---|---|
| `rl:v1:{user:<id>}:api-default` / `rl:v1:{ip:<addr>}:api-default` | coord | hash | ~80 s | global ceiling (token bucket 200, 5/s) | v1 |
| `rl:v1:{ip:<addr>}:login-ip` | coord | zset | 15 min | login (sliding 10/15min) | v1 |
| `rl:v1:{ip:<addr>}:register-ip` | coord | zset | 60 min | registration (sliding 5/60min) | v1 |
| `rl:v1:{ip:<addr>}:reset-ip` | coord | zset | 15 min | password-reset per IP | v1 |
| `rl:v1:{email:<email>}:reset-email` | coord | zset | 60 min | password-reset per email (`identity-service`, 3/60min) | v1 |
| `rl:v1:{user:<id>}:verify-email-resend` | coord | zset | 60 min | resend verification email per user (`identity-service`, M27/S2-07, 3/60min) | v1 |
| `rl:v1:{ip:<addr>}:reset-validate-ip` | coord | zset | 15 min | validate reset token | v1 |
| `rl:v1:{ip:<addr>}:reset-confirm-ip` | coord | zset | 15 min | confirm reset | v1 |
| `rl:v1:{ip:<addr>}:waf-strikes` | coord | zset | 10 min | gateway WAF: blocks per IP (auto-ban window, `waf_strike.lua`) | v1 |
| `rl:v1:{ip:<addr>}:waf-ban` | coord | hash (`until`) | 15 min | gateway WAF: temporary ban of a repeat offender (`waf_ban_check.lua`) | v1 |
| `rl:v1:{user:<id>}:request-write` | coord | zset | 10 min | requests (notify) | v1 |
| `rl:v1:{user:<id>}:proposal-write` | coord | zset | 15 min | proposals (notify) | v1 |
| `rl:v1:{user:<id>}:service-write` | coord | zset | 60 min | create/edit service (multipart) | v1 |
| `rl:v1:{user:<id>}:profile-photo` | coord | zset | 60 min | upload profile photo | v1 |
| `rl:v1:{user:<id>}:address-verify` | coord | zset | 60 min | verify/create/edit address (geocoding) | v1 |
| `rl:v1:{ip:<addr>}:stats` / `rl:v1:{user:<id>}:stats` | coord | zset | 1 min | public stats | v1 |

> Policies defined but **not yet annotated** (they do not create keys yet): `report-create`,
> `account-security`, `search` (medium priority, outside the 🔴 scope of Phase 3).

## Keys in use — session revocation `min_iat` (centralized auth, **Phase 2B** — implemented)

> Immediate revocation threshold per user (contract 4.3 of `documents/software-architecture/microservicios/guia-implementacion-auth.md`).
> The **monolith** (identity issuer until Phase 8) **writes** it on every session-cutoff event
> (`SessionRevocationService`: ban, deletion, role removal, password change/reset, logout-all); the
> **gateway** **reads** it on each authenticated request (Phase 3, T3.5) and rejects with 401 `TOKEN_REVOKED` if
> `token.iat < min_iat`. **Best-effort** write after the `redis-coord` breaker (if it fails, the durable guarantee
> is the revocation of refresh families in the DB; the short-lived access token expires within ≤ `access-ttl`).
>
> **No hash tag:** it is not related to other keys of the same user in multi-key operations, and the only
> access is `GET`/`SET` on this exact key (no slot co-location is needed). The `userId` is not PII.

| Key pattern | Instance | Type | TTL | Value | Version |
|---|---|---|---|---|---|
| `auth:min_iat:{userId}` | coord | string | `access-ttl + revocation-clock-skew` (def. 15m + 60s = 16m) | epoch in **seconds** of the cutoff (`now + 1`) | v1 |

> **ACL:** the pattern `~auth:min_iat:*` was added to `svc-serviya-coord` (writer) in `users.coord.acl.tpl`;
> the gateway user (reader, `+get` only on `~auth:min_iat:*`) is defined in Phase 3. The `SET` with TTL
> travels as `SET key val PX <ms>` → covered by `+set`. **Re-render** `users.coord.acl` on deployment.
> Written by `RedisTokenRevocationAdapter`.

## Keys in use — application cache (**Phase 6** — implemented)

> Ephemeral DTO caches on `redis-cache` (`allkeys-lfu`, no persistence, `CacheErrorHandler` degrades
> safely to DB on Redis failure). Prefix `cache:serviya:v1:<cache-name>::<key>` (configurable via
> `REDIS_CACHE_KEY_VERSION` to migrate `v1`→`v2` without deserialization errors). Typed JSON without
> `@class` (D-10), `FAIL_ON_UNKNOWN_PROPERTIES = false`, TTL with ±10 % jitter (anti-avalanche), bulk
> eviction via `SCAN` (`BatchStrategies.scan`). Written/read by `svc-serviya-cache` (`~cache:serviya:*`).

| Key pattern | Instance | Type | TTL | Owner / Invalidation | Version |
|---|---|---|---|---|---|
| `cache:serviya:v1:platform-stats::summary` | cache | string (JSON) | 5 min ± 10 % | `statistics` (`PlatformStatsService.getPlatformStats`) — TTL + exact-key `@CacheEvict(key='summary')` on category creation; fallback `(0,0,0.0,0)` lives in `StatisticsController` (never cached); no `sync=true` to preserve `CacheErrorHandler` degradation (F6-16) | v1 |
| `cache:serviya:v1:categories::all` | cache | string (JSON) | 30 min ± 10 % | `services` (`MarketplaceCategory.getAll`) — exact-key `@CacheEvict(key='all')` on `MarketplaceCategory.create`; no `sync=true` to preserve `CacheErrorHandler` degradation (F6-16) | v1 |
| `cache:serviya:v1:service-feedback-tags::all` | cache | string (JSON) | 60 min ± 10 % | `feedback` (`ServiceFeedbackTagCatalogService.getCatalog`) — read-only catalog, TTL expiry (F6-20) | v1 |
| `cache:serviya:v1:client-feedback-tags::all` | cache | string (JSON) | 60 min ± 10 % | `feedback` (`ClientFeedbackTagCatalogService.getCatalog`) — read-only catalog, TTL expiry (F6-20) | v1 |
| `cache:serviya:v1:geocoding::<sha256-24>` | cache | string (JSON) | 24 h ± 10 % (hit) / 15 min ± 10 % (not-found) | `profiles` (`GeocodingCacheSupport` / `NominatimGeocodingAdapter`) — key is truncated SHA-256 (no PII); wraps `CachedGeocodeResult` with conditional TTL (F6-22); transient HTTP errors return `null` (not cached) (F6-20 / M39) | v1 |
| `cache:serviya:v1:offerer-summary::<userId>` | cache | string (JSON) | 3 min ± 10 % | `bff` (`PublicOffererQueryService.getSummary`) — TTL + exact-key `@CacheEvict(key=#command.userId())` on `UserProfileService.patchProfile` and `OffererProfileService.patchOffererProfile` (F6-21) | v1 |
| `cache:serviya:v1:service-detail::<serviceId>` | cache | string (JSON) | 2 min ± 10 % | `bff` (`ServiceCatalogQueryService.getDetail`) — TTL + exact-key `@CacheEvict` on `MarketplaceService` (`update`/`delete`/`softDelete`/`activate`/`deactivate`) and `allEntries=true` (`SCAN`) on `deactivateAllByOfferer` (F6-23) | v1 |

> **Penetration strategy (F6-15):** `disableCachingNullValues()` is enabled globally so transient errors or accidental `null`s are never cached. For future per-ID caches exposed to unauthenticated/unbounded lookups (where cache penetration is a risk), register a dedicated `CacheSpec` with a short TTL (e.g. 30–60 s) and wrap the value in an explicit sentinel/holder DTO (e.g. `CachedLookup<T>(boolean found, T value)`) instead of disabling `disableCachingNullValues()` globally.

## Planned — `fence:{<entity>}` (fencing, debt B8)

> Fencing (`lock:{...}` + `fence:{...}` via `lock_acquire_fenced.lua`) is available in the API but
> **not yet used**. First planned case: race of duplicated PENDING proposals (debt **B8**), which
> will also require a `version`/`last_fencing_token` column in the protected table.
