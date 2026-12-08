# Distributed rate limiting protocol — ServiYa

> Debt **#6 / M13** (Phase 3). Replaces the in-memory counter (local Bucket4j) with an atomic
> algorithm on `redis-coord`, so that the quota is shared across ≥2 instances. Behind the
> `RateLimiter` interface there are versioned Lua scripts (interoperable between languages).

## Pieces

| Piece | Where | Role |
|---|---|---|
| `RateLimiter` (interface) | `shared/ratelimit` | API: `tryConsume(policy, subjectType, subjectId, tokens)` → `RateLimitDecision` |
| `RedisRateLimiter` | `shared/ratelimit` | Implementation on `coordRedisTemplate` + Lua scripts; metrics and failure mode |
| `RateLimitProperties` | `shared/ratelimit` | Policies from `app.ratelimit.*` (not in code) |
| `ratelimit_token_bucket.lua` | `backend/.../resources/redis-scripts` | Level 1: continuous refill, allows bursts |
| `ratelimit_sliding_window.lua` | `backend/.../resources/redis-scripts` | Level 2: exact sliding window (ZSET), no edge burst |
| `GlobalRateLimitFilter` | `shared/ratelimit` | Level 1: global `api-default` ceiling for all `/api/v1/**`, after the JWT filter |
| `RateLimitingFilter` | `users/.../security` | Per-IP quotas for `/api/v1/auth/**`, **before** the JWT (cuts abuse at the door) |
| `@RateLimit` + `RateLimitInterceptor` | `shared/ratelimit` | Level 2: strict quota per annotated endpoint |
| `RateLimitSubject` | `shared/ratelimit` | Standard subject resolution (D-09) |

## Key

`rl:v1:{<subject-type>:<id>}:<policy>` — hash tag `{<type>:<id>}` (cluster-safe), version `v1` so
the algorithm can be migrated without collisions. TTL computed by the script; the key cleans itself up after
inactivity.

## Algorithms (D-06)

- **Token bucket** (`TOKEN_BUCKET`): `capacity` (burst) + `refill-per-second` (sustained rate). For the
  **global ceiling** (`api-default`): allows bursts, ideal for general throughput. Uses Redis's clock
  (`TIME`), not the client's.
- **Sliding window** (`SLIDING_WINDOW`): `capacity` within `window` (ms). ZSET with the timestamp of
  each attempt; exact and **without an edge burst**. For **auth and costly endpoints**, where what matters is
  "no more than N in any window" and cutting off brute force.

> The token bucket was discarded for auth: its sustained dripping is exactly what the sliding window prevents.

## Subject (D-09)

| Case | Subject | Why |
|---|---|---|
| **Anonymous** endpoint (no JWT) | `ip` | the only available data |
| **Authenticated** endpoint | `user` (JWT id) | stable, non-forgeable, fair per person |
| Attack **targeting an account** from many IPs (password-reset) | `email` from the body | the IP rotates; the target is the email |

- **The IP** comes from `request.getRemoteAddr()` with `server.forward-headers-strategy=native`: the container
  resolves the real IP from `X-Forwarded-For` **only** if the immediate hop is a trusted proxy. The header is NOT
  parsed by hand (it would be forgeable with the backend directly exposed). In prod, declare the
  proxies with `server.tomcat.remoteip.*` if they are not in a private range.
- **Login does NOT carry a per-email quota** on purpose: it would enable a DoS by locking the victim's
  account. Brute force by origin is slowed by the per-IP quota.

## Failure mode per policy (D-07)

If `redis-coord` does not respond when evaluated, the policy dictates the decision:

- `OPEN`: lets it through (prioritizes availability). For the global ceiling and login.
- `CLOSED`: rejects with 429 (prioritizes protection). For registration, password-reset, and costly endpoints.

Mixed per policy (user decision): login `OPEN`; registration/reset `CLOSED`. Metric
`ratelimit.decision{result=allowed|rejected|error_open|error_closed}`.

### Compensation for OPEN mode on endpoints that notify (D-07 / protocol 1a)

Endpoints that notify by email (request-write, proposal-write, report-create) are `OPEN`. To avoid
amplifying abuse during a Redis outage, email sending is **deferred**: if `redis-coord` is
down (`CoordinationAvailability`), `NotificationDeliveryService` does NOT call `EmailPort`, marks the delivery
`FAILED`, and `NotificationRetryScheduler` resends it when Redis comes back (that scheduler is lock-guarded,
so it also does not run during the outage: the backlog waits and is drained on recovery). The INTERNAL channel
is untouched. Pending (debt, option b): abuse analysis before draining the backlog (e.g. a per-recipient cap).

## Policies (see `application.yaml` → `app.ratelimit.policies`)

| Policy | Algorithm | Cap. | Window / rate | Failure | Subject | Endpoints |
|---|---|---|---|---|---|---|
| `api-default` | token bucket | 200 | 5/s | OPEN | user/ip | Global ceiling for `/api/v1/**` |
| `login-ip` | sliding | 10 | 15 min | OPEN | ip | `POST /auth/login` |
| `register-ip` | sliding | 5 | 60 min | CLOSED | ip | `POST /auth/register` |
| `reset-ip` | sliding | 5 | 15 min | CLOSED | ip | `POST /auth/password-reset` |
| `reset-email` | sliding | 3 | 60 min | CLOSED | email | `POST /auth/password-reset` |
| `reset-validate-ip` | sliding | 20 | 15 min | CLOSED | ip | `POST /auth/password-reset/validate` |
| `reset-confirm-ip` | sliding | 10 | 15 min | CLOSED | ip | `POST /auth/password-reset/confirm` |
| `request-write` | sliding | 30 | 10 min | OPEN | user | `POST /service-requests` + transitions |
| `proposal-write` | sliding | 20 | 15 min | OPEN | user | create/accept/reject/cancel proposals |
| `report-create` | sliding | 10 | 60 min | OPEN | user | `POST /reports/**` *(policy ready, not annotated yet)* |
| `service-write` | sliding | 20 | 60 min | CLOSED | user | `POST/PATCH /services` (multipart) |
| `profile-photo` | sliding | 10 | 60 min | CLOSED | user | `PATCH /users/me/profile/photo` |
| `address-verify` | sliding | 20 | 60 min | CLOSED | user | verify + create/update addresses |
| `account-security` | sliding | 5 | 15 min | CLOSED | user | change-password/email *(policy ready, not annotated yet)* |
| `search` | sliding | 60 | 1 min | OPEN | ip/user | `GET /services/search` *(policy ready, not annotated yet)* |
| `stats` | sliding | 30 | 1 min | OPEN | ip/user | `GET /platform/stats` |

## Response on rejection

`429 Too Many Requests` + `Retry-After` header (seconds) + uniform `ErrorResponse` body. Deliberately
vague message (it does not reveal whether the quota was per IP or per email → it is not an enumeration oracle).

## Acceptance criteria (Phase 3)

- [x] With `capacity=N`, the immediate N+1 request is rejected with 429 and the correct `Retry-After`.
- [x] Tokens are refilled according to the configured rate (token bucket).
- [x] Concurrent test: with N simultaneous requests, more than the capacity is never allowed.
- [x] With Redis down: `OPEN` lets requests through and `CLOSED` rejects (metric `error_open`/`error_closed`).
- [x] The key expires on its own after inactivity.
- [x] Keys in the catalog; this document written.
- [x] Verified e2e: login 429 on the 11th; `/platform/stats` 429 on the 31st; `rl:*` keys in `redis-coord`.

## Deferred (debt, also noted in guide §2.1 and ESTADO §6.6)

- Annotate `@RateLimit` on `search`, `report-create`, `account-security` (policies already defined; they were
  medium priority, outside the chosen 🔴 scope).
- Abuse analysis before draining the deferred-notification backlog (option b).
- Cache for `/platform/stats` (Phase 6): today it recomputes on every call.
- Rate limit load/observability test suite (Phase 5).
