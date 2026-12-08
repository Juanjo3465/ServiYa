# Implementation guide: authentication centralization and identity service extraction

> **Purpose:** this document is the working guide to implement, by phases, the centralization of authentication in the API Gateway and the extraction of the `users` module from the monolith as an identity service.
> It is intended to be read by people **and** by AI agents that implement the tasks.
>
> **How to use it:**
> - Each phase has: objective, prerequisites, **blocking pending items** (decisions or debts that must be closed before implementing), tasks, acceptance criteria and technical notes.
> - A phase **is not started** while it has open blocking pending items (`- [ ]`). When one is closed, it is marked `- [x]` and the decision taken is recorded on the `Decision:` line.
> - Phases 1 to 6 are developed and tested in staging, and go to production **together** at the Phase 7 cut (big-bang). Phase 8 is a **separate and later** release.

---

## Index

1. [Current context](#1-current-context)
2. [Architecture decisions taken](#2-architecture-decisions-taken)
3. [Target architecture](#3-target-architecture)
4. [Contracts](#4-contracts)
5. [Rules for the AI agent](#5-rules-for-the-ai-agent)
6. [Phase 1: New ES256 token + JWKS](#phase-1-new-es256-token--jwks)
7. [Phase 2: Session: refresh tokens and revocation (`min_iat`)](#phase-2-session-refresh-tokens-and-revocation-min_iat)
8. [Phase 3: API Gateway](#phase-3-api-gateway)
9. [Phase 4: Services as standard resource servers](#phase-4-services-as-standard-resource-servers)
10. [Phase 5: Machine identity (service to service)](#phase-5-machine-identity-service-to-service)
11. [Phase 6: Observability, frontend and end-to-end tests](#phase-6-observability-frontend-and-end-to-end-tests)
12. [Phase 7: Big-bang cut](#phase-7-big-bang-cut)
13. [Phase 8: Identity service extraction](#phase-8-identity-service-extraction)
14. [Consolidated pending register](#14-consolidated-pending-register)

---

## 1. Current context

**Application:** marketplace. Spring monolith with hexagonal architecture, plus an already-extracted `notifications-service` microservice. API Gateway with Spring Cloud Gateway.

**Problem:** the monolith and `notifications-service` each validate the token, the user and the roles on their own, with their own code. This creates inconsistencies and makes maintenance difficult.

**Current token issuance (monolith, `users` module):**

| Element | Location | Detail |
|---|---|---|
| Output port | `users/application/ports/output/TokenProviderPort.java:13` | `IssuedToken issue(Long userId, List<RoleName> roles);` |
| Caller | `users/application/services/UserAuthenticationService.java:252` | Helper `toAuthResult(...)`, used by `login` (:80), `register` (:113) and `acquireRole` (:144, `@Transactional`, reissues the token after re-reading roles) |
| Concrete issuer | `users/infrastructure/security/JwtService.java:73` | `@Component` that implements `TokenProviderPort`. **HS256**, `JWT_SECRET` secret derived with SHA-256, fail-fast on weak secrets (:48-:71) |
| Verification (monolith) | `JwtService.resolve(String)` (:95) + `JwtAuthenticationFilter` | Validates signature and expiration and builds `UsernamePasswordAuthenticationToken` with authorities `ROLE_<NAME>` |
| Verification (notif) | `JwtTokenVerifier` | Only verifies; does not issue |
| Password reset | `PasswordResetTokenService` | Different mechanism (SHA-256 hash, not JWT) |

**Current token:** `sub` = userId, `roles` = `["CLIENT", ...]`, `iat`, `exp` (1 h, `JWT_EXPIRATION_MS`). No `iss`, `aud`, `jti` or `kid`. No refresh token.

**Weaknesses that motivate the plan:**
1. HS256 with shared secret: anyone who verifies can forge tokens.
2. Ban and deletion are only checked at login. A banned user or a revoked role remain active for up to 1 h.
3. Standard claims are missing (`iss`, `aud`, `jti`, `kid`).
4. There is a verifier of its own per service, which is the source of the inconsistencies.

---

## 2. Architecture decisions taken

| # | Aspect | Decision | Summary |
|---|---|---|---|
| 1 | Signing algorithm | **ES256 + JWKS** | Only the issuer has the private key. Verifiers use the JWKS public keys. Rotation with `kid` |
| 2 | What to extract | **Full Users/identity** | Accounts, credentials, roles, bans, issuance, refresh and JWKS in an identity service (Phase 8) |
| 3 | User status | **`min_iat` per user in Redis** | The gateway rejects tokens with `iat < min_iat` |
| 4 | Expiration | **Access of 10–15 min + opaque refresh with rotation** | The refresh checks ban and current roles |
| 5 | Token content | **`alg`, `kid`, `typ` + `iss`, `aud`, `sub`, `roles`, `iat`, `exp`, `jti`** | See [token contract](#41-access-token-jwt) |
| 6 | Verification in services | **Spring Security resource server with JWKS** | Same configuration in gateway, monolith and notif. The own code is removed |
| 7 | Identity propagation | **Forward the original JWT** | The services revalidate it with JWKS (defense in depth) |
| 8 | Authorization | **Role per route ONLY at the gateway** | The gateway applies the role gate (e.g. `/admin/** → ADMIN`). The services **do NOT** verify roles: only domain rules (resource ownership/participation). Decision 2026-11-08; see row 14 (isolation + mTLS) |
| 9 | Migration | **Big-bang** | The project **is not yet deployed to the public** (there are no real users), so the forced re-login of the cut affects no one → big-bang is the simple and correct choice; **no** HS256/ES256 dual-validation window is needed. The token cut and the identity extraction (Phase 8) go in **separate releases** |
| 10 | Rate limiting | **Reuse the project's `RateLimiter` (not SCG's native one)** | The global `api-default` ceiling (today `GlobalRateLimitFilter` in the monolith, over `redis-coord` with Lua) **moves to the gateway** and **is removed from the monolith**. Spring Cloud Gateway's `RequestRateLimiter` is NOT used: it would be a second system (precedent **D-04**, "no two systems"). The per-endpoint quotas (`@RateLimit`: endpoints that notify / uploads / geocoding) **stay in the services** (they are domain-aware) |
| 11 | Revocation substrate | **`min_iat` in `redis-coord` (already exists)** | Same instance as locks + rate limit, with the gateway's **own ACL user** (`render-acl.sh` pattern, D-14) and behind the **Resilience4j circuit breaker** that already protects `redis-coord`. Do not invent new resilience |
| 12 | Error semantics | **401 = auth; 403 = authorization** | **Corrects** the project's current convention, which maps ownership/participation to **401** (debt **M10**, memory `unauthorized-maps-to-401`). It is a backend behavior change: the frontend interceptor must NOT refresh on a 403 |
| 13 | SCG variant | **WebFlux (reactive)** — already in use | The current gateway is already `spring-cloud-starter-gateway-server-webflux`. Closes P3.2 → reactive APIs (`ReactiveRedisTemplate`, `Mono`/`Flux`) in every gateway check |
| 14 | Service isolation | **Services unreachable from the internet + internal mTLS (future)** | Since role-per-route lives only at the gateway (#8), network exposure (P3.8) becomes a **hard security invariant**: services only accept traffic from the gateway. Compensating control for the future: **internal mTLS** gateway↔services. **Preserve this decision** |

**Notes on ES256 (apply to all phases):**
- Spring Security assumes **RS256 by default** in `NimbusJwtDecoder` and `NimbusReactiveJwtDecoder`. ES256 must be configured explicitly in **all** verifiers (`jws-algorithms: ES256`), or they will fail with unclear errors.
- JWS uses the ECDSA signature in `R||S` format, not DER. jjwt and Nimbus handle it; signing or verification is **never** done by hand with `java.security.Signature`.
- CVE-2022-21449: unpatched JDKs 15 to 18 accepted empty ECDSA signatures. All services must run an up-to-date JDK 17 or 21.

### 2.1 Alignment with the existing infrastructure and decisions

This plan **is not greenfield**: it builds on infrastructure and decisions already taken in the project (source of truth: `ESTADO-ACTUAL-Y-PLAN-FUTURO.md`). Reusing them is an explicit decision (what is already used and decided takes precedence):

- **Redis already exists** as `redis-coord` (`@Scheduled` locks + distributed rate limiting), with a **per-service ACL** (`infra/redis/acl/render-acl.sh`, D-14) and a **Resilience4j circuit breaker** around it (hot-path, timeout 300 ms). `min_iat` lives there, with the gateway's own ACL user, reusing that breaker.
- **The rate limiter is already implemented** (`RateLimiter`/`RedisRateLimiter`, Lua, keys `rl:*`; Bucket4j was removed). It is **reused** by moving the global ceiling to the gateway; SCG's native `RequestRateLimiter` is not introduced (decision #10, precedent D-04).
- **Coordination with the chat microservice (another team):** the chat is greenfield and its docs (`documents/software-architecture/microservicios/chat/`) were aligned to HS256. They were updated (2026-11-08) so that it **is born already as an ES256/JWKS resource server** (DP-03 reopened and re-closed). It does not need migration: it points to JWKS from the start.

**Interactions to keep in mind (notes, they do not block this plan):**

- **`min_iat` resolves M34 in passing.** Today the monolith **re-reads roles + `isActive` from the DB on every request** (fix B15, `JwtAuthenticationFilter.revalidateRoles`). With short access tokens + `min_iat`, that per-request query disappears: revocation is immediate via `min_iat` and roles are refreshed in the refresh. Phase 4 **removes** that re-read.
- **`notifications-service` divergence resolved.** Today notif cannot look at `isActive` (it is not its table) → a banned user keeps their inbox until the token expires. With `min_iat` at the gateway, that is closed without notif querying anything.
- **Systemic `@Version` bug (STATE §8, CRITICAL open).** `acquireRole` and the new `refresh_tokens` writes touch the `users` module: beware of `version = null` in `save(mapper.toEntity(domain))`. This plan does not solve it, but the Phase 1/2 tasks that write to `users` must take it into account.
- **JDK (P1.7):** the repo has a known JDK situation (target 21, `java` on the PATH is JDK 20); the containers use `eclipse-temurin:21`. Since CVE-2022-21449 affects JDK 15–18, the runtime (21) is safe; just confirm that no environment signs/verifies with a JDK 15–18.

---

## 3. Target architecture

```
                         ┌────────────────────────────┐
  Client (web/mobile) ──►│      API Gateway (SCG)     │
   Authorization: Bearer │ 1. Validates JWT (ES256/JWKS) │
   Refresh cookie (only  │ 2. Checks min_iat (Redis) │──── reads ────► Redis
   on /auth/refresh)     │ 3. Role per route          │               auth:min_iat:{userId}
                         │ 4. Rate limit, CORS, corr. │                    ▲
                         └──────────┬─────────────────┘                    │ writes
                                    │ forwards the original JWT             │
          ┌─────────────────────────┼──────────────────────────┐           │
          ▼                         ▼                          ▼           │
 ┌─────────────────┐     ┌────────────────────┐     ┌────────────────────┐ │
 │ Identity        │     │ Monolith           │     │ notifications-svc  │ │
 │ (users; in the  │     │ (resource server)  │     │ (resource server)  │ │
 │ monolith until  │     │ domain             │     │ domain             │ │
 │ Phase 8)        │     │ authorization      │     │ authorization      │ │
 │ - login/register│     └────────────────────┘     └────────────────────┘ │
 │ - refresh/logout│                ▲                          ▲           │
 │ - JWKS          │──── events (outbox) ─────────────────────┘           │
 │ - client_creds  │────────────────────────────────────────────────────────┘
 └─────────────────┘
```

---

## 4. Contracts

These contracts are shared between components. **Any change to them requires updating this document and all consumers.**

### 4.1 Access token (JWT)

**Header:**
```json
{ "alg": "ES256", "kid": "<key-id>", "typ": "at+jwt" }
```

**Payload:**
```json
{
  "iss": "<logical issuer URL, e.g. https://auth.<domain>>",
  "aud": "marketplace-api",
  "sub": "123",
  "roles": ["CLIENT", "SELLER"],
  "iat": 1762632000,
  "exp": 1762632900,
  "jti": "5f0c2b8e-..."
}
```

Rules:
- `iss` is a **stable logical URL** that does not change when identity is extracted in Phase 8. It must not be the monolith's internal URL.
- `sub` is the userId as a string. For service tokens, see Phase 5.
- **Forbidden** to include personal data (email, name, phone) or data that changes frequently.
- Access token lifetime: defined in Phase 1 (between 10 and 15 min).

### 4.2 Refresh token

- Opaque and random value (≥ 256 bits), **not** JWT.
- Stored **hashed** (SHA-256) in the identity database, just like the password reset.
- Transport and storage in the client: according to the Phase 2 decision.

### 4.3 Revocation (`min_iat`)

| Property | Value |
|---|---|
| Key | `auth:min_iat:{userId}` |
| Value | Epoch in **seconds**, computed as `now + 1` |
| TTL | Maximum access token lifetime + clock tolerance |
| Writer | Only identity (the monolith until Phase 8) |
| Reader | Only the gateway |
| Rule | Reject with 401 if `token.iat < min_iat` |

### 4.4 Error format (gateway and services)

```json
{ "status": 401, "error": "unauthorized", "code": "TOKEN_EXPIRED", "message": "...", "correlationId": "..." }
```
- **401:** token absent, invalid, expired or revoked. The client must refresh, or reauthenticate if the refresh fails.
- **403:** authenticated but without permission. The client **must not** refresh.
- The `code` values are defined in Phase 3.

### 4.5 Identity events (Phase 8)

`UserRegistered`, `UserBanned`, `UserUnbanned`, `UserDeleted`, `RoleGranted`, `RoleRevoked`, `ProfileUpdated`. The schemas are defined in Phase 8.

---

## 5. Rules for the AI agent

1. **Do not start a phase with open blocking pending items.** If you find one without a decision, stop and ask. Do not assume a business decision.
2. **Respect the hexagonal architecture.** The application layer only knows ports (`TokenProviderPort`, `RefreshTokenPort`, `TokenRevocationPort`, etc.). jjwt, Nimbus, Redis and Spring Security live in `infrastructure`.
3. **Do not write your own cryptography.** Signing and verification always with jjwt (issuance) and Spring Security / Nimbus (verification).
4. **Do not reintroduce HS256** or shared secrets to sign access tokens.
5. **Never log tokens** (neither access nor refresh), neither complete nor partial. `jti`, `sub` and `kid` can be logged.
6. **Configure ES256 explicitly** in each verifier. Do not rely on defaults.
7. **At the gateway, if the variant is WebFlux, do not make blocking calls.** Use `ReactiveRedisTemplate` and `Mono`/`Flux`.
8. **When you finish a task**, check its box in this document and note any deviation in the phase's "Implementation notes" section.
9. **The contracts of section 4 are the source of truth.** If a task requires changing them, stop and ask for approval.
10. Each task that touches security must include automated tests (see the acceptance criteria of each phase).

---

## Phase 1: New ES256 token + JWKS

**Objective:** the monolith issues ES256 access tokens with the contract claims and exposes the JWKS. Thanks to `TokenProviderPort`, the change is contained in `infrastructure`.

**Prerequisites:** none.

### Blocking pending items

- [x] **P1.1. Private key storage.**
  Decision (2026-11-09): **local `.env` + injection via `docker-compose`** (same pattern as `JWT_SECRET`/`ENCRYPTION_KEY`), never versioned. The **prod secret manager (Vault/KMS) remains as debt** (P1.1 / D-14 "prod manager pending", STATE §6.6). Format: base64 of the DER (or PEM) in `JWT_PRIVATE_KEY`/`JWT_PUBLIC_KEY`.
- [x] **P1.2. Key rotation procedure.**
  Decision: documented (publish the new one in the JWKS → wait for cache (`max-age=300`) → sign with the new one → retire the old one when the last token expires). The JWKS and `JwtKeys` were already designed for **several keys**. Frequency and emergency procedure: defined when setting up the prod manager (debt).
- [x] **P1.3. Value of `iss`.**
  Decision: **`https://auth.serviya.local`** (stable logical URL; survives Phase 8). Configurable via `JWT_ISSUER`.
- [x] **P1.4. Value of `aud`.**
  Decision: **`marketplace-api`**. Configurable via `JWT_AUDIENCE`.
- [x] **P1.5. Access token lifetime.**
  Decision: **15 min**, in variable **`JWT_ACCESS_TTL`** (default `15m` in `application.yaml`).
- [x] **P1.6. Use `typ: at+jwt`.**
  Decision: **Yes** (`JWT_TYP`, default `at+jwt`). It implies that in Phase 3 the Nimbus verifiers must accept that `typ` (T3.3).
- [x] **P1.7. JDK version** (CVE-2022-21449).
  Decision: the containers use `eclipse-temurin:21` → **safe** (the CVE affects JDK 15–18). Local compilation with JDK 21 (CLAUDE.md). Confirmed.
- [x] **P1.8. Coordination with the chat team (another team).** The chat is greenfield and its docs pointed to HS256; the change to ES256/JWKS affects them before they build.
  Decision (2026-11-08): **coordinated.** `documents/software-architecture/microservicios/chat/` was updated (DP-03 → **ES256/JWKS**, environment variables, `iss`/`aud`/`kid`/`typ` claims, the chat does not check `min_iat`). The chat is born as an ES256 resource server; there is no migration. Notice message sent to the team.

### Tasks

- [x] T1.1. EC P-256 key pair generated with `openssl` (dev/test). Real keys via `.env` (prod = debt, P1.1). `.env.example` includes the generation commands.
- [x] T1.2. Config migrated: `JwtProperties` (`@ConfigurationProperties serviya.security.jwt`): `private-key`/`public-key`/`key-id`/`issuer`/`audience`/`access-ttl`/`typ`, mapped to `JWT_*` in `application.yaml`, `.env.example` and `docker-compose.yml`. `JWT_SECRET`/`JWT_EXPIRATION_MS` removed from the monolith.
- [x] T1.3. Fail-fast in `JwtKeys` (new `@Component`): aborts if the key is missing, does not decode (base64/PEM), is not EC P-256 (field size 256) or the `kid` is missing. `isWeakJwtSecret`/SHA-256 removed.
- [x] T1.4. `JwtService.issue(...)` rewritten to ES256 (header `kid`+`typ`; `iss`/`aud`/`sub`/`roles`/`jti`/`iat`/`exp`; `signWith(privateKey, Jwts.SIG.ES256)`).
- [x] T1.5. `JwksController` exposes `GET /.well-known/jwks.json` (public in `SecurityConfig`, `Cache-Control: max-age=300`), built with Nimbus; multi-key for rotation. Dep `com.nimbusds:nimbus-jose-jwt` added.
- [x] T1.6. `JwtService.resolve(...)` kept for the monolith's `JwtAuthenticationFilter`, now verifying ES256 with the public key + `requireIssuer`. It will be removed in Phase 4.

### Acceptance criteria

- [x] The token contains exactly the claims of contract 4.1 (`alg`/`kid`/`typ` + `iss`/`aud`/`sub`/`roles`/`jti`/`iat`/`exp`). Verified in `JwtServiceTest#issuedTokenCarriesContractClaims`.
- [x] The JWKS does not expose the private parameter `d`. Verified in `JwksControllerTest`.
- [x] Startup fails with a missing/ invalid/ other-curve key or empty `kid`. Verified in `JwtKeysTest` (6 cases).
- [x] `UserAuthenticationService` **did not change** (the refresh arrives in Phase 2); `TokenProviderPort.issue` keeps its signature.
- [ ] _Pending e2e (manual):_ validate a login/register/acquireRole token on jwt.io with the JWKS public key (requires the stack up with keys in `.env`).

### Implementation notes

- **Implemented and verified 2026-11-09** (branch `api-gateway`). Build + tests: **BUILD SUCCESS**; 12 new tests (`JwtServiceTest` 4, `JwtKeysTest` 6, `JwksControllerTest` 2) + `ServiyaApplicationTests` (context-load with the ES256 keys) + `JwtAuthenticationFilterTest` green.
- **Files:** new `JwtProperties`, `JwtKeys`, `JwksController`, tests (`JwtKeysTest`, `JwksControllerTest`, `JwtTestSupport`); rewritten `JwtService`, `JwtServiceTest`; touched `SecurityConfig` (permit JWKS), `pom.xml` (Nimbus), `application.yaml`, `.env.example`, `docker-compose.yml`, `ServiyaApplicationTests`.
- **Key format decision:** base64 of the DER (one line, convenient for `.env`) **or** armored PEM is accepted; `JwtKeys` strips the armor and spaces before decoding.
- **⚠️ Stack consistency during the transition:** the monolith already issues **ES256**, but `notifications-service` still verifies **HS256** (its conversion to a resource server is **Phase 4**). Until then, a new token will NOT validate in the notifications inbox via the gateway. It is the plan's big-bang/staging model (Phases 1–6 together at the cut); the monolith **alone** does become consistent. Do not deploy Phase 1 in isolation to an environment with the full stack expecting it to work.
- **`@Version` interaction (STATE §8):** it did not touch issuance; pending watch when Phase 2 writes `refresh_tokens` and changes `acquireRole`.

---

## Phase 2: Session: refresh tokens and revocation (`min_iat`)

**Objective:** short access tokens with rotating refresh, and immediate revocation via `min_iat` in Redis.

**Prerequisites:** Phase 1 complete.

### Blocking pending items

- [x] **P2.1. Where the client stores the refresh token.**
  Decision (2026-11-09): **cookie `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth/refresh`**. The short access token stays in the JSON body (as today); the refresh only travels in the cookie (XSS cannot read it). No mobile app → no other mechanism is needed.
- [x] **P2.2. CSRF protection.**
  Decision: **`SameSite=Strict` + `Origin` verification** on `/auth/refresh` and `/auth/logout` (no separate CSRF token is needed with Strict + Origin). The `Path` scopes the cookie to the refresh endpoints.
- [x] **P2.3. Refresh token lifetime.**
  Decision: **30 absolute days** even if rotated (absolute expiration per `family_id`), configurable (`JWT_REFRESH_TTL`, default `30d`).
- [x] **P2.4. Grace period on reuse.**
  Decision: **15 s** (`JWT_REFRESH_GRACE`, default `15s`). A freshly rotated refresh reused within the grace period does not trigger the alarm (several tabs); outside the grace period = reuse → revokes the family.
- [x] **P2.5. List of events that write `min_iat`.**
  Decision: **ban, account deletion, role removal, password change, password reset, logout-all**. **Not** `acquireRole` (it already reissues the token).
- [x] **P2.6. Redis infrastructure.**
  Decision: **`redis-coord`** (existing instance, row 11), with ACL/breaker already set up. HA (Sentinel/managed) = prod debt, does not block.
- [x] **P2.7. Account lockout due to failed login attempts.**
  Decision (2026-11-09): **lockout is NOT implemented** (hard or soft) in Phase 2. Per-account lockout enables a **victim-blocking DoS** (against D-09). We rely on the **existing per-IP rate limit** (`login-ip`). The real hardening —**progressive per-account backoff + admin MFA**— is tracked in **M29** (STATE §6.5), outside this phase. **T2.10 is omitted.**

### Tasks

> **Implementation in two sub-slices:** **(A) refresh tokens** ✅ and **(B) `min_iat`** ✅. Both done and
> verified (2026-11-09). Phase 2 complete; the e2e verification is missing (done together with Phase 6).

**Refresh tokens (Axis A)**
- [x] T2.1. `refresh_tokens` table via `RefreshTokenEntity` (`ddl-auto`): `id`, `version`, `user_id`, `family_id`, `token_hash` (unique CHAR(64)), `issued_at`, `expires_at`, `revoked_at`, `replaced_by_id`, `user_agent`, `ip`.
- [x] T2.2. `RefreshTokenPort` + `RefreshTokenPersistenceAdapter` + repo + MapStruct mapper.
- [x] T2.3. Login and register open a session (`startSession` → access + refresh, new family). **acquireRole does NOT rotate** the refresh (it leaves the cookie; the next rotation will re-read the role). `AuthResult` extended with `refreshToken`/`refreshExpiresAt`.
- [x] T2.4. `POST /auth/refresh` (`RefreshTokenService.refresh`): lookup by hash; revoked/rotated → reuse ⇒ revokes family ⇒ 401; expired → 401; re-reads account (banned/deleted ⇒ revokes family) and **roles** from the DB; within the grace period it reissues only access (same refresh); outside, it rotates (new refresh in the family, absolute expiry) + `markReplaced` (bulk, avoids the @Version bug §8).
- [x] T2.5. `POST /auth/logout`: revokes the family and clears the cookie.
- [x] T2.6. `POST /auth/logout-all`: revokes all the user's families and writes `min_iat`. **(Axis B)** **Authenticated** endpoint (identity from the access token, not from the cookie); clears this device's cookie.
- [x] T2.7. `RefreshTokenCleanupScheduler` (`@Scheduled` + `DistributedLock`, key `sched:refresh-token-cleanup`).

**Revocation `min_iat` (Axis B)**
- [x] T2.8. Port `TokenRevocationPort` with `revokeAllIssuedBefore(userId, instant)` and Redis adapter (`RedisTokenRevocationAdapter` over `redis-coord`) according to contract 4.3 (key `auth:min_iat:{userId}`, value `now + 1 s`, TTL `access-ttl + revocation-clock-skew`). Reuses the `redis-coord` breaker; **best effort** (if Redis goes down, it does not bring down the ban: the durable revocation is the family one in the DB).
- [x] T2.9. `SessionRevocationService` (`revokeAllSessions` = revokes refresh families **+** writes `min_iat`) invoked in the P2.5 cases: `UserService.banUser`/`changePassword`, `UserDeletionService.deleteUser`, `UserRoleService.revokeRole`, `UserAuthenticationService.confirmPasswordReset` and `logout-all`.
- [x] ~~T2.10. Lockout due to failed attempts.~~ **OMITTED** (P2.7): tracked in **M29** (progressive backoff + admin MFA).

### Acceptance criteria

- [x] Test: the refresh rotates and the previous one stops working; within the grace period it reissues access without rotating (`RefreshTokenServiceTest`). **(A)**
- [x] Test: reusing a rotated refresh revokes the whole family. **(A)**
- [x] Test: the refresh of a banned/deleted user returns 401 and revokes the family. **(A)**
- [x] Test: the refresh re-reads the roles from the DB (access with the current roles, not the token's). **(A)**
- [x] Test: each P2.5 case writes `min_iat` with the correct value and TTL. **(B)** `RedisTokenRevocationAdapterTest` (key/value/TTL + best effort), `SessionRevocationServiceTest` (order families→min_iat, cut `now+1s`) and verification of `revokeAllSessions` in the tests of each calling service.
- [x] Refresh tokens are never stored in plaintext (only SHA-256). Verified in `RefreshTokenServiceTest`. **(A)**

### Implementation notes

- **Axis A implemented and verified 2026-11-09** (branch `api-gateway`): **486 tests, BUILD SUCCESS** (8 new in `RefreshTokenServiceTest` + `UserAuthenticationServiceTest` adjusted + ArchUnit and context-load green). No regressions.
- **Cookie (P2.1/P2.2):** the refresh travels in the cookie `HttpOnly; SameSite=Strict; Path=/api/v1/auth` (the Path covers refresh **and** logout; it was widened relative to the plan's `/auth/refresh` so that logout receives the cookie). `Secure` configurable (`false` in dev http). The access token remains in the body. **Origin check** (P2.2) deferred: SameSite=Strict is the CSRF defense in this phase; the origin allowlist will be applied by the **gateway** (Phase 3, which already centralizes CORS).
- **Hexagonal/ArchUnit:** `RefreshTokenService` (application) does NOT import `JwtProperties` (infra); it receives `refresh-ttl`/`refresh-grace` via `@Value`. Rotation with bulk `@Modifying` (`markReplaced`/`revokeFamily`) to avoid falling into the systemic `@Version` bug (§8).
- **Axis B implemented and verified 2026-11-09** (branch `api-gateway`): **494 tests, BUILD SUCCESS** (new `SessionRevocationServiceTest` + `RedisTokenRevocationAdapterTest`; extended those of `UserService`/`UserRoleService`/`UserAuthenticationService`). `TokenRevocationPort` + `RedisTokenRevocationAdapter` (`auth:min_iat:{userId}`, value `now+1s`, TTL `access-ttl + revocation-clock-skew`, breaker `redis-coord`, **best effort**). `SessionRevocationService` (refresh families **+** `min_iat`) wired into the 5 P2.5 events + `logout-all`.
- **Design decision (role removal):** `revokeAllSessions` is used (min_iat **+** revokes families ⇒ full re-login), more conservative. The alternative (min_iat-only, refreshing without re-login) was discarded for simplicity and security.
- **`logout-all`** remained at `POST /api/v1/auth/logout-all` (matcher `authenticated()` **before** the public `/auth/**` rule), not under `/users/me`, to group cookie cleanup with the rest of auth. The identity comes from the access token (`CurrentUser.id()`).
- **Best effort vs. fail-closed:** `min_iat` swallows Redis errors (unlike the lock, D-08) because the durable guarantee is the family revocation in the DB; blocking a ban because `redis-coord` is down would be worse than tolerating a window ≤ `access-ttl`.
- **New config:** `serviya.security.jwt.revocation-clock-skew` (`JWT_REVOCATION_CLOCK_SKEW`, default `60s`). The `JWT_REFRESH_*` + `JWT_REVOCATION_CLOCK_SKEW` were added to `docker-compose.yml`.

---

## Phase 3: API Gateway

**Objective:** the gateway validates the JWT, applies `min_iat` and the roles per route, and centralizes CORS, rate limiting, the error format and the correlation ID.

**Prerequisites:** Phase 1 complete (JWKS available in staging). Phase 2 must be complete to test `min_iat`.

### Blocking pending items

- [x] **P3.1. Policy if Redis does not respond** (`min_iat` check). *Fail-closed* (reject, safe but brings down the app) or *fail-open* (let through with an alert; maximum window equal to the access token lifetime). It is a business decision.
  Decision (2026-11-09, confirmed): **fail-open with alert**, supported by the short access token TTL (15 min) as the maximum exposure window. It reuses the Resilience4j circuit breaker that already wraps `redis-coord` (row 11) and emits a metric/alert on opening. Fail-closed would bring down all authenticated traffic on a Redis blip; the durable revocation (refresh families in the DB) does not depend on this. Aligned with D-07.
- [x] **P3.2. Spring Cloud Gateway variant.** `spring-cloud-starter-gateway-server-webflux` (reactive/Netty) or `-server-webmvc` (servlet).
  Decision: **WebFlux (reactive)** — it is already the current gateway's (`backend/api-gateway/pom.xml`). Decision #13. It implies reactive APIs (`ReactiveRedisTemplate`, `Mono`/`Flux`) in everything that follows; nothing blocking (rule #7).
- [x] **P3.3. Public routes matrix** (no token). Minimum: `/auth/login`, `/auth/register`, `/auth/refresh`, `/.well-known/jwks.json`, password reset. The marketplace's public catalog?
  Decision (2026-11-09): they are **derived from the monolith's current `SecurityConfig`** (it already encodes public/private), to keep gateway and services in sync. **Public:** `POST /auth/login`, `/auth/register`, `/auth/refresh`, `/auth/password-reset`, `/auth/password-reset/validate`, `/auth/password-reset/confirm`; and the **public read-only catalog**: `GET /services`, `GET /services/*`, `GET /categories`, `GET /offerers/*` (public profile RF-027). Swagger/openapi **closed in prod**. `logout-all` is **authenticated**.
  **Exception (correction 2026-11-09): `/.well-known/jwks.json` is NOT public.** The gateway does **not** expose it to the internet; only the gateway and the services consume it over the **internal network** (gateway↔monolith, service↔monolith). It is tied to P3.8 (network isolation): no one from outside reaches the issuer. The monolith's `permitAll` on that route is kept (it is permitAll on the internal network, not at the edge).
- [x] **P3.4. Role-per-route matrix** (coarse authorization). Example: `/admin/** → ADMIN`, `/seller/** → SELLER`. It must come from an inventory of the current endpoints.
  Decision (2026-11-09): **only ADMIN gates** at the gateway (coarse-grained): `/api/v1/admin/** → ADMIN`, `/api/v1/reports/*/actions/** → ADMIN`, `GET /api/v1/reports` and `GET /api/v1/reports/* → ADMIN`, `POST /api/v1/categories → ADMIN`. The rest (not public) = `authenticated()`. The **fine** authorization (ownership/participation, admin bypass) **stays in the services** (`role-security-split` pattern). There are no OFFERER/SELLER-gated routes today (they use owner-check in the service). Endpoint inventory = first implementation task to confirm the matrix.
- [x] **P3.5. Error code catalog** (`TOKEN_EXPIRED`, `TOKEN_INVALID`, `TOKEN_REVOKED`, `FORBIDDEN`, `RATE_LIMITED`, ...).
  Decision (2026-11-09): shared enum aligned with contract 4.4. **401:** `TOKEN_MISSING`, `TOKEN_EXPIRED`, `TOKEN_INVALID`, `TOKEN_REVOKED` (includes `iat < min_iat` and revoked family). **403:** `FORBIDDEN`. **429:** `RATE_LIMITED`. Body `{ status, error, code, message, correlationId }`. The frontend interceptor decides whether to refresh (401) or not (403) by `code`; gateway and services (Phase 4) share the enum.
- [x] **P3.6. Allowed CORS origins** per environment.
  Decision (2026-11-09): **allowlist per environment via env** (`GATEWAY_CORS_ALLOWED_ORIGINS`, already present in the gateway's `application.yaml`), centralized at the gateway, `allow-credentials: true`, **without `*`** (the refresh cookie with `credentials:'include'` requires echoing a concrete origin). dev: `http://localhost:5173`. **Staging/prod domain: placeholder for now** (`https://TODO-prod-domain` — fill in before the Phase 7 cut).
- [x] **P3.7. Rate limiting: which system and what moves.** Decision (row #10): **reuse the project's `RateLimiter`/`RedisRateLimiter`** (Lua over `redis-coord`, keys `rl:*`), **not** SCG's native `RequestRateLimiter` (avoids two systems, precedent D-04). The **global `api-default` ceiling** **moves from the monolith to the gateway** (`GlobalRateLimitFilter` is removed from the monolith in Phase 4). The **per-endpoint quotas** (`@RateLimit`: endpoints that notify, multipart uploads, geocoding) **stay in the services** (they are domain-aware; the gateway does not know that a request triggers a notification).
  **Done (2026-11-09):** the auth quotas per IP (login/registration/reset, sliding window) were ported to the gateway (`AuthRateLimitWebFilter` + `serviya.ratelimit.auth`), reusing the same `.lua` and the `rl:*` keys; the monolith's `RateLimitingFilter` was removed (T4.9). `reset-email` (per email) stays in the monolith (domain-aware).
- [x] **P3.8. Network exposure.** Confirm that the monolith, notif and identity are **not** accessible from the internet; only the gateway.
  Decision (2026-11-09): **only the gateway is exposed**; monolith, notif and (future) identity remain on the internal network. It reinforces P3.3 (internal JWKS) and is the basis of `min_iat` only-at-gateway (P4.1) and the future mTLS (row 14). The concrete materialization (network rules / compose / orchestrator) is detailed in deployment (Phase 7); here it is set as an architecture invariant.

### Tasks

- [x] T3.1. Configure the resource server (assuming WebFlux; adapt according to P3.2): **(Slice 3A)** implemented **programmatically** (`GatewaySecurityConfig.jwtDecoder`), not through the Boot properties below, to be able to set the `jwtProcessorCustomizer` (typ) and preserve the lazy loading of the JWKS. Validates keys (JWKS)+`iss`+`aud`+timestamps; `aud` with its own `JwtAudienceValidator`. Config in `serviya.security.jwt.*`.
  ```yaml
  spring:
    security:
      oauth2:
        resourceserver:
          jwt:
            jwk-set-uri: http://<identity>/.well-known/jwks.json
            issuer-uri: <value of P1.3>      # with jwk-set-uri present it is used to validate iss (verify behavior in the Boot version)
            audiences: marketplace-api
            jws-algorithms: ES256            # MANDATORY: the default is RS256
  ```
- [x] T3.2. Clock tolerance of 30–60 s (`JwtTimestampValidator` with `clockSkew`). **(Slice 3A)** Configurable (`JWT_CLOCK_SKEW`, default `60s`).
- [x] T3.3. If P1.6 = yes: accept `typ: at+jwt`. Nimbus only accepts `JWT` or the absence of `typ` by default. Customize it with `jwtProcessorCustomizer` and `DefaultJOSEObjectTypeVerifier<>(new JOSEObjectType("at+jwt"))` (verify the API in the Spring Security version used). **(Slice 3A)** Accepts `at+jwt`, `JWT` and absent.
- [x] T3.4. Converter of `roles` to `ROLE_*` authorities (`JwtGrantedAuthoritiesConverter` with `authoritiesClaimName("roles")` and `authorityPrefix("ROLE_")`; in reactive, wrapped in `ReactiveJwtAuthenticationConverterAdapter`). **(Slice 3A)** `ReactiveJwtAuthenticationConverter` + synchronous→`Flux` adaptation.
- [x] T3.5. **`min_iat` check:** implement it as a **decorator of the `ReactiveJwtDecoder`** (decodes, then `flatMap` to Redis, and if `iat < min_iat` emits `JwtValidationException`). Thus the 401 comes out through the standard Spring Security flow. Do not use `OAuth2TokenValidator` for this, because it is synchronous. Apply P3.1 on Redis errors. **(Slice 3B)** `MinIatReactiveJwtDecoder` over `ReactiveStringRedisTemplate` (`redis-coord`, `spring.data.redis.*`, timeout 250ms, lazy connection). **Fail-open** with metric `gateway.min_iat.check{result=...}`. The concrete `TOKEN_REVOKED` code arrives with T3.7.
- [x] T3.6. Authorization rules per route according to P3.3 and P3.4. **Everything not listed requires authentication** (`anyExchange().authenticated()`). **(Slice 3A)** Public (auth + read-only catalog), ADMIN (admin/reports-actions/reports-GET/categories-POST), `offerers/me/**` authenticated before the public profile, OPTIONS allowed.
- [x] T3.7. Handling of 401/403 errors with the 4.4 format and the `WWW-Authenticate` header. **(Slice 3C)** `GatewayAuthenticationEntryPoint` (401) + `GatewayAccessDeniedHandler` (403) write the body `{status,error,code,message,correlationId}` via `GatewayErrorWriter`; enum `GatewayErrorCode` (`TOKEN_MISSING/EXPIRED/INVALID/REVOKED`, `FORBIDDEN`, `RATE_LIMITED`). The 401 code is deduced from the `OAuth2Error` (matched by text: `min_iat`→REVOKED, `expired`→EXPIRED, rest→INVALID; no token→MISSING). `WWW-Authenticate: Bearer[ error=...]`.
- [x] T3.8. Global CORS at the gateway according to P3.6. **(Slice 3E/closure)** `globalcors` with an allowlist per environment (`GATEWAY_CORS_ALLOWED_ORIGINS`), `allow-credentials: true`, without `*`. Prod domain = placeholder (P3.6). Verified: an allowed origin receives `Access-Control-Allow-Origin`; an origin outside the list does not (preflight → 403).
- [x] T3.9. **Global rate limiting ceiling at the gateway reusing the project's `RateLimiter`** (not SCG's `RequestRateLimiter`). Port the `RedisRateLimiter` (Lua over `redis-coord`, keys `rl:*`, `api-default` policy) to a reactive `GlobalFilter`/`WebFilter` of the gateway, with the same subject (authenticated user of the already-validated JWT, or IP if anonymous). It is equivalent to moving here the `GlobalRateLimitFilter` that today lives in the monolith. Use `ReactiveRedisTemplate` (rule #7). Removing the monolith filter is T4.9. **(Slice 3E)** `ReactiveRedisRateLimiter` (same token bucket `.lua`, same key `rl:v1:{...}:api-default`, capacity 200/5s, OPEN mode) + `GlobalRateLimitWebFilter` (`@Order(0)`, after Security). 429 with body 4.4 `RATE_LIMITED` + `Retry-After`. Reuses the `redis-coord` breaker (shares opening with `min_iat`). Note: subject by IP uses `getRemoteAddress` (trusted XFF = refinement).
- [x] T3.10. Correlation ID filter: generate `X-Correlation-Id` if it is not present, propagate it to the services and return it in the response. **(Slice 3D)** `CorrelationIdWebFilter` (highest precedence, before Security ⇒ the 4.4 error body carries the same id). Rewrites the request header (it is forwarded to the services), sets it in the response (`beforeCommit`) and puts it in the reactive context; it respects the client's id if present.
- [x] T3.11. Verify that the `Authorization` header is forwarded intact to the services. **(Slice 3D)** Verified in `ApiGatewayRoutingTest` (the stub backend receives `Bearer <token>` intact).
- [x] T3.12. Tolerant startup: the gateway must start even if the JWKS is not available yet, and retry. **(Slice 3A)** `NimbusReactiveJwtDecoder.withJwkSetUri` loads the keys lazily (first token), so the gateway starts without JWKS available. Explicit retry/cache = later refinement.

### Acceptance criteria

- [x] Integration tests: valid token → 200. Expired, bad signature, incorrect `iss` or `aud`, or algorithm other than ES256 → 401. (`ApiGatewayRoutingTest`.)
- [x] Test: token with `alg: HS256` or `alg: none` → 401. HS256 verified; `none`/no signature is rejected by the explicit `jwsAlgorithm(ES256)` restriction.
- [x] Test: `iat < min_iat` → 401 (`MinIatReactiveJwtDecoderTest`); the `TOKEN_REVOKED` code of the 4.4 body in `GatewayAuthenticationEntryPointTest`.
- [x] Test: behavior with Redis down according to P3.1 (fail-open verified in `MinIatReactiveJwtDecoderTest`).
- [x] Test: route with insufficient role → 403 (not 401). (`ApiGatewayRoutingTest`: CLIENT on `/reports` → 403 `FORBIDDEN`.)
- [x] Test: public routes work without a token. (`ApiGatewayRoutingTest`: `/services`, `/categories` without token → 200.)
- [x] Test: the rate limit responds 429 when the limit is exceeded (`GlobalRateLimitWebFilterTest` + `ReactiveRedisRateLimiterTest`: allow/reject/fail-open decision).
- [ ] The services do not respond with their own CORS headers (verified in Phase 4).

### Implementation notes

- **Slice 3A implemented and verified 2026-11-09** (branch `api-gateway`, module `backend/api-gateway`): **12 tests, BUILD SUCCESS**. Reactive ES256 resource server (`GatewaySecurityConfig` + `JwtAudienceValidator`), roles→authorities, route matrix (P3.3/P3.4) and tolerant startup. e2e test (`ApiGatewayRoutingTest`): stub backends + `MockWebServer` serving the JWKS + signed ES256 tokens (`TestJwks`); covers valid token→routes, no token/HS256/expired/incorrect `aud`/`iss`→401, CLIENT on ADMIN route→403, ADMIN→200, public without token→200, CORS at the edge. New deps: `spring-boot-starter-security`, `-oauth2-resource-server`, `spring-security-test` + `mockwebserver` (test).
- **Slice 3B implemented and verified 2026-11-09** (module `backend/api-gateway`): **19 tests, BUILD SUCCESS** (7 new in `MinIatReactiveJwtDecoderTest` + the 12 e2e remain green). `MinIatReactiveJwtDecoder` decorates the base decoder: after validating the token, it queries `auth:min_iat:{sub}` in `redis-coord` and rejects with `JwtValidationException` if `iat < min_iat`. **With this, the Phase 2B revocation already takes effect end to end.** New deps: `spring-boot-starter-data-redis-reactive` (+ `reactor-test`) and `spring-cloud-starter-circuitbreaker-reactor-resilience4j`. Config `spring.data.redis.*` (host/port/timeout; ACL `svc-gateway-coord` creds via env in prod).
- **P3.1 with circuit breaker (implemented):** the `min_iat` query is wrapped in a Resilience4j `CircuitBreaker` (`redis-coord`: window 10, minimum 5, 50% failure, 5 s open) with the source in `Mono.defer`, so on opening it **cuts instantly without attempting the connection** (it does not pay the timeout per request on the hot-path). **Fail-open** both on error and with the breaker open, with alert metric `gateway.min_iat.check{result=error|breaker-open|revoked|allowed|no-key}`. Verified that the open breaker does not touch Redis again.
- **Slice 3C implemented and verified 2026-11-09** (module `backend/api-gateway`): **23 tests, BUILD SUCCESS**. Uniform 4.4 error format in 401/403 with enum `GatewayErrorCode` and `WWW-Authenticate`. Tests: e2e covers `TOKEN_MISSING`/`TOKEN_EXPIRED`/`TOKEN_INVALID`/`FORBIDDEN` with the body shape; unit (`GatewayAuthenticationEntryPointTest`) covers `TOKEN_REVOKED` and the Bearer challenge. The `correlationId` is read from `X-Correlation-Id` if present (it will be set by T3.10) or generated.
- **Slice 3D implemented and verified 2026-11-09** (module `backend/api-gateway`): **26 tests, BUILD SUCCESS**. `CorrelationIdWebFilter` (T3.10) + verification of the `Authorization` passthrough (T3.11). The correlation id runs before Security, so the 4.4 error body is correlated with the services' logs.
- **Slice 3E implemented and verified 2026-11-09** (module `backend/api-gateway`): **34 tests, BUILD SUCCESS**. Global `api-default` ceiling ported to the gateway (`ReactiveRedisRateLimiter` + `GlobalRateLimitWebFilter`), same `.lua`/key/policy as the monolith, OPEN mode, shared `redis-coord` breaker. 429 with body 4.4. Removing the monolith's `GlobalRateLimitFilter` is T4.9 (Phase 4).
- **Phase 3 (code) COMPLETE 2026-11-09** (module `backend/api-gateway`, **35 tests, BUILD SUCCESS**): T3.1–T3.12 done. T3.8 closed with `globalcors` per environment (prod placeholder pending the real domain, P3.6). **Only the e2e verification in staging remains, which the plan groups in Phase 6.** Next: **Phase 4** (services as standard resource servers: the monolith and notif validate the JWT with the same JWKS/ES256 config, their own verification is removed and the monolith's `GlobalRateLimitFilter` is retired, T4.9).

---

## Phase 4: Services as standard resource servers

**Objective:** the monolith and notif verify the JWT with the same standard configuration (JWKS + ES256). All the own verification code is removed. The services keep only domain authorization.

**Prerequisites:** Phases 1 and 3 complete.

### Blocking pending items

- [x] **P4.1. Do the services also check `min_iat`?**
  Decision: **No.** The `min_iat` check lives only at the gateway (row 11). The services do not touch `redis-coord` for auth. Network isolation (P3.8) + future mTLS (row 14) is the guarantee that no one reaches a service without going through the gateway.
- [x] **P4.2. Are the role-per-route rules kept in the services?**
  Decision (2026-11-08, row #8): **No.** The services **stop verifying roles**; role-per-route lives **only** at the gateway. The services keep **only the domain rules** (resource ownership/participation: "the offerer only edits their service", "only the participant sees the request"). **Compensating control:** the services become unreachable from the internet (P3.8) and, in the future, **internal mTLS** gateway↔services (row 14). This decision is **preserved**. *Note:* it removes the defense in depth of authorization → P3.8 goes from recommendation to hard invariant; hence the mTLS.
- [x] **P4.3. Inventory of existing domain authorization rules** (for example, "the seller only edits their products", "only the buyer rates their order"), to confirm that none are lost when removing the own filter.
  Decision/inventory (2026-11-09, verified in code — all use `CurrentUser.id()` = JWT `sub` and **stay** in the services; none is role-per-route):
  - **services / `MarketplaceService`:** edit/activate/deactivate/delete service → owner (`requesterId == service.offererId`).
  - **profiles / `AddressService`:** edit/delete address → owner (`requesterId == address.userId`).
  - **profiles / `OffererAvailabilityService`:** edit/delete slot → owner (`requesterId == slot.offererId`).
  - **requests / `ServiceRequestCommandService`:** `requireOwnership(ownerId, actorId)` + `requireParticipant`; cancel distinguishes client/offerer.
  - **requests / `ServiceRequestQueryService`:** view detail → participant **or admin** (`!isAdmin && !isParticipant`).
  - **requests / `RescheduleProposalService`:** `requireOwnership` + participant (client/offerer).
  - **reports / `RequestReportService`:** create report on a request → participant.
  - **feedback / `ServiceFeedbackService`:** service feedback → only the request's client.
  - **feedback / `ClientFeedbackService`:** client feedback → only the request's offerer.
  - **admin / `AdminActionGuard`:** `requireNotSelf` (an admin cannot ban/delete themselves) + "another active admin must remain".
  - **Fine-grained admin bypass:** `CurrentUser.isAdmin()` (reads `ROLE_ADMIN` from the authorities) is used in `ServiceRequestQueryService` → the resource server converter **must** keep mapping `roles`→`ROLE_*` (same as the gateway) so it keeps working.
  - **Finding for T4.6:** today ALL these rules throw `UnauthorizedException`→**401**. Separating ownership/participation to **403** (decision #12/M10) requires a **different exception** (e.g. `ForbiddenException`→403) and remapping ~10 places, **distinguishing them** from the `UnauthorizedException`s that ARE authentication (invalid login, banned, refresh) and remain 401.

- [x] **P4.4 (added 2026-11-09). Network exposure during Phase 4.** User decision: **wire the gateway as the only entry now** (not defer to Phase 7). The gateway enters `docker-compose.yml` as the only published port; monolith and notif stop mapping to the host (internal network only). Thus P3.8 (compensating control of decision #8) is real from the moment the monolith loses its role-gating, not a future promise.

### Tasks

- [x] T4.1. Monolith: add `spring-boot-starter-oauth2-resource-server` and the same configuration from T3.1 to T3.4 (servlet version). **(4A)** ES256 decoder built with the issuer's **local public key** (`JwtKeys`, without an HTTP self-call to the JWKS) + `typ`/`iss`/`aud`/timestamps; converter `roles→ROLE_*`.
- [x] T4.2. Monolith: **remove** `JwtService.resolve(...)` and `JwtAuthenticationFilter`. `JwtService` remains only as issuer (until Phase 8). **Also remove** the **role-per-route** rules from `SecurityConfig`. **(4A)** Done: `JwtAuthenticationFilter` and its test deleted, `resolve()` removed; the `hasRole("ADMIN")` (admin/**, reports actions, GET reports, POST categories) become `authenticated()`. The per-request revalidation of roles/status (M34) disappears with the filter.
- [x] T4.3. Notif: same configuration and **remove** `JwtTokenVerifier` and its filter. **(4B)** Notif goes from **HS256 to an ES256 resource server** reading the issuer's JWKS (`withJwkSetUri`, like the gateway; notif is not the issuer). Removed `JwtTokenVerifier`, `JwtAuthenticationFilter` (+`JwtTokenVerifierTest`) and the jjwt deps. `CurrentUser.id()` reads `jwt.getSubject()` (`Long` fallback). Config `serviya.security.jwt.*` (without `JWT_SECRET`). The integration test migrated to `jwt()` (`spring-security-test` post-processor). **Important:** notif was broken for ES256 tokens (it was still on HS256 since Phase 1); this fixes it.
- [x] T4.4. Obtain the userId in the domain code from `Jwt#getSubject()` through a single helper or adapter per service. **(4A)** The **same `CurrentUser.id()` API** is kept, changing its internals to read `jwt.getSubject()` (with fallback to a `Long` principal for web slice tests) → the ~N controllers and the ~10 domain rules were not touched. `RateLimitSubject.of` was also updated for the `Jwt` principal.
- [x] T4.5. Remove the CORS configuration from the services (it stays at the gateway). **(4A)** CORS removed from the monolith's `SecurityConfig`.
- [x] T4.6. Apply the 4.4 error format to the services' 401/403 responses. **Behavior change (decision #12 / M10).** **(4C)** New `ForbiddenException`→**403** (`code: FORBIDDEN`); the ~10 ownership/participation places (MarketplaceService, AddressService, OffererAvailabilityService, ServiceRequest*Service, RescheduleProposalService, RequestReportService, Service/ClientFeedbackService) migrated from `UnauthorizedException` to `ForbiddenException`. Authentication (login/ban/refresh) **remains 401** (`UnauthorizedException`, `code: UNAUTHORIZED`). `ErrorResponse` extended with `code`+`correlationId` (4.4; keeps `path`/`timestamp`); `GlobalExceptionHandler` and `RestAccessErrorHandler` aligned. Memory `unauthorized-maps-to-401` updated. **Pending: notify the frontend** (do not refresh on 403). Note: notif uses 404 for IDOR; its handler still lacks the 4.4 `code` (minor).
- [x] T4.7. Migrate the tests to `spring-security-test` (`jwt()`/`mockJwt()`), without depending on the real issuer. **(4A — no migration was needed)** The web slice tests (`AccountControllerIntegrationTest`, `OffererAvailabilityControllerIntegrationTest`) use `@AutoConfigureMockMvc(addFilters=false)` + a direct `Long` principal; the fallback of `CurrentUser.id()`/`RateLimitSubject` keeps them green without changes. If in 4B/4C tests are added that exercise the real chain, `jwt()` will be used.
- [x] T4.8. Review and cover the P4.3 domain rules with tests. **(4C)** The ~10 rules already had tests (asserts of the authorization exception); migrated from `UnauthorizedException` to `ForbiddenException` (services + `OffererAvailabilityControllerIntegrationTest` now expects **403**). **487 tests, BUILD SUCCESS.**
- [x] T4.9. **Remove the monolith's global rate limiting.** **(4A + rate-limit slice 2026-11-09)** `GlobalRateLimitFilter` removed in 4A. **Now also `RateLimitingFilter`:** the auth quotas per IP (login/registration/reset, sliding window) were **ported to the gateway** (`ReactiveRedisRateLimiter.tryConsumeSliding` + `AuthRateLimitWebFilter`, `serviya.ratelimit.auth`; sliding window `.lua` + `z*` ACL for `svc-gateway-coord`). The gateway sees the client's real IP at the edge → it is the right place. In the monolith only **domain-aware** rate limiting remains: `reset-email` (per email, in `AuthController`) and the per-endpoint `@RateLimit` interceptor. Closes P3.7. **gateway 46 · monolith 489 tests.**

### Acceptance criteria

- [x] No own JWT verification class remains in the monolith or in notif. **Verified** (grep of `verifyWith`/`JwtTokenVerifier`/`JwtAuthenticationFilter` in `*/src/main` = empty). `JwtService` only issues.
- [x] The JWT security configuration is **identical** in both services, except for URLs. ES256 + `iss`/`aud`/`typ`/timestamps + `roles→ROLE_*` converter; they differ only in the key source (monolith: local public key because it is the issuer; gateway and notif: the issuer's JWKS).
- [x] All the P4.3 rules have tests. (Migrated to `ForbiddenException`/403 in 4C.)
- [x] The existing test suites pass. Monolith **487**, notif **30**, gateway **35** — all BUILD SUCCESS.

> **🎉 PHASE 4 COMPLETE (2026-11-09).** Monolith and notif are standard ES256 resource servers without their own verification; role-per-route and CORS centralized at the gateway; ownership/participation → 403; isolated network (only the gateway exposed).
> **Minor pending items:** (a) ✅ **frontend 401→403:** no change needed — `api.js` already distinguishes (only the **401** clears the token and redirects; the **403** falls to a normal error without logging out). Phase 6 (T6.5–T6.7) will add the refresh interceptor. (c) ✅ **4.4 `code` in notif:** notif's `ErrorResponse`/handlers aligned (`code` + `correlationId` from `X-Request-Id`). (b) ✅ **total removal of `RateLimitingFilter`:** done — the auth quotas per IP were ported to the gateway (`AuthRateLimitWebFilter` + sliding window in `redis-coord`) and the monolith filter was removed (closes T4.9/P3.7).
> **Next: Phase 5** (machine identity / `client_credentials` + internal mTLS) — it has its own blocking pending items (P5.1–P5.6) to review beforehand.

### Implementation notes

- **Slice 4-infra done 2026-11-09** (P4.4 materialized, **35 gateway tests green**): `docker-compose.yml` already had the gateway as the **only port** (`8080`) and `backend`/`notif` in `expose` (internal network); what was missing was making the gateway **functional** in Docker. Added:
  - Gateway in `docker-compose.yml`: JWT validation env (`JWT_JWKS_URI`→`http://backend:8080/.well-known/jwks.json`, `JWT_ISSUER`/`JWT_AUDIENCE`/`JWT_CLOCK_SKEW`) + access to `redis-coord` (`REDIS_COORD_*`, user `svc-gateway-coord`) + `redis-net` network.
  - Gateway `application.yaml`: `spring.data.redis.username/password` from `REDIS_COORD_USER/PASSWORD`.
  - Redis ACL: new user `svc-gateway-coord` (`~auth:min_iat:* ~rl:*` + token bucket commands; without `z*`/`lock:*`) in `users.coord.acl.tpl` + `render-acl.sh` + `.env.example` (root and `infra/redis`).
  - **Operation:** before `up` the ACL must be **re-rendered** (`infra/redis/acl/render-acl.sh`) to include the new user; the frontend keeps calling `:8080` (the gateway inherited that port from the monolith, so its config does not change).
- **Slice 4A done and verified 2026-11-09** (monolith, **487 tests, BUILD SUCCESS**): the monolith is a standard resource server. `pom`: `spring-boot-starter-oauth2-resource-server`. `SecurityConfig` rewritten (ES256 decoder with local public key + roles converter, no CORS, `hasRole`→`authenticated()`, resource server; `GlobalRateLimitFilter` out, `RateLimitingFilter` in). `CurrentUser.id()` reads `jwt.getSubject()` (`Long` fallback); `RateLimitSubject` likewise. `JwtService.resolve()` and `JwtAuthenticationFilter`(+test) **removed**; `JwtServiceTest` trimmed to issuance. New `JwtAudienceValidator` (servlet). The ~10 domain rules (P4.3) and the web slice tests pass without changes.
- **Implementation decision (monolith decoder):** it validates with the **local public key** (`JwtKeys`), not via `jwk-set-uri` to its own JWKS, to avoid an HTTP self-call and startup coupling. Config equivalent to the gateway's except for the key source (criterion "identical except URLs").
- **Slice 4B done and verified 2026-11-09** (notifications-service, **30 tests, BUILD SUCCESS**, incl. Testcontainers integration): notif is an ES256 resource server via the issuer's JWKS. `pom`: jjwt out, `oauth2-resource-server` in. `SecurityConfig` with `withJwkSetUri` decoder + converter + validators (same pattern as the gateway); `CurrentUser.id()` reads `sub`; new `JwtAudienceValidator`. Removed `JwtTokenVerifier`/`JwtAuthenticationFilter`/test; `SecretKeys` is kept (used by `PiiAttributeConverter`). Notif's `docker-compose`: `JWT_JWKS_URI`/`ISSUER`/`AUDIENCE` instead of `JWT_SECRET`. Integration test migrated to `jwt()`. **JWT config identical in gateway and notif except that both read the JWKS; the monolith uses its local key** (it is the issuer).

---

## Integration with the chat microservice (merge of `main`, 2026-11-09)

When bringing `origin/main` (PR #56, the chat team) into the `api-gateway` branch, overlaps with the gateway/compose/ACL appeared. Findings and resolutions:

1. **The chat WebSocket authenticates with a TICKET in the query, not Bearer.** The handshake `GET /api/chat/v1/ws?ticket=...` does not carry `Authorization` (browsers cannot set it in WS). Our `anyExchange().authenticated()` chain would reject it with 401. **Resolution:** `/api/chat/v1/ws` → `permitAll` at the gateway (the chat-service validates the one-time ticket). ⚠️ *Gap:* the gateway does NOT apply `min_iat` to the WS handshake; live revocation of a long WS connection is the chat's responsibility (ticket TTL + connection lifecycle).
2. **Chat JWKS (P3.3 is kept).** The chat read the JWKS at `gateway:8080/.well-known/jwks.json`, but **P3.3 says the JWKS is private and is not exposed at the edge**. **Resolution (user decision):** the JWKS is NOT opened at the gateway; the chat reads it **directly from the monolith** (`backend:8080/.well-known/jwks.json`) over the internal network, just like notif. The default was changed in `chat-service/application.yaml`, `docker-compose.yml` and `.env.example`. **Verified:** the chat already validates fully (`JwtDecoderConfig`: ES256 + `typ=at+jwt` + `iss` + `aud` + timestamps; `JwtTokenValidationTest` green). It is as aligned as notif/gateway.
3. **Duplicated correlation (two filters, two headers).** The chat added `CorrelationIdFilter` (`GlobalFilter`, `X-Request-Id`) and we added `CorrelationIdWebFilter` (`WebFilter`, `X-Correlation-Id`). **Resolution:** unified on **`X-Request-Id`**; **our `WebFilter` is kept** (it runs before Security ⇒ it covers the edge 401/403, which the chat's `GlobalFilter` does not reach) by renaming its header, the chat's `CorrelationIdFilter` is **removed**, and the error writers (`GatewayErrorWriter`, `GlobalExceptionHandler`, `RestAccessErrorHandler`) read `X-Request-Id`.
4. **Origin:** the chat's `OriginHeaderFilter` is adopted (it removes `Origin` except in the WS handshake, which validates origin) instead of `RemoveRequestHeader=Origin`. It partially covers P2.2.
5. **ACL / compose / env:** both ACL users merged (`svc-gateway-coord` + `chat`), both services and passwords. The chat's `render-acl.sh` already fixes `chmod` 640→644 (the container reads the ACL as uid 999).
6. **Monolith:** `banUser`/`deleteUser` now do **both** `sessionRevocationService.revokeAllSessions(...)` (ours) **and** `chatEventPublisher.user{Suspended,Deleted}(...)` (chat). They coexist without conflict.
7. **Alignment OK:** the chat is an ES256/JWKS resource server (its docs had already been aligned), consistent with Phase 4.

**Decisions applied:** (1) WS → `permitAll` at the gateway (approved); (2) JWKS is **NOT** exposed at the gateway (P3.3 is kept) → the chat reads it from the monolith. Missing: build + tests of the full merge and commit.

## Phase 5: Machine identity (service to service)

**Objective:** calls between services without a user behind them (the monolith calling notif, jobs, internal processes) authenticate with service tokens, without open internal endpoints.

**Prerequisites:** Phases 1 and 4 complete.

### Blocking pending items

- [ ] **P5.1. Inventory of current service-to-service calls:** who calls whom, with which endpoint and how it authenticates today.
  Decision: _(note)_ today the synchronous surface is **small**: monolith→notif is already **asynchronous** (transactional outbox → RabbitMQ, not a REST call). Most internal traffic is gateway→services. **But** this surface **will grow** with the auth separation (the gateway/services querying identity, `client_credentials`, the chat, etc.), so Phase 5 is kept as a future investment even though today it touches little.
- [ ] **P5.2. Service token format.** Proposal: same issuer and same key, `sub = "service:<name>"`, `scope` claim (for example `notifications:send`), no user `roles` and with a short lifetime.
  Decision:
- [ ] **P5.3. Client authentication to identity:** `client_secret` (simpler) or `private_key_jwt` (more secure). Where the secrets are stored (same as P1.1).
  Decision:
- [ ] **P5.4. Internal calls:** do they go through the gateway or directly over the internal network? If they go directly, the receiving service validates the token (it already does with Phase 4).
  Decision:
- [ ] **P5.5. Asynchronous messaging** (if it exists or is introduced in Phase 8): the producer includes `userId` in the message and the broker is protected with its own credentials. JWTs are not forwarded in messages.
  Decision:
- [ ] **P5.6. Internal mTLS gateway↔services (decision #14, to be preserved).** Since role-per-route lives only at the gateway and the services no longer verify roles, network isolation is a hard invariant (P3.8). Internal mTLS is the compensating control: it mutually authenticates gateway and services and encrypts internal traffic, so that an attacker on the internal network cannot skip the gateway. Define the internal CA, certificate issuance/rotation and termination point (sidecar/mesh or Spring native). *It does not block Phases 1–4; it is later hardening.*
  Decision:

### Tasks

- [ ] T5.1. `POST /oauth/token` endpoint with `grant_type=client_credentials` in the identity module (client registration in a database or configuration, with the secret hashed).
- [ ] T5.2. In the calling services: an HTTP client that obtains and caches the service token, and renews it before it expires (Spring `OAuth2AuthorizedClientManager` with `client_credentials`).
- [ ] T5.3. In the receivers: rules that require the corresponding scope on the internal endpoints (`hasAuthority("SCOPE_notifications:send")`).
- [ ] T5.4. Ensure that a **user** token cannot call service endpoints, and vice versa.

### Acceptance criteria

- [ ] Each P5.1 call works with a service token.
- [ ] Test: an internal endpoint without a token, or with a user token, responds 401/403.
- [ ] No "internal" endpoint remains without authentication.

### Implementation notes
_(complete during implementation)_

---

## Phase 6: Observability, frontend and end-to-end tests

**Objective:** have everything needed to operate and verify the system before the cut.

**Prerequisites:** Phases 1 to 5 complete in staging.

### Blocking pending items

- [x] **P6.1. Where the security audit is stored.**
  Decision (2026-11-09): **own `security_audit` table** in the monolith **+ structured JSON logs** with `correlationId` (collectable later by a collector). Light and sufficient pre-prod; SIEM and formal retention policy are defined in prod.
- [x] **P6.2. Metrics and alerting tool** and thresholds.
  Decision (2026-11-09): **Micrometer → Prometheus** (actuator `/prometheus`) + **Grafana**. Thresholds: 401/403 rate by code, Redis failures (`redis-coord` breaker open), errors obtaining the JWKS, refresh reuses, `min_iat` check latency. (The gateway already emits `gateway.min_iat.check` and `gateway.ratelimit.decision`.)
- [x] **P6.3. Owner of the frontend change.**
  Decision (2026-11-09): the team itself (whoever leads this migration). The frontend slice is addressed **first** in Phase 6.

### Tasks

**Audit and observability**
- [x] T6.1. Audit events with userId, IP, user agent, date and result. **(6-obs-B)** `security_audit` table (`ddl-auto`) + `SecurityAuditService` (best effort, does not break the business) + `REQUIRES_NEW` adapter (the event is persisted even if the business operation throws). IP/UA/correlationId from the request context (`AuditContextFilter`). **Wired** into: `LOGIN_SUCCESS`/`LOGIN_FAILURE`, `REFRESH`, **`REFRESH_REUSE_DETECTED`**, `LOGOUT`, `LOGOUT_ALL`, `BAN`, `ROLE_REVOKE`, `PASSWORD_CHANGE`, `PASSWORD_RESET`, `ACCOUNT_DELETE`. Tokens and passwords are not logged (rule #5). (`jti` in the event: minor pending.)
- [x] T6.2. Metrics: 401/403 rate by code, `min_iat` check latency, Redis errors, errors obtaining the JWKS, refresh per minute and detected reuses. **(6-obs-A + 6-obs-C)** **Prometheus** endpoint in the 3 Java services, separate management port 9090 NOT published. **401/403/429 by code** via `gateway.auth.error{status,code}`. **Redis errors** via `gateway.min_iat.check{result=error|breaker-open}` + `gateway.ratelimit.decision`. **(6-obs-C)** **`min_iat` latency** = `gateway.min_iat.latency` (Timer in `MinIatReactiveJwtDecoder`); **JWKS/decoding errors** = `gateway.jwt.decode{result=error}` (delegated decoder failure); **refresh/minute and reuses** = `security.audit.event{type=REFRESH|REFRESH_REUSE_DETECTED}` (from the audit adapter, 6-obs-B).
- [x] T6.3. Alerts according to P6.2. **(6-obs-C)** `documents/software-architecture/microservicios/observability/prometheus-alerts.yml`: refresh reuse (critical), failed login spike, `min_iat` in fail-open, redis-coord breaker open, decoding/JWKS error spike, high `min_iat` latency, 401 wall. They are **authored** now; they are deployed with the stack in Phase 7.
- [x] T6.4. Correlation ID (`X-Request-Id`) in the logs. **(6-obs-C)** Servlet services: MDC `requestId` via `AuditContextFilter` (monolith) and `CorrelationIdMdcFilter` (notif) + `logging.pattern.level: "%5p [%X{requestId:-}]"`. *(Reactive gateway: the reactor-context→MDC bridge remains as a minor refinement; the id already travels in the `X-Request-Id` header propagated by `CorrelationIdWebFilter`, so end-to-end correlation works from the monolith/notif.)*

**Frontend** — **(slice 6-frontend done 2026-11-09; `api.js` + sidebars; lint/build green)**
- [x] T6.5. HTTP interceptor: on a 401, refresh **only once** and retry. If the refresh fails, go to login. **(`doRequest` with `isRetry`: authenticated 401 → `tryRefresh()` → retry; if it fails → `clearToken`+`/login`.)**
- [x] T6.6. **Single shared refresh:** if several requests receive a 401 at the same time, they all wait for the same refresh promise. **(`refreshPromise` at module level, single-flight.)**
- [x] T6.7. Distinguish 401 (refresh) from 403 (show "no permission"). **(The 403 falls to the generic error with `code=FORBIDDEN`; it neither refreshes nor logs out.)**
- [x] T6.8. Refresh handling according to P2.1 (automatic cookie). **(`credentials:'include'` in `fetch`: it receives the cookie on login/register and sends it on `/auth/refresh` and `/auth/logout`.) Also: `authApi.logout()` (revokes the family + clears the cookie) wired into both sidebars.**

**End-to-end tests (in staging)**
- [ ] T6.9. Login → navigation → access expiration → transparent refresh.
- [ ] T6.10. Ban a user with an active session → their next request returns 401 and the refresh fails.
- [ ] T6.11. Remove a role → immediate 401 and, after the refresh, the role is no longer there.
- [ ] T6.12. acquireRole → immediate access to the new role.
- [ ] T6.13. Refresh reuse → session revoked and alert triggered.
- [ ] T6.14. Full key rotation (P1.2) without errors for the users.
- [ ] T6.15. Redis down → behavior according to P3.1.
- [ ] T6.16. Service-to-service calls of P5.1.
- [ ] T6.17. Basic load test of the gateway with the `min_iat` check active.

**Contract tests (M24 — the migration's safety net)**

> STATE §6.1/M24(e) asks for contract tests between the gateway and each service and on the event schemas. This migration creates exactly that seam (the gateway validates and routes; the services assume a token and header contract), so the contract is fixed as a **versioned artifact**, not just as ad-hoc tests.

- [ ] T6.18. Choose a tool (**Spring Cloud Contract** for the Java side; **Pact** if the Python chat is to be included) and leave it in the `pom`/CI.
- [ ] T6.19. **Token and edge header contract** as a shared artifact: mandatory access token claims (contract 4.1), `typ: at+jwt`, `alg: ES256`, and the headers the gateway guarantees/injects (`Authorization` intact, `X-Correlation-Id`). One test per service verifies that it rejects a token that violates the contract (alg != ES256, incorrect `aud`, invalid signature) and accepts a valid one.
- [ ] T6.20. **JWKS contract**: the issuer publishes a JWKS with the expected shape (ES256, `kid`, without the private parameter `d`); the verifiers (gateway, monolith, notif, chat) have a test that consumes that contract.
- [ ] T6.21. **4.4 error contract**: gateway and services respond with the same error JSON and the same codes (`TOKEN_EXPIRED`, `TOKEN_REVOKED`, `FORBIDDEN`, `RATE_LIMITED`, …) for each case.
- [ ] T6.22. Integrate the contract tests into CI as a gate (they fail the build if a producer breaks a consumer's contract).

### Acceptance criteria

- [ ] All the T6.9 to T6.17 scenarios pass in staging.
- [ ] The dashboards and alerts are active in staging.
- [ ] The contract tests (T6.18–T6.22) pass and are integrated into CI as a gate; breaking the token, JWKS or error contract fails the build.

### Implementation notes

- **Nuanced prerequisite (2026-11-09):** although the plan asks for "Phases 1–5", **most of Phase 6 does NOT depend on Phase 5** (machine identity). Frontend (T6.5–T6.8), observability (T6.1–T6.4) and contract tests (T6.18–T6.22) depend only on Phases 1–4 (done). Only the e2e in staging (T6.9–T6.17, especially T6.16 service-to-service) needs Phase 5 + a deployed staging environment. **Agreed order:** (1) frontend → (2) observability → (3) contract tests → (4) e2e when there is staging.
- **The chat enters Phase 6:** it is already part of the system, so the contract tests (T6.19–T6.21: token/JWKS/error) and the e2e include its auth (REST Bearer + `min_iat`; WS handshake by ticket). Its JWT validation is already complete (`JwtDecoderConfig`: ES256+`typ`+`iss`+`aud`+timestamps, verified).

**Slice 6-frontend (start, agreed — depends only on Phases 1–4):**
Current state (`frontend/serviya/src/shared/api.js`): token in `localStorage`; on **401** it does `clearToken()`+redirect to `/login`; there is **no** refresh and it does **not** use `credentials:'include'` (the HttpOnly refresh cookie is neither sent nor received). It already reads `code` from errors (for the chat) → compatible with the 4.4 `code` that the monolith and notif now send.
- **T6.8 (cookie):** `fetch` with `credentials:'include'` on login/register (to **receive** the refresh Set-Cookie) and on `/auth/refresh` and `/auth/logout` (to **send** it). The cookie is `SameSite=Strict; Path=/api/v1/auth`; in dev `localhost:5173→:8080` is same-site, so it travels.
- **T6.5 (interceptor):** on a **401** in an authenticated request, instead of logging out: call **once** `POST /api/v1/auth/refresh`; if it returns a new access → `saveToken` + **retry** the original request; if the refresh fails → `clearToken` + go to `/login`.
- **T6.6 (single shared refresh):** a module-level `refreshPromise`; if there is a refresh in flight, concurrent 401s wait for the SAME promise (avoids a refresh storm and race rotations).
- **T6.7 (401 vs 403):** the **403** does NOT refresh or log out (it is already the behavior: it falls to a normal error with `code=FORBIDDEN`); show "no permission". Only the **401** triggers the refresh.
- **logout:** `POST /api/v1/auth/logout` (sends the cookie; the backend revokes the family and clears the cookie) + local `clearToken()`. Optional: `logout-all` → `POST /api/v1/users/.../logout-all`? (actually `/api/v1/auth/logout-all`, authenticated).
- **Verification:** manual in the browser (login → wait for the 15m access expiration or force a 401 → see the transparent refresh; ban the user → the next refresh fails → login).

**Observability in sub-slices (agreed 2026-11-09, light P6.1/P6.2 approach):**
- **6-obs-A done 2026-11-09** (gateway 47 · notif 30 tests): Prometheus endpoint in the 3 Java services (management port 9090 not published) + `gateway.auth.error{status,code}` counter (401/403/429 rate). Dep `micrometer-registry-prometheus` in notif and gateway (the monolith already had it).
- **6-obs-B done 2026-11-09** (monolith **491 tests**, ArchUnit green): `security_audit` table + `SecurityAuditService` + adapter (`REQUIRES_NEW`) with the metric `security.audit.event{type,result}` (from here come "refresh/minute" = `REFRESH` events and "detected reuses" = `REFRESH_REUSE_DETECTED`, closing that part of T6.2). Wired into the 11 auth events. IP/UA/correlationId context via `AuditContextFilter`. All in `shared/audit` (like `shared/ratelimit`). Tests: `SecurityAuditServiceTest` + verify of the reuse in `RefreshTokenServiceTest`; 4 `@InjectMocks` tests gained the mock.
  - **✅ Rollback bug FIXED 2026-11-09:** `RefreshTokenService.refresh` now has `@Transactional(noRollbackFor = UnauthorizedException.class)`. Before, the paths that **revoke the family and then throw** (reuse detected, banned/deleted account) reverted the revocation when the `UnauthorizedException` propagated → the stolen family was not revoked. With `noRollbackFor` the revocation is **committed**; the throws that do not touch the DB (absent/invalid/expired token) commit an empty tx. *(Minor pending: a transactional integration test would reinforce it; correctness is given by the annotation semantics.)*
- **6-obs-C done 2026-11-09** (gateway **49 tests**, notif **30**, monolith compiles): **`min_iat` latency** metric (`gateway.min_iat.latency`) + **decoding/JWKS errors** counter (`gateway.jwt.decode{result=error}`) in the gateway; **Prometheus alert rules** (T6.3, `observability/prometheus-alerts.yml`); **correlation-id in the logs** of the servlet services (T6.4, MDC `requestId` + pattern). Closes T6.2/T6.3/T6.4. Minor pending: reactor→MDC bridge in the gateway. Grafana/dashboards and deployment of the observability stack go with staging (Phase 7).
- **Phase 6 observability COMPLETE** (6-obs-A/B/C). Only the e2e in staging of Phase 6 is missing (goes with Phase 7).

---

## Phase 7: Big-bang cut

**Objective:** move production to the new scheme in a single coordinated deployment. **It does not include the identity extraction (Phase 8).**

**Prerequisites:** Phases 1 to 6 complete and verified in staging.

### Blocking pending items

- [ ] **P7.1. Date and window of the cut:** outside the marketplace's high-traffic hours and days.
  Decision:
- [ ] **P7.2. Communication to users:** prior notice that they will have to log in again.
  Decision:
- [ ] **P7.3. Written rollback plan tested in staging:** how to go back to HS256 and to the previous versions, with a target rollback time.
  Decision:
- [ ] **P7.4. Go/no-go and rollback criteria:** for example, 401 or 5xx error rate above a threshold for N minutes.
  Decision:
- [ ] **P7.5. Production keys generated and loaded** according to P1.1, and verified.
  Decision:

### Tasks: deployment order

- [ ] T7.1. Deploy the **frontend** with refresh support (tolerant to the absence of the refresh token).
- [ ] T7.2. Deploy the **monolith** (ES256 issuer, JWKS, refresh, `min_iat`, resource server). Verify that `/.well-known/jwks.json` responds.
- [ ] T7.3. Deploy **notif** (resource server).
- [ ] T7.4. Deploy the **gateway**.
- [ ] T7.5. Smoke tests in production: login, refresh, one route per role, one service-to-service call.
- [ ] T7.6. Monitor during the window according to P7.4.
- [ ] T7.7. Remove `JWT_SECRET` from all environments after the stabilization period.

### Acceptance criteria

- [ ] The smoke tests pass.
- [ ] The metrics are within the P7.4 thresholds during the window.
- [ ] `JWT_SECRET` no longer exists in any environment.

### Implementation notes
_(complete during implementation)_

---

## Phase 8: Identity service extraction

**Objective:** move the complete `users` module (accounts, credentials, roles, bans, issuance, refresh, JWKS, `client_credentials`, password reset and user management for administrators) to an independent identity service with its own database.

**Prerequisites:** Phase 7 stable in production. **Separate release.**

### Blocking pending items

- [ ] **P8.1. Domain effects of the ban.** What happens to the active listings, in-progress orders and pending payments of a banned seller? And of a buyer?
  Decision:
- [ ] **P8.2. Orchestration of `acquireRole`.** If becoming `SELLER` requires marketplace onboarding (store data, verification, terms), who orchestrates it? Proposal: the monolith validates the onboarding and then calls identity to grant the role (with a service token). Define the compensation if it fails halfway.
  Decision:
- [ ] **P8.3. Messaging broker** for events (Kafka, RabbitMQ or another) and delivery guarantees.
  Decision:
- [ ] **P8.4. Event schemas** of contract 4.5: fields, versioning and compatibility policy.
  Decision:
- [ ] **P8.5. Content of the users read replica** in the monolith (for example, `userId`, display name, status, roles). The minimum necessary.
  Decision:
- [ ] **P8.6. Data migration strategy:** how users, credentials, roles and refresh tokens are moved to the new database, and how the cut is made (window, prior synchronization, verification).
  Decision:
- [ ] **P8.7. Account deletion policy (Law 1581 of 2012, Habeas Data):** what is deleted, what is anonymized and what is kept (for example, orders due to accounting obligations)? How is it propagated to the replicas?
  Decision:
- [ ] **P8.8. Keep the own issuer or migrate to Keycloak?** If Keycloak is chosen, this phase is redesigned.
  Decision:

### Tasks

**Identity service**
- [ ] T8.1. Create the service by moving the hexagonal layers of the `users` module (application, ports and adapters) with minimal changes.
- [ ] T8.2. Identity's own database and migration according to P8.6.
- [ ] T8.3. Move `JwtService` (issuer), JWKS, refresh, `min_iat` (writer), `client_credentials`, `PasswordResetTokenService` and user management for administrators.
- [ ] T8.4. **Keep the same `iss`** (logical URL of P1.3) and the same signing key, or rotate it with the procedure of P1.2.
- [ ] T8.5. **Outbox** pattern to publish the events of 4.5 reliably.
- [ ] T8.6. Sending emails (password reset, welcome): identity publishes an event and notif sends it.

**Monolith**
- [ ] T8.7. Remove the FKs to the users table. `user_id`, `seller_id` and `buyer_id` become logical references.
- [ ] T8.8. Read replica according to P8.5, fed by events, with idempotent consumers.
- [ ] T8.9. Domain reactions according to P8.1 (for example, on `UserBanned`, unpublish products).
- [ ] T8.10. `acquireRole` flow according to P8.2.
- [ ] T8.11. Remove the `users` module from the monolith.

**Gateway and infrastructure**
- [ ] T8.12. Route `/auth/**`, `/oauth/token` and `/.well-known/jwks.json` to the new service.
- [ ] T8.13. Update `jwk-set-uri` in the gateway and the services if the internal URL changes.
- [ ] T8.14. Update the `client_credentials` clients so they point to the new service.

### Acceptance criteria

- [ ] The E2E tests of Phase 6 pass against the new service.
- [ ] The monolith has no access to the identity database or code of the `users` module.
- [ ] The events are delivered even if the broker fails temporarily (outbox test).
- [ ] The monolith's read replica is consistent after a full reprocessing of events.
- [ ] The account deletion flow complies with P8.7.

### Implementation notes
_(complete during implementation)_

---

## 14. Consolidated pending register

| ID | Phase | Pending | Type | Status |
|---|---|---|---|---|
| P1.1 | 1 | Private key storage | Technical/operation | **Closed: `.env`+compose** (prod manager = debt) |
| P1.2 | 1 | Key rotation procedure | Operation | **Closed** (multi-key JWKS; frequency when setting up prod) |
| P1.3 | 1 | Value of `iss` | Technical | **Closed: `https://auth.serviya.local`** |
| P1.4 | 1 | Value of `aud` | Technical | **Closed: `marketplace-api`** |
| P1.5 | 1 | Access token lifetime | Technical | **Closed: 15m** (`JWT_ACCESS_TTL`) |
| P1.6 | 1 | Use `typ: at+jwt` | Technical | **Closed: Yes** |
| P1.7 | 1 | JDK version (CVE-2022-21449) | Technical | **Closed:** temurin:21, safe |
| P1.8 | 1 | Coordination with the chat team (HS256→ES256) | Organization | **Closed** (chat docs updated + notice) |
| P2.1 | 2 | Refresh storage in the client | Technical/security | Open |
| P2.2 | 2 | CSRF protection | Security | Open |
| P2.3 | 2 | Refresh lifetime and absolute expiration | Technical/business | Open |
| P2.4 | 2 | Grace period on reuse | Technical | Open |
| P2.5 | 2 | Events that write `min_iat` | Technical/business | Open |
| P2.6 | 2 | Redis infrastructure | Operation | Open |
| P2.7 | 2 | Lockout due to failed attempts | Security/business | Open |
| P3.1 | 3 | Fail-open / fail-closed with Redis down | **Business** | Recommended **fail-open** + short TTL (aligned D-07); confirm |
| P3.2 | 3 | SCG variant (WebFlux / WebMVC) | Technical | **Closed: WebFlux** (already in use) |
| P3.3 | 3 | Public routes | Technical/business | Open |
| P3.4 | 3 | Role-per-route matrix | Technical | Open |
| P3.5 | 3 | Error code catalog | Technical | Open |
| P3.6 | 3 | CORS origins | Technical | Open |
| P3.7 | 3 | Rate limiting system (reuse vs SCG; move ceiling to the gateway) | Technical/security | **Closed:** reuse the project's `RedisRateLimiter`; global ceiling to the gateway; `@RateLimit` stays in the services |
| P3.8 | 3 | Network exposure of the services | Operation/security | Open |
| P4.1 | 4 | `min_iat` in the services | Technical | **Closed: No** (only the gateway) |
| P4.2 | 4 | Role rules in the services | Technical/security | **Closed: No** (role only at the gateway; services only domain; mTLS P5.6 compensates) |
| P4.3 | 4 | Inventory of domain rules | Technical | Open |
| P5.1 | 5 | Inventory of service-to-service calls | Technical | Open |
| P5.2 | 5 | Service token format | Technical | Open |
| P5.3 | 5 | Service client authentication | Security | Open |
| P5.4 | 5 | Path of the internal calls | Technical | Open |
| P5.5 | 5 | Asynchronous messaging | Technical | Open |
| P5.6 | 5 | Internal mTLS gateway↔services (compensates the role removal in services) | Security/infra | Open (later hardening) |
| P6.1 | 6 | Audit storage | Operation | Open |
| P6.2 | 6 | Metrics and alerts | Operation | Open |
| P6.3 | 6 | Frontend owner and date | Organization | Open |
| P7.1 | 7 | Date and window of the cut | **Business** | Open |
| P7.2 | 7 | Communication to users | **Business** | Open |
| P7.3 | 7 | Rollback plan | Operation | Open |
| P7.4 | 7 | Go/no-go criteria | Operation | Open |
| P7.5 | 7 | Production keys | Operation | Open |
| P8.1 | 8 | Domain effects of the ban | **Business** | Open |
| P8.2 | 8 | Orchestration of `acquireRole` | Technical/business | Open |
| P8.3 | 8 | Messaging broker | Technical | Open |
| P8.4 | 8 | Event schemas | Technical | Open |
| P8.5 | 8 | Content of the users replica | Technical | Open |
| P8.6 | 8 | Data migration | Technical/operation | Open |
| P8.7 | 8 | Account deletion (Law 1581) | **Business/legal** | Open |
| P8.8 | 8 | Own issuer vs. Keycloak | Technical | Open |
