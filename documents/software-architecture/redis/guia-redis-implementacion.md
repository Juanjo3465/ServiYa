# Redis implementation guide: distributed locks, rate limiting, and cache

> **Project:** distributed system, mostly Java/Spring Boot, with the possibility of services in other languages.
> **Redis uses:** (1) distributed locks, (2) rate limiting, (3) cache (later phase).
> **Deployment:** Docker containers; in the future an own server or cloud (self-managed or managed service).

---

## 0. How to use this document (read first, AI too)

This document is the **source of truth** for implementing Redis in the project. It is intended to be used with an AI assistant phase by phase.

### Rules for the AI assistant

1. **Implement one phase at a time.** Do not get ahead on work from later phases, except what is marked as *"Prepare now for the future"*.
2. **Respect decisions whose state is `DECIDED`.** If a decision is `PENDING`, **ask before implementing** anything that depends on it; do not make the choice on your own.
3. **Respect all the conventions in section 3** (keys, users, configuration, scripts, metrics). If something does not fit, propose a change to the convention instead of skipping it.
4. **Never:**
   - put real passwords, tokens, or hashes in the code, in `application.yml`, or in the image;
   - expose the Redis port outside the internal Docker network;
   - use `KEYS`, `SELECT`, `FLUSHALL`/`FLUSHDB` in the application code;
   - use Java's native serialization (`JdkSerializationRedisSerializer`);
   - create keys without a TTL (except the exceptions documented in the key catalog);
   - use the `latest` tag on images;
   - log lock tokens, passwords, or cached values containing personal data.
5. **Each phase ends** when all its *acceptance criteria* are met and the documents indicated in *"Document"* are updated.
6. At the end of each phase, **summarize what was done, what decisions were applied, and what remains pending.**

### Suggested prompt for each phase

```
Read documents/software-architecture/redis/guia-redis-implementacion.md in full.
Implement only Phase N.
Before writing code, list the decisions in section 2 that this phase depends on
and their state. If any is PENDING, ask me before continuing.
When done, verify each acceptance criterion for the phase and tell me which ones are met.
```

---

## 1. Architecture overview

```
                    ┌─────────────────────── serviya-redis-net (internal) ─────────────────────────┐
                    │                                                                               │
 Internet ──► api-gateway (rate limit, min_iat) ──► redis-coord   (locks, rate limit, min_iat)     │
                    │                               noeviction · AOF+RDB · redis-exporter (:9121)  │
                    │                                                                               │
              serviya monolith (locks, rate limit, min_iat, cache) ──► redis-cache (Phase 6)       │
                    │                                                   allkeys-lfu · no persist   │
                    │                                                   redis-cache-exporter       │
              notifications-service (degraded PING probe) ──► redis-coord                          │
              chat-service (ws tickets, chat rate limit)  ──► redis-coord (`chat:*`)               │
                    └───────────────────────────────────────────────────────────────────────────────┘
```

**Guiding principles:**

- **Two instances separated by purpose**, because the memory eviction policy is global per instance: locks must never be evicted; the cache must be able to be evicted.
- **Redis is auxiliary infrastructure:** the final correctness guarantee lives in the main database. Redis locks prevent duplicated work; they are not the only defense against inconsistencies.
- **Design today as if it were Redis Cluster tomorrow**, even if you start with a single node.
- **Interoperable across languages:** the algorithms shared by several services (locks, rate limit) are defined as versioned Lua scripts, not as internal details of a Java library.
- **Everything is external configuration:** moving from local Docker to an own server or to the cloud should only require changing environment variables.

---

## 2. Decision log

Each decision must be documented as an ADR (*Architecture Decision Record*) in `documents/software-architecture/redis/decisiones/` using the template in Annex A.

**States:** `DECIDED` (apply), `PENDING` (the team must decide; the AI must ask), `RECOMMENDED` (default proposal if the team does not indicate otherwise).

| ID | Decision | Recommendation | State | Phase |
|---|---|---|---|---|
| D-01 | Separate `redis-coord` (locks + rate limit) and `redis-cache` | Yes, two instances from the design | DECIDED | 1 |
| D-02 | Engine and version | **Redis** (FOSS AGPLv3 since v8), **8.2-alpine** line; pin the exact patched patch when implementing | **DECIDED (`redis:8.2.10-alpine`)** — pinned in compose & Testcontainers (BK-15, 2026-12-14) | 1 / 5 ✅ |
| D-03 | Java client | Lettuce (default in Spring Data Redis), no pool unless blocking commands or `MULTI` | RECOMMENDED | 1 |
| D-04 | Lock mechanism | **Option A:** Redisson (Java only, watchdog included). **Option B:** custom protocol (`SET NX PX` + Lua) implemented in each language. Recommended **B** if any resource can be locked from several languages; A if every lock will be Java only | **DECIDED: Option B (custom protocol)** — 2026-10-10. ShedLock discarded (see §2.1) | 2 |
| D-05 | Correctness guarantee on critical resources | Fencing token (`INCR`) and/or optimistic locking (`version`) in the main database | RECOMMENDED | 2 |
| D-06 | Rate limit algorithm | Token bucket with a shared Lua script (interoperable). Bucket4j only if rate limiting will be exclusively Java | **DECIDED: two Lua algorithms** — 2026-10-11. Token bucket for the global ceiling; **sliding window** (ZSET) for auth/costly endpoints (the token bucket's dripping is not suitable for "N per window"). Bucket4j removed | 3 ✅ |
| D-07 | Behavior if Redis fails (rate limit) | Configurable **per policy**: `OPEN` by default, `CLOSED` for sensitive endpoints (login, payments, paid providers) | **DECIDED: mixed** — 2026-10-11. login `OPEN` (access availability); register/reset/costly `CLOSED`. Compensation 1a: if Redis goes down, external notifications are deferred (see protocolo-rate-limit.md) | 3 ✅ |
| D-08 | Behavior if Redis fails (lock) | Do not run the critical section; return an error/retry. Never continue without a lock unless explicitly decided per case | RECOMMENDED | 2 |
| D-09 | Subject identification in rate limit | API key / authenticated user; IP only for anonymous endpoints, trusting `X-Forwarded-For` only from known proxies | **DECIDED** — 2026-10-11. `user` if authenticated, `ip` if anonymous, `email` only in password-reset (login without email → avoids lockout DoS). IP via `forward-headers-strategy=native` (trusted proxy), not manual XFF parsing | 3 ✅ |
| D-10 | Serialization format | JSON (Jackson) with explicit DTOs, without `@class` type metadata in data shared between languages | DECIDED | 6 |
| D-11 | `redis-coord` persistence | AOF `everysec` + periodic RDB | RECOMMENDED | 1 / 7 |
| D-12 | `redis-cache` persistence | None | DECIDED | 6 |
| D-13 | Eviction policy | `noeviction` in coord; `allkeys-lfu` (or `allkeys-lru`) in cache | DECIDED | 1 / 6 |
| D-14 | Secret management | Local: non-versioned `.env` file. Production: secret manager (Vault / AWS Secrets Manager / Azure Key Vault / GCP Secret Manager) | **DECIDED (local: non-versioned `.env`)** · PENDING (prod manager) — 2026-10-10 | 1 / 7 |
| D-15 | TLS | Optional on a single-host Docker network; **mandatory** between hosts or in the cloud | DECIDED | 7 |
| D-16 | High availability strategy | Stage 1: single node + backups. Stage 2: replica + Sentinel. Stage 3: Cluster or managed service | PENDING (define target SLA) | 8 |
| D-17 | Future deployment target | Own server vs managed service (ElastiCache/MemoryDB, Azure Managed Redis, Memorystore, Redis Cloud) | PENDING | 8 |
| D-18 | Observability stack | Actuator + Micrometer + Prometheus + Grafana + `redis_exporter` | **DECIDED** — integrated with existing Prometheus/Grafana stack (2026-12-14) | 5 ✅ |

### 2.1 Adoption in ServiYa — decisions and deferrals (Phase 0, 2026-10-10)

> **Context:** this Redis substrate is adopted to resolve **debt #1** of the canonical document
> `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` (distributed lock for the `@Scheduled`, which blocks deployment
> on ≥2 instances) and, in phases, debts **#6 / M13** (distributed rate limiting) and **M34** (cache).

**Chosen scope: Path B (minimal slice).** Only what is needed to lock the 6 schedulers is brought up,
respecting the conventions of §3 but without deploying yet what is not used:

- Phase 0 (only what blocks) + Phase 1 **reduced to `redis-coord`** + Phase 2 (`DistributedLock`) for
  the schedulers. `redis-cache` is **not** brought up until Phase 6 (today it would be idle), but the
  configuration contract for both instances (§3.3) **is** maintained from the start.
- Schedulers to protect: `requests` ×4 (`RequestMaintenanceScheduler`), notification retry
  (`NotificationRetryScheduler`), and reset-token cleanup (`PasswordResetCleanupScheduler`).

**Closed decisions (2026-10-10):**

- **D-04 = Option B (custom `SET NX PX` + Lua protocol).** A single coherent, interoperable, and reusable
  locking system. **ShedLock discarded**: it uses its own opaque key scheme, does not go
  through the `DistributedLock` interface, does not use the Lua scripts or the `lock:{...}` convention / ACL `~lock:*`
  → it would be a foreign body and a second lock system in parallel.
- **Fencing token: NOT used in the schedulers.** Maintenance tasks are idempotent and batch
  (there is no per-entity protected write to version), so mutual exclusion is enough. The `LockHandle` API
  **exposes** `fencingToken()` anyway (D-05), for when a critical section is protected
  per entity (e.g. the PENDING proposal race, debt **B8/#5** of ESTADO).
- **D-02 = Redis engine** (FOSS AGPLv3 since v8), **8.2-alpine** line. The **exact patch** is left
  PENDING: pin it when implementing after verifying the latest patched version.
- **D-14 = local non-versioned `.env`** (already the repo convention). The **production secret
  manager** is left PENDING (Phase 7).

**Version compatibility (current stack: Spring Boot 3.5.5 / Java 21):**

- `spring-boot-starter-data-redis` → **managed by the parent 3.5.5** (no version declared). It brings
  **Lettuce 6.5.x**, compatible with Java 21 and Redis 8.2 (RESP2/RESP3).
- For Path B, Redisson or another client is **not** needed: `StringRedisTemplate` +
  `DefaultRedisScript` are used to load the `.lua` files from `redis-scripts/`.
- Redis server: **`redis:8.2-alpine`** image; exact patch to be pinned when implementing (D-02).

**Deferrals (do later — tracker).** _Everything postponed stays here so it can be picked up again._

| Deferred | To which phase | Note |
|---|---|---|
| ~~`redis-cache` instance (container)~~ | ✅ Phase 6 (2026-12-14) | **DONE.** `redis-cache` (`allkeys-lfu`, no persistence, `tmpfs /data`) + `cache.conf` + `users.cache.acl.tpl` + `redis-cache-exporter` |
| ~~Distributed rate limiting (debt #6 / M13)~~ | ✅ Phase 3 (2026-10-11) | **DONE.** `RateLimiter` on `redis-coord` (2 Lua algorithms); Bucket4j removed; `@RateLimit` annotated on all target policies (incl. `search`, `report-create`, `account-security` in `4c9ce35`) |
| ~~Resilience (timeouts, circuit breaker, failure modes)~~ | ✅ Phase 4 (2026-10-11) | **DONE.** Resilience4j `redis-coord` breaker + differentiated timeouts (`300ms` hot / `2s` lock) |
| ~~Observability (Micrometer/Prometheus/Grafana/`redis_exporter`)~~ | ✅ Phase 5 (2026-12-14) | **DONE (D-18 / ADR-005).** `redis-exporter` + `redis-cache-exporter` (`monitor` ACL) + Prometheus scrape + 9 Redis alert rules (`serviya-redis`) + Grafana dashboard (`serviya-redis.json`) + `redis.lock.held`/`acquire` timers |
| ~~Cache (M34) + JSON serialization~~ | ✅ Phase 6 (2026-12-14) | **DONE (D-10 / D-12 / D-13).** `RedisCacheConfig` + typed JSON (no `@class`) + ±10 % TTL jitter + `SCAN` + `GracefulCacheErrorHandler` + `platform-stats`/`categories` caches (future caches plug in via `CacheSpec`) |
| TLS, prod secret manager, backups, host tuning, runbooks | Phase 7 | D-14 / D-15 |
| ~~Actuator on a separate management port (not published to the host)~~ | ✅ Phase 5 (2026-10-11) | **DONE.** Served on internal `management.server.port=9090` (not published in compose); health group `redis` uses `show-details: when_authorized` |
| High availability (Sentinel/Cluster/managed) | Phase 8 | D-16 / D-17 |
| Multi-language interoperability (clients + contract tests) | Phase 9 | — |
| Use fencing (`fence:` + `version`/`last_fencing_token` column) in a protected table | When protecting a per-entity critical section | D-05; e.g. debt **B8**. The API already exists since Phase 2 (`tryAcquireFenced` + `lock_acquire_fenced.lua`); the first real use is missing |
| Expanded multi-instance concurrency test suite + lock observability | Phase 5 | The slice (Phase 2) already includes the basic mutual-exclusion test with Testcontainers (§3.7 of ESTADO) |

---

## 3. Standards and conventions (mandatory)

### 3.1 Key convention

**General rules:**

- Separator: `:`. Compound words in `kebab-case`. Everything lowercase.
- **Hash tag `{...}`** over the main entity, so that related keys fall into the same Cluster slot and can be used together in a Lua script.
- No spaces, no personal data in clear (emails, documents). If the subject is personal data or an IP, use a hash (e.g. truncated SHA-256).
- Recommended maximum length: 200 characters.
- **Every key has a TTL**, except the exceptions listed in the catalog.
- `SELECT` is not used: everything lives in database 0 (Cluster requirement).
- No environment prefix is added: each environment (local, dev, staging, prod) has **its own instances**.

**Grammar by type:**

| Use | Format | Example | TTL |
|---|---|---|---|
| Lock | `lock:{<recurso>:<id>}` | `lock:{pedido:123}` | Mandatory (see Phase 2) |
| Fencing counter | `fence:{<recurso>:<id>}` | `fence:{pedido:123}` | **No TTL** (must be monotonic). Documented exception |
| Rate limit | `rl:v<N>:{<subject-type>:<id>}:<policy>` | `rl:v1:{apikey:ab12}:api-default` | Computed by the script |
| Cache | `cache:<service>:v<N>:<cache-name>::<key>` | `cache:pedidos:v1:productos::42` | Mandatory, with jitter |

- The version number `v<N>` is incremented when the **format** of the stored value changes. Old keys die on their own through TTL.
- The `<cache-name>::<key>` format matches the one generated by Spring Cache when configuring `prefixCacheNameWith("cache:<service>:v1:")`.

**Key catalog:** every new key is registered in `documents/software-architecture/redis/catalogo-claves.md` (template in Annex B) **before** being used in code.

### 3.2 User convention (ACL)

| User | What for | Key pattern | Permissions |
|---|---|---|---|
| `default` | — | — | **Disabled** (`off`) |
| `admin` | Human emergency operation | `~*` | `+@all`. Only from the administration/bastion network. Audited use |
| `svc-<service>-coord` | One user per service that uses locks/rate limit | `~lock:*` `~fence:*` `~rl:*` | Read/write, scripting, connection; `-@dangerous` |
| `svc-<service>-cache` | One user per service that uses cache | `~cache:<service>:*` | Read/write, `SCAN`, connection; `-@dangerous` |
| `monitor` | `redis_exporter` / monitoring | `~*` | Read-only plus `INFO`, `SLOWLOG`, `LATENCY`, `CLIENT LIST`, `CONFIG GET` |
| `healthcheck` | Container healthcheck | — | `PING` only |

**Rules:**

- **One user per service and per instance**, never a shared user. It allows isolating permissions, auditing with `CLIENT LIST`, and revoking a service without affecting others.
- Passwords are different **per user and per environment**, at least 32 random characters.
- The ACL file stores **SHA-256 hashes** (`#<hash>`), never the password in clear.
- The real ACL file is **not versioned**; a **template** (`users.acl.tpl`) is versioned and generated at deployment (Annex D).
- Each service connects with `client-name = <service-name>` to identify it in `CLIENT LIST`.
- During the tests of each phase, review `ACL LOG` to detect denied commands and trim permissions to the minimum necessary.
- **Rotation:** ACLs allow two active passwords at a time for the same user. Procedure: add the new one → deploy services with the new one → remove the old one (see runbook in Phase 7).

### 3.3 Configuration convention

**Application properties** (two independent connections, one per instance):

```yaml
app:
  redis:
    coord:
      mode: ${REDIS_COORD_MODE:standalone}        # standalone | sentinel | cluster
      host: ${REDIS_COORD_HOST}
      port: ${REDIS_COORD_PORT:6379}
      nodes: ${REDIS_COORD_NODES:}                 # host:port,host:port (sentinel/cluster)
      sentinel-master: ${REDIS_COORD_SENTINEL_MASTER:}
      username: ${REDIS_COORD_USER}
      password: ${REDIS_COORD_PASSWORD}
      ssl: ${REDIS_COORD_SSL:false}
      timeout: ${REDIS_COORD_TIMEOUT:2s}
      connect-timeout: ${REDIS_COORD_CONNECT_TIMEOUT:2s}
    cache:
      mode: ${REDIS_CACHE_MODE:standalone}
      host: ${REDIS_CACHE_HOST}
      port: ${REDIS_CACHE_PORT:6379}
      nodes: ${REDIS_CACHE_NODES:}
      sentinel-master: ${REDIS_CACHE_SENTINEL_MASTER:}
      username: ${REDIS_CACHE_USER}
      password: ${REDIS_CACHE_PASSWORD}
      ssl: ${REDIS_CACHE_SSL:false}
      timeout: ${REDIS_CACHE_TIMEOUT:300ms}
      connect-timeout: ${REDIS_CACHE_CONNECT_TIMEOUT:2s}
      key-version: ${REDIS_CACHE_KEY_VERSION:v1}
```

**Rules:**

- Environment variables follow the `REDIS_<INSTANCE>_<PROPERTY>` pattern.
- The `mode` field exists **from Phase 1** even though only `standalone` is implemented; the other options are implemented in Phase 8 without changing the configuration contract.
- Spring Boot autoconfigures a single connection (`spring.data.redis.*`). Since there are two instances, **two custom `LettuceConnectionFactory`** beans are created (one marked `@Primary`, the coord one) from `app.redis.*`. When they are defined, Spring's autoconfiguration disables itself and Actuator creates a health check for each factory.
- The `redis.conf` files and the ACL template live in the repository (`infra/redis/`), with code review like any other change.

### 3.4 Lua script convention

- They live in `redis-scripts/` at the repository root: **a single origin** for all languages.
- Name: `<domain>_<action>.lua` (e.g. `lock_release.lua`).
- Each script starts with a mandatory header:
  ```lua
  -- name: lock_release
  -- version: 1
  -- keys: KEYS[1] = lock:{recurso:id}
  -- args: ARGV[1] = owner token
  -- returns: 1 if released, 0 if the lock did not belong to the token
  -- cluster-safe: yes (single key)
  ```
- All the keys a script touches are passed in `KEYS` (never built inside the script) and share a hash tag.
- An incompatible behavior change creates a new script (`version` + 1) or a new key prefix; one in use by other languages is never modified in place.
- They are executed with `EVALSHA` (loaded with `SCRIPT LOAD`, with retry on `NOSCRIPT`). In Spring: `DefaultRedisScript`, which already handles this.
- Each script has **contract tests** (Phase 5/9) that run against a real Redis.

### 3.5 Metrics and logs convention

| Metric | Type | Tags |
|---|---|---|
| `redis.lock.acquire` | Timer (`redis_lock_acquire_seconds_*`) | `resource` (type only, IDs stripped), `result` = `acquired` / `busy` / `error` |
| `redis.lock.held` | Timer (`redis_lock_held_seconds_*`) | `resource` (type only) |
| `redis.lock.renew` | Counter (`redis_lock_renew_total`) | `resource`, `result` = `ok` / `lost` / `error` |
| `redis.lock.release` | Counter (`redis_lock_release_total`) | `resource`, `result` = `released` / `lost` / `error` |
| `ratelimit.decision` (monolith) | Counter (`ratelimit_decision_total`) | `policy`, `result` = `allowed` / `rejected` / `error_open` / `error_closed` |
| `gateway.ratelimit.decision` (gateway) | Counter (`gateway_ratelimit_decision_total`) | `policy`, `result` = `allowed` / `rejected` / `error_open` / `error_closed` |
| `resilience4j.circuitbreaker.state` | Gauge | `name="redis-coord"`, `state` (`closed`/`open`/`half_open`) — monolith & gateway |
| Cache | Spring Cache metrics (`cache.gets`, `cache.puts`...) | `cache`, `result` = `hit` / `miss` |

- The `resource` tag is the **type** of resource (`pedido`), never the ID (avoids infinite cardinality).
- Logs: `WARN` level when a lock is lost or Redis fails; never log tokens, passwords, or cached values.

### 3.6 Interface convention in the code

Business code **never** uses `RedisTemplate`, Lettuce, or Redisson directly. It uses these abstractions (implemented in `shared/lock` and `shared/ratelimit`):

```java
public interface DistributedLock {
    /** Non-blocking acquire without fencing (used by idempotent @Scheduled tasks). */
    Optional<LockHandle> tryAcquire(String resource, Duration ttl);

    /** Non-blocking acquire with monotonic fencing token (for per-entity critical sections). */
    Optional<LockHandle> tryAcquireFenced(String resource, Duration ttl);
}

public interface LockHandle extends AutoCloseable {
    String resource();
    String token();
    OptionalLong fencingToken();  // present when acquired via tryAcquireFenced
    boolean renew(Duration ttl);  // false if the lock is no longer ours
    @Override void close();       // safely releases (compare-and-delete) and stops held timer
}

public interface RateLimiter {
    RateLimitDecision tryConsume(String policy, String subjectType, String subjectId, int tokens);
    default RateLimitDecision tryConsume(String policy, String subjectType, String subjectId) {
        return tryConsume(policy, subjectType, subjectId, 1);
    }
}

public record RateLimitDecision(boolean allowed, long remaining, Duration retryAfter) {}
```

This way you can change library (Redisson ↔ custom protocol, Redis ↔ Valkey ↔ managed service) without touching the business logic.

---

## 4. Repository structure

> **Note for this repo:** the paths in this guide are relative to the ServiYa repository root (project convention). The real structure is the one below.

```
infra/redis/
  docker-compose.redis.yml       # ✅ Phase 1/5/6 (redis-coord, redis-exporter, redis-cache, redis-cache-exporter)
  conf/
    coord.conf                   # ✅ Phase 1
    cache.conf                   # ✅ Phase 6
  acl/
    users.coord.acl.tpl          # ✅ Phase 1 (versioned template)
    users.cache.acl.tpl          # ✅ Phase 6 (versioned template)
    render-acl.sh                # ✅ generates users.*.acl from secrets (do not version the result)
  .env.example                   # variable names, without real values  ✅ Phase 0
  README.md                      # ✅ Phase 0 (updated in Phase 6)
redis-scripts/                   # spec/README; the canonical .lua files live in the backend classpath (see below)
  README.md                      # ✅ Phase 0 (updated in Phase 2: actual location of the scripts)
backend/serviya/src/main/resources/redis-scripts/   # REAL location (Docker build context + classpath)
  lock_acquire.lua               # ✅ Phase 2 (without fencing)
  lock_acquire_fenced.lua        # ✅ Phase 2 (with fencing, for B8)
  lock_release.lua               # ✅ Phase 2
  lock_renew.lua                 # ✅ Phase 2
  ratelimit_token_bucket.lua     # ✅ Phase 3 (global ceiling)
  ratelimit_sliding_window.lua   # ✅ Phase 3 (auth/costly, ZSET)
backend/serviya/src/main/java/.../shared/lock/       # ✅ Phase 2: DistributedLock, LockHandle, RedisDistributedLock
backend/serviya/src/main/java/.../shared/ratelimit/  # ✅ Phase 3: RateLimiter, RedisRateLimiter, @RateLimit, filters/interceptor
backend/serviya/src/main/java/.../shared/cache/      # ✅ Phase 6: CacheSpec, RedisCacheConfig, GracefulCacheErrorHandler
backend/api-gateway/src/main/java/.../ratelimit/     # ✅ Edge rate limiting (ReactiveRedisRateLimiter + shared Lua)
documents/microservicios/observability/              # ✅ Consolidated observability stack (Phase 5 + auth Phase 6)
  prometheus.yml                 # scrapes monolith/gateway/notif/chat (:9090) + redis-coord/redis-cache (:9121)
  prometheus-alerts.yml          # alert groups: serviya-auth-edge (7) + serviya-redis (8)
  grafana-datasource.yml         # Prometheus datasource provisioning
  grafana-dashboards.yml         # Grafana dashboard provisioning
  dashboards/serviya-redis.json  # Redis Coord dashboard (Phase 5)
documents/software-architecture/redis/
  guia-redis-implementacion.md   # this document
  catalogo-claves.md             # ✅ Phase 0..6
  servicios-y-usuarios.md        # ✅ Phase 0 (services + ACL users)
  protocolo-lock.md              # ✅ Phase 2
  protocolo-rate-limit.md        # ✅ Phase 3
  decisiones/                    # ✅ Phase 0/5 (ADR-001..005)
    ADR-001-instancias-separadas.md
    ADR-002-motor-y-version.md
    ADR-003-mecanismo-de-lock.md
    ADR-004-gestion-de-secretos.md
    ADR-005-stack-observabilidad.md
  runbooks/                      # Phase 7 (README.md already created)
    redis-caido.md
    memoria-llena.md
    rotar-credenciales.md
    restaurar-backup.md
    actualizar-version.md
```

Add to `.gitignore`: `infra/redis/acl/users.acl`, `infra/redis/.env`, `*.rdb`, `*.aof`.

---

## 5. Implementation phases

Maturity summary:

| Phase | Name | Result |
|---|---|---|
| 0 | Foundations and decisions | Decisions made, structure and base documents |
| 1 | Minimal secure local environment | Redis in Docker with ACL, Spring app connected to two instances |
| 2 | Distributed lock | Safe lock with token, TTL, renewal, and fencing |
| 3 | Rate limiting | Atomic token bucket, configurable policies, 429 |
| 4 | Application resilience | Timeouts, circuit breaker, tested failure modes |
| 5 | Tests and observability | Testcontainers, concurrency tests, metrics and dashboards |
| 6 | Cache | Spring Cache on `redis-cache` with JSON, TTL, and mitigations |
| 7 | Production hardening | TLS, secrets, backups, host tuning, runbooks |
| 8 | High availability and scaling | Sentinel, Cluster, or managed service |
| 9 | Multi-language interoperability | Clients in other languages with contract tests |

> Phases 2 and 3 are independent of each other; the order can be reversed.

---

### Phase 0 — Foundations and decisions

**Objective:** the team and the AI have the same framework before writing code.

**Tasks:**
1. Create the folder structure from section 4.
2. Review the decision table (section 2) and close at least D-02, D-04, and D-14. Create an ADR for each closed decision.
3. Create an empty `catalogo-claves.md` (Annex B) with the rules from section 3.1.
4. Create `.env.example` with all the variable names from section 3.3 and the ACL users.
5. List the initial services that will use Redis to define their ACL users.

**Acceptance criteria:**
- [ ] Folder structure created.
- [ ] D-02, D-04, and D-14 in `DECIDED` state with their ADR.
- [ ] Key catalog and `.env.example` created.
- [ ] `.gitignore` updated.

**Document:** ADRs, key catalog (empty), list of services and their users.

---

### Phase 1 — Minimal secure local environment

**Objective:** the two instances running in Docker, with ACL from day one, and the Spring Boot application connecting to both.

> Basic security (ACL, internal network, no exposed ports) is implemented from here because it costs little and prevents the application from being built on insecure assumptions (for example, using the `default` user or dangerous commands).

**Tasks:**

1. **Redis configuration** (see Annex C): `coord.conf` and `cache.conf`.
2. **ACL template** and generation script (Annex D).
3. **Docker Compose** (Annex E):
   - Internal `backend` network; **no `ports:`** on the Redis services.
   - Persistent volume only for `redis-coord`.
   - Healthcheck with the `healthcheck` user.
   - Container memory limit; `maxmemory` ≈ 60–75 % of that limit.
   - Image with a fixed version (D-02).
   - `read_only: true` and `no-new-privileges`.
4. **Spring Boot application:**
   - `app.redis.coord.*` and `app.redis.cache.*` properties (section 3.3).
   - `@ConfigurationProperties` class + configuration that creates two `LettuceConnectionFactory` (coord `@Primary`) only with `mode=standalone`; if `mode` is another value, fail at startup with a clear message ("mode not implemented yet").
   - Two `StringRedisTemplate` (or `RedisTemplate` with text/JSON serializers), named `coordRedisTemplate` and `cacheRedisTemplate`.
   - `client-name` = `spring.application.name`.
   - Actuator with health for both instances.
5. For local development access with `redis-cli`, use `docker compose exec redis-coord redis-cli --user admin`, without publishing ports.

**Prepare now for the future:**
- `mode` field in the configuration (standalone/sentinel/cluster).
- `ssl` flag in the configuration, even if it is `false`.
- Per-service users from the start.

**Acceptance criteria:**
- [ ] `docker compose up` brings up both instances in `healthy` state.
- [ ] Connecting with the `default` user fails.
- [ ] The service user cannot execute `FLUSHALL`, `KEYS`, `CONFIG SET` (verified and visible in `ACL LOG`).
- [ ] The coord user cannot write `cache:*` keys and vice versa.
- [ ] Redis is not accessible from the host or from outside the `backend` network.
- [ ] `/actuator/health` shows both connections `UP`.
- [ ] No real passwords in the repository.

**Document:** version/engine ADR, complete `.env.example`, README on how to bring up the local environment.

---

### Phase 2 — Distributed lock

**Objective:** implement `DistributedLock` according to the common protocol and use it in a first real case.

**Depends on:** D-04 (mechanism), D-05 (fencing), D-08 (failure).

#### Lock protocol (document in `protocolo-lock.md`)

1. **Acquire:** generate a unique token (UUID v4) per acquisition. Execute `lock_acquire.lua` with `KEYS = [lock:{r:id}, fence:{r:id}]`. If it returns a number > 0, that is the **fencing token**; if it returns 0, the lock is busy.
2. **Wait:** if busy and there is wait time, retry with exponential backoff with jitter (e.g. 50 ms → 100 → 200, max 500 ms) until `wait` is exhausted.
3. **Renew:** if the critical section can exceed the TTL, renew every `TTL/3` with `lock_renew.lua`. If the renewal returns 0, the lock **was lost**: abort the operation as soon as possible and log `WARN`.
4. **Release:** always in `finally`/`close()` with `lock_release.lua` (compare-and-delete).
5. **Use the fencing token:** on critical resources, the database write includes the token and is rejected if it is lower than the last applied one (or use optimistic locking with a `version` column).

**Recommended TTL:** at least 2–3 times the p99 duration of the critical section, with renewal if there is high variability. Short wait time (`wait`): a few seconds at most.

#### Scripts

```lua
-- name: lock_acquire
-- version: 1
-- keys: KEYS[1] = lock:{recurso:id}, KEYS[2] = fence:{recurso:id}
-- args: ARGV[1] = token, ARGV[2] = ttl in milliseconds
-- returns: fencing token (>0) if acquired, 0 if busy
-- cluster-safe: yes (both keys share a hash tag)
if redis.call("SET", KEYS[1], ARGV[1], "NX", "PX", ARGV[2]) then
  return redis.call("INCR", KEYS[2])
end
return 0
```

```lua
-- name: lock_release
-- version: 1
-- keys: KEYS[1] = lock:{recurso:id}
-- args: ARGV[1] = token
-- returns: 1 if released, 0 if the lock did not belong to the token
-- cluster-safe: yes
if redis.call("GET", KEYS[1]) == ARGV[1] then
  return redis.call("DEL", KEYS[1])
end
return 0
```

```lua
-- name: lock_renew
-- version: 1
-- keys: KEYS[1] = lock:{recurso:id}
-- args: ARGV[1] = token, ARGV[2] = new ttl in milliseconds
-- returns: 1 if renewed, 0 if the lock no longer belongs to the token
-- cluster-safe: yes
if redis.call("GET", KEYS[1]) == ARGV[1] then
  return redis.call("PEXPIRE", KEYS[1], ARGV[2])
end
return 0
```

#### Implementation according to D-04

- **Option B (custom protocol, recommended if there is multi-language support):** implement `DistributedLock` with `coordRedisTemplate` + `DefaultRedisScript` loading the `.lua` files from `redis-scripts/` (copy them to the classpath at build time). Renewal with a shared `ScheduledExecutorService`.
- **Option A (Redisson, Java only):** implement `DistributedLock` by wrapping `RLock` (`tryLock(wait, unit)` without `leaseTime` to enable the watchdog). The fencing token is obtained separately with `INCR fence:{...}` at acquisition. If Redisson is used, the ACL user also needs permission on Redisson's pub/sub channels (`&redisson_lock__channel:*`). **Warning:** Redisson locks are not interoperable with other languages.

#### Use for scheduled tasks

For a `@Scheduled` to run on a single node, evaluate **ShedLock** with its Redis provider, or wrap the job with `DistributedLock`. Record the choice in an ADR.

**Prepare now for the future:**
- Keys with a hash tag (cluster-safe).
- Fencing token available in the API even if the first use case does not need it.
- In the tables protected by a lock, add a `version` column (optimistic locking) or `last_fencing_token`.

**Acceptance criteria:**
- [ ] Concurrency test: N threads/instances competing for the same resource → only one runs the critical section at a time.
- [ ] A process cannot release someone else's lock.
- [ ] If the process dies, the lock expires only after the TTL.
- [ ] Renewal keeps the lock during long operations and detects loss.
- [ ] Fencing tokens are strictly increasing per resource.
- [ ] If Redis does not respond, the operation is not executed and the error is logged (D-08).
- [ ] Keys registered in the catalog; `protocolo-lock.md` written.

---

### Phase 3 — Rate limiting

**Objective:** implement `RateLimiter` with an atomic token bucket and configurable policies.

**Depends on:** D-06 (algorithm), D-07 (failure mode), D-09 (subject).

#### Configurable policies

```yaml
app:
  ratelimit:
    policies:
      api-default:
        capacity: 100            # maximum burst
        refill-per-second: 10    # sustained rate
        failure-mode: OPEN       # OPEN | CLOSED
      login:
        capacity: 5
        refill-per-second: 0.1   # 1 attempt every 10 s sustained
        failure-mode: CLOSED
```

#### Script

```lua
-- name: ratelimit_token_bucket
-- version: 1
-- keys: KEYS[1] = rl:v1:{subject-type:id}:policy
-- args: ARGV[1] = capacity, ARGV[2] = tokens refilled per second, ARGV[3] = requested tokens
-- returns: { allowed (1/0), remaining tokens (integer), retry_after in ms }
-- cluster-safe: yes (single key)
-- note: uses Redis's clock (TIME), not the clients'
local capacity  = tonumber(ARGV[1])
local rate      = tonumber(ARGV[2])
local requested = tonumber(ARGV[3])

local t   = redis.call("TIME")
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local data   = redis.call("HMGET", KEYS[1], "tokens", "ts")
local tokens = tonumber(data[1])
local ts     = tonumber(data[2])
if tokens == nil or ts == nil then
  tokens = capacity
  ts = now
end

local elapsed = math.max(0, now - ts)
tokens = math.min(capacity, tokens + (elapsed * rate / 1000))

local allowed = 0
local retry_after = 0
if tokens >= requested then
  tokens = tokens - requested
  allowed = 1
else
  retry_after = math.ceil((requested - tokens) * 1000 / rate)
end

redis.call("HSET", KEYS[1], "tokens", tostring(tokens), "ts", now)
-- TTL: time to refill the whole bucket x2; then the key deletes itself
redis.call("PEXPIRE", KEYS[1], math.ceil(capacity * 1000 / rate) * 2)

return { allowed, math.floor(tokens), retry_after }
```

#### HTTP integration

- Filter (`OncePerRequestFilter` or `HandlerInterceptor`) that resolves the endpoint policy and the subject (D-09).
- Rejected response: `429 Too Many Requests` + `Retry-After` (seconds) + optional `X-RateLimit-Remaining`.
- If identifying by IP behind a proxy: configure `server.forward-headers-strategy` and trust `X-Forwarded-For` only from known proxies.
- If Spring Cloud Gateway is used in the future, evaluate moving the rate limit to the gateway reusing the same script/convention.

**Prepare now for the future:**
- Version in the key (`rl:v1:`) to be able to change the algorithm without collisions.
- Policies in configuration, not in code, so they can be adjusted without redeploying if the configuration is externalized.

**Acceptance criteria:**
- [x] With `capacity=N`, the immediate N+1 request is rejected with 429 and the correct `Retry-After`. *(e2e: login 429 on the 11th; stats 429 on the 31st)*
- [x] Tokens are refilled according to the configured rate. *(token bucket test)*
- [x] Concurrent test: with N simultaneous requests, more than the capacity is never allowed. *(40-thread test → cap)*
- [x] With Redis down: `OPEN` policies let requests through and `CLOSED` ones reject (with the `error_open`/`error_closed` metric).
- [x] The key expires on its own after inactivity.
- [x] Keys in the catalog; `protocolo-rate-limit.md` written.
- [x] **Mixed per policy (D-07)** + compensation 1a: external notifications deferred if Redis goes down.
- [ ] *Deferred:* annotate `@RateLimit` on `search`/`report-create`/`account-security` (policies already defined); abuse analysis when draining the backlog (option b); stats cache (Phase 6); load test suite (Phase 5).

---

### Phase 4 — Application resilience

**Objective:** a problem in Redis degrades the service in a controlled way instead of taking it down.

**Tasks:**
1. Explicit timeouts on both clients (command and connection), according to section 3.3.
2. Circuit breaker (Resilience4j) around the `DistributedLock` and `RateLimiter` implementations; when it opens, apply the defined failure mode (D-07, D-08) without waiting for timeouts.
3. Verified Lettuce automatic reconnection (restart the Redis container with the app running).
4. Application startup: decide and document whether the app can start with Redis down (recommended: yes, with health `DOWN`/degraded, to avoid cascading failures).

**Acceptance criteria:**
- [x] With Redis stopped, the endpoints respond in < timeout + margin and according to the failure mode.
- [x] When Redis comes back, the app recovers without restarting.
- [x] Startup behavior documented.

**DONE (2026-10-11).** Resilience4j (`resilience4j-spring-boot3` 2.3.0). (1) **Differentiated** timeouts:
`coordHotRedisTemplate` with `hot-command-timeout=300ms` for rate limiting (hot path); the lock stays at
2s. (2) A `redis-coord` breaker instance **shared** by `RedisRateLimiter` and
`RedisDistributedLock` (wraps `redis.execute` with `executeSupplier`; when open → `CallNotPermittedException`
→ instantaneous D-07/D-08 failure mode). Config in `application.yaml` (`resilience4j.circuitbreaker.*`).
(3) Verified Lettuce reconnection (pause/unpause + container stop/start). (4) **The app starts with
`redis-coord` down** (lazy connection), degraded. `register-health-indicator=false` on purpose (open breaker =
degraded-but-OK; it must not remove the instance from the load balancer); its state is observed via a metric
in Phase 5. Verified e2e: Redis hung → ~650ms (2×300ms) for the first requests, breaker opens, the rest ~20ms;
on recovery, 429 applies again. Bucket4j removed from the `pom`.

---

### Phase 5 — Tests and observability

**Objective:** automated confidence and operational visibility.

**Tests:**
- Testcontainers with **the same image and version** as production, loading the same `coord.conf`/ACL (or test equivalents).
- Contract tests for each Lua script (inputs → expected outputs).
- Concurrency tests for locks and rate limit (several threads and, if possible, several app instances).
- Failure tests (stopped container, latency injected with optional Toxiproxy).

**Observability:**
- Application metrics according to section 3.5.
- `redis_exporter` (`monitor` user) + Prometheus + Grafana (D-18).
- Minimum alerts:

| Alert | Suggested condition |
|---|---|
| High memory | `used_memory / maxmemory` > 80 % |
| Evictions in coord | `evicted_keys` > 0 in `redis-coord` (must always be 0) |
| Rejected writes | OOM errors in coord |
| Latency | command p99 > defined threshold |
| Connections | `rejected_connections` > 0 or sharp jump in `connected_clients` |
| Instance down | health `DOWN` / exporter with no data |
| Lost locks | `redis.lock.renew{result=lost}` > 0 |

**Acceptance criteria:**
- [x] Tests run in CI. *(`.github/workflows/ci.yml` runs `mvn test` on `ubuntu-latest` with Docker/Testcontainers across all backend modules.)*
- [x] Dashboard with memory, ops/s, latency, clients, evictions, rate limit decisions, and locks. *(`documents/microservicios/observability/dashboards/serviya-redis.json`, auto-provisioned in Grafana.)*
- [x] Alerts configured and tested at least once. *(8 rules in group `serviya-redis` inside `documents/microservicios/observability/prometheus-alerts.yml`, validated with `promtool`, loaded in Prometheus alongside `RedisCoordBreakerOpen`, and verified live to `FIRING` state.)*

**DONE (2026-10-11 Slice A + 2026-12-14 full integration):**
- **Application-side metrics** exposed at `/actuator/prometheus` (`micrometer-registry-prometheus`) on a
  **separate management port (9090) NOT published to the host** (only reachable on the internal network; brings forward
  part of Phase 7): `ratelimit.decision{policy,result}` (and `gateway_ratelimit_decision_total` in gateway),
  `resilience4j.circuitbreaker.*`, `redis.lock.acquire{resource,result}`, `redis.lock.renew{resource,result}`,
  `redis.lock.release{resource,result}`, and **`redis.lock.held{resource}`** (`Timer` measuring lock hold duration).
- **External observability (D-18, integrated without duplication):**
  - `redis-exporter` (`oliver006/redis_exporter:v1.66.0-alpine`, `read_only: true`, no published ports) added to
    `infra/redis/docker-compose.redis.yml` using the least-privilege ACL user `monitor` (verified 0 denied commands in `ACL LOG`).
  - Existing Prometheus (`docker-compose.yml`, connected to `default` + `redis-net`) scrapes `redis-exporter:9121`
    via `documents/microservicios/observability/prometheus.yml` (`job=redis-coord`, `redis_up=1` verified live).
  - Existing alert file `documents/software-architecture/microservicios/observability/prometheus-alerts.yml` (mount path
    fixed in `docker-compose.yml`) extended with group `serviya-redis` (7 rules covering memory >80%, evictions >0,
    OOM errors, latency >50ms, rejected connections, instance down, and lost locks).
  - Grafana dashboard `documents/microservicios/observability/dashboards/serviya-redis.json` auto-provisioned alongside
    existing platform/auth/chat dashboards.
- **Tests:** Lua contract + concurrency + metrics covered (`RedisDistributedLockTest` 7 tests incl. `redis.lock.held`,
  `RedisRateLimiterTest` 8 tests incl. `ratelimit.decision` allowed/rejected/error_open/error_closed, plus gateway and
  chat Redis tests) on `redis:8.2-alpine` and executed in CI. *(Toxiproxy latency injection remains optional.)*

---

### Phase 6 — Cache

**Objective:** cache with Spring Cache on `redis-cache`, safe against format changes and failures.

**Depends on:** D-10, D-12, D-13.

**Tasks:**
1. Enable `redis-cache` (if not already) with `allkeys-lfu` and no persistence.
2. `RedisCacheManager` on the cache factory:
   - `prefixCacheNameWith("cache:<service>:v1:")`.
   - Default TTL + per-cache TTL; **jitter** of ±10 % (implement with a `TtlFunction` / `RedisCacheWriter.TtlFunction` depending on the Spring Data Redis version).
   - **Per-cache typed JSON serializer** (Jackson); do not use `JdkSerializationRedisSerializer` or `@class` metadata in caches read by other languages. Verify class names according to the version (Spring Boot 4 / Jackson 3 changes the serializers).
   - Jackson with `FAIL_ON_UNKNOWN_PROPERTIES = false`.
   - Bulk deletion strategy with `SCAN` (`BatchStrategies.scan(...)`), because the default one uses `KEYS`.
   - Statistics enabled (`enableStatistics()`) for metrics.
3. Cache **DTOs**, not JPA entities.
4. Error handling: implement a `CacheErrorHandler` that logs and continues (if Redis fails, the original source is queried).
5. Mitigations:
   - **Stampede:** for very hot keys, rebuild protected with `DistributedLock` (`lock:{cache-rebuild:<cache>:<key>}`); `@Cacheable(sync=true)` only protects within a single JVM.
   - **Penetration:** cache "not found" with a short TTL where applicable.
   - **Avalanche:** TTL jitter.
6. Invalidation: `@CacheEvict`/`@CachePut` on writes. If several services modify the same data, document the event-based invalidation strategy.

**Prepare now for the future:**
- Version in the prefix (`v1`) for format changes without migrations.
- Per-service cache ACL users (`~cache:<service>:*`).

**Acceptance criteria:**
- [x] Second read is served from cache (hit metric). *(Verified in `RedisCacheConfigTest` with `enableStatistics()` enabled.)*
- [x] Stopping `redis-cache` keeps the application working (slower). *(Verified via `GracefulCacheErrorHandler` in `RedisCacheConfigTest`: logs `WARN` and continues without throwing.)*
- [x] The values in Redis are readable JSON. *(Typed `Jackson2JsonRedisSerializer` without `@class`, `FAIL_ON_UNKNOWN_PROPERTIES = false`, verified against raw Redis string.)*
- [x] When changing `v1` → `v2`, there are no deserialization errors. *(Configurable `REDIS_CACHE_KEY_VERSION` / `app.redis.cache.key-version`; verified `v1`→`v2` isolation in `RedisCacheConfigTest`.)*
- [x] No cache key without a TTL. *(Mandatory `jitteredTtl` ±10 % via `TtlFunction`; verified TTL range in `RedisCacheConfigTest`.)*
- [x] Caches registered in the catalog with their TTL and invalidation. *(Registered `platform-stats` and `categories` in `catalogo-claves.md`.)*

**DONE (2026-12-14):**
- **Infra:** `infra/redis/conf/cache.conf` (`allkeys-lfu`, `save ""`, `appendonly no`, `maxmemory 350mb`),
  `infra/redis/acl/users.cache.acl.tpl` (`svc-serviya-cache` restricted to `~cache:serviya:*`, no `KEYS`),
  `redis-cache` (`read_only: true`, `tmpfs: ["/data", "/tmp"]`, no published ports) + `redis-cache-exporter`
  added to `infra/redis/docker-compose.redis.yml` and scraped by Prometheus (`job=redis-cache`).
- **Application:** `shared/cache/RedisCacheConfig` (`@EnableCaching`, `cacheRedisConnectionFactory`, `RedisCacheManager`
  with `BatchStrategies.scan(1000)`, ±10 % TTL jitter, typed JSON per `CacheSpec` bean, `GracefulCacheErrorHandler`,
  `PING`-based `redisCacheHealthIndicator` in health group `redis`). First caches wired: `platform-stats` (5m ± 10 %)
  and `categories` (30m ± 10 %, evicted on category creation). Modular design via `CacheSpec` passes ArchUnit (`ModuleBoundaryTest`).

---

### Phase 7 — Production hardening

**Objective:** meet the quality requirements for a first real deployment on an own server or cloud VM.

#### Security
- [ ] **TLS** (D-15) between hosts: `tls-port 6379`, `port 0`, certificates mounted as secrets; clients with `ssl=true` and CA validation.
- [ ] Secrets from the chosen manager (D-14); `users.acl` generated at deployment.
- [ ] Private network / security groups: only authorized services reach Redis; `admin` access only from a bastion.
- [ ] Image with a fixed and **patched** version; periodic update procedure (includes reviewing security advisories, especially for the Lua engine).
- [ ] Image vulnerability scanning in CI.
- [ ] Credential rotation tested (runbook).
- [ ] **Actuator (management endpoints) outside the public port**: dedicated `management.server.port` and **not** published in the compose file (only reachable inside the backend network), or protected behind Spring Security. In Phase 1 the `redis` group was already set to `show-details: when_authorized` to avoid leaking details through 8080.

#### Reliability
- [ ] `redis-coord`: AOF `everysec` + RDB; volume on persistent disk.
- [ ] **Backups** of the RDB to external storage (another server / bucket), with a defined retention.
- [ ] **Restoration tested** at least once.
- [ ] **Host** tuning (not container tuning): `vm.overcommit_memory=1`, Transparent Huge Pages disabled, adequate `net.core.somaxconn`.
- [ ] Memory margin: `maxmemory` ≤ 75 % of the container limit.

#### Operation
- [ ] Runbooks written and reviewed: Redis down, memory full, rotate credentials, restore backup, update version.
- [ ] Load test with the expected traffic ×2 to size memory and CPU.

**Acceptance criteria:** all the above checks marked and reviewed by a second person.

---

### Phase 8 — High availability and scaling

**Objective:** meet the SLA defined in D-16 and prepare for growth.

**Path according to need:**

| Stage | When | What it involves |
|---|---|---|
| Single node + backups | Moderate SLA, tolerance for minutes of downtime | Already covered in Phase 7 |
| Replica + Sentinel (3 Sentinels) | Automatic failover is needed | Implement `mode=sentinel` in the configuration; Lettuce/Redisson support it |
| Redis Cluster | Data or load exceeds a single node | Implement `mode=cluster`; the keys are already cluster-safe |
| Managed service (D-17) | Preferring not to operate Redis | Change environment variables; validate provider restrictions |

**Mandatory considerations:**
- Replication is **asynchronous**: during a failover, recent writes may be lost, including locks. Correctness guarantees remain in the database (D-05).
- Managed services usually: block `CONFIG SET`, require TLS, limit ACLs or modules, and in some cases operate only in Cluster mode. Validate that the project only uses standard commands.
- Keep Redis in the same region/network as the applications.
- Periodically review big keys (`redis-cli --bigkeys` or `MEMORY USAGE`) before scaling.

**Acceptance criteria:**
- [ ] Failover test: the primary is stopped and the application recovers within the target.
- [ ] Contract tests pass against the new topology.
- [ ] ADR of the chosen topology.

---

### Phase 9 — Multi-language interoperability

**Objective:** services in other languages use locks and rate limit in a compatible way.

**Tasks:**
1. Implement the same conceptual interfaces in the new language (section 3.6) using its official/recommended client.
2. Load the scripts from `redis-scripts/` (same file, same version).
3. Respect the key convention and create the service's ACL user.
4. **Cross-language contract tests:** a lock acquired from Java blocks the service in the other language and vice versa; both consume from the same rate limit bucket.

**Acceptance criteria:**
- [ ] Cross tests Java ↔ another language passing in CI.
- [ ] No use of library-proprietary formats (e.g. Redisson locks) on shared resources.

---

## 6. Summary of "do now to scale later"

| What is done from the start | Why |
|---|---|
| Two separate instances (coord / cache) | Different memory and persistence policies; they scale separately |
| Hash tags `{...}` in the keys | Migrate to Cluster without renaming keys or rewriting scripts |
| No `SELECT`, no `KEYS` | Cluster and managed-service requirements |
| Version in prefixes (`v1`) and in scripts | Change formats and algorithms without migrations or collisions |
| `mode` field and `ssl` flag in configuration | Move to Sentinel/Cluster/TLS/cloud by changing variables, not code |
| Custom interfaces (`DistributedLock`, `RateLimiter`) | Change library or provider without touching business logic |
| Shared Lua scripts | Other languages integrate without reimplementing algorithms |
| ACL user per service | Security and auditing grow with the number of services |
| Fencing token / optimistic locking in the DB | Correctness even with failovers or GC pauses |
| Configuration and ACL as code | Reproducible in any environment |
| Metrics and key catalog | Understand real usage before scaling |

---

## Annex A — ADR template

```markdown
# ADR-NNN: <short title>

- **Status:** Proposed | Accepted | Superseded by ADR-XXX
- **Date:** YYYY-MM-DD
- **Related decision:** D-XX

## Context
<problem and constraints>

## Options considered
1. <option A> — pros / cons
2. <option B> — pros / cons

## Decision
<what was decided>

## Consequences
<what it involves, what is gained, what is lost, what must be reviewed in the future>
```

## Annex B — Key catalog template

```markdown
| Key pattern | Instance | Redis type | TTL | Owner (service) | Written by | Read by | Purpose | Format version |
|---|---|---|---|---|---|---|---|---|
| lock:{pedido:<id>} | coord | string | 30 s + renewal | pedidos | pedidos | pedidos | Avoid double processing of an order | — |
| fence:{pedido:<id>} | coord | string (int) | **No TTL (exception)** | pedidos | pedidos | pedidos | Monotonic fencing token | — |
| rl:v1:{apikey:<hash>}:api-default | coord | hash | Computed | gateway | all | all | General rate limit per API key | v1 |
| cache:pedidos:v1:productos::<id> | cache | string (JSON) | 1 h ± 10 % | pedidos | pedidos | pedidos | Product detail | v1 |
```

## Annex C — Redis configuration

```conf
# infra/redis/conf/coord.conf — locks and rate limiting
bind 0.0.0.0                  # acceptable only because the Docker network is internal and no ports are published
protected-mode yes
port 6379
aclfile /usr/local/etc/redis/users.acl

maxmemory 700mb               # ≈ 70 % of the container limit (1g)
maxmemory-policy noeviction   # locks are never evicted

appendonly yes
appendfsync everysec
save 3600 1 300 100 60 10000
dir /data

timeout 300
tcp-keepalive 60
loglevel notice

# Production with TLS (Phase 7):
# port 0
# tls-port 6379
# tls-cert-file /run/secrets/redis.crt
# tls-key-file  /run/secrets/redis.key
# tls-ca-cert-file /run/secrets/ca.crt
# tls-auth-clients optional
```

```conf
# infra/redis/conf/cache.conf — cache
bind 0.0.0.0
protected-mode yes
port 6379
aclfile /usr/local/etc/redis/users.acl

# Dev local: 350mb (~68 % of mem_limit 512m). Prod: scale proportionally (e.g. 1400mb for mem_limit 2g).
maxmemory 350mb
maxmemory-policy allkeys-lfu

save ""
appendonly no

timeout 300
tcp-keepalive 60
loglevel notice
```

## Annex D — ACL template and generation

```conf
# infra/redis/acl/users.acl.tpl  (versioned; the generated users.acl is NOT)
user default off
user admin on #${ADMIN_HASH} ~* &* +@all
user healthcheck on #${HEALTHCHECK_HASH} +ping
user monitor on #${MONITOR_HASH} ~* +@connection +ping +info +client|list +slowlog +latency +config|get +memory|usage +scan +type +ttl +pttl +strlen +llen +scard +zcard +hlen +xlen

# One block per service (coord). Trim to the minimum by reviewing ACL LOG in tests.
user svc-pedidos-coord on #${SVC_PEDIDOS_COORD_HASH} ~lock:* ~fence:* ~rl:* +@connection +ping +get +set +del +incr +pexpire +pttl +hmget +hset +eval +evalsha +script|load +script|exists

# One block per service (cache). Goes in the ACL of the redis-cache instance.
user svc-pedidos-cache on #${SVC_PEDIDOS_CACHE_HASH} ~cache:pedidos:* +@connection +ping +get +set +del +unlink +exists +pexpire +pttl +mget +scan
```

> Recommendation: generate **one ACL file per instance** (coord and cache), with only the users each one needs.

```sh
#!/usr/bin/env sh
# infra/redis/acl/render-acl.sh
# Usage: export the passwords as environment variables (from .env or the secret manager)
#      and run: ./render-acl.sh users.acl.tpl users.acl
set -eu

hash() { printf '%s' "$1" | sha256sum | cut -d' ' -f1; }

export ADMIN_HASH="$(hash "$REDIS_ADMIN_PASSWORD")"
export HEALTHCHECK_HASH="$(hash "$REDIS_HEALTHCHECK_PASSWORD")"
export MONITOR_HASH="$(hash "$REDIS_MONITOR_PASSWORD")"
export SVC_PEDIDOS_COORD_HASH="$(hash "$REDIS_SVC_PEDIDOS_COORD_PASSWORD")"
export SVC_PEDIDOS_CACHE_HASH="$(hash "$REDIS_SVC_PEDIDOS_CACHE_PASSWORD")"

envsubst < "$1" > "$2"
chmod 640 "$2"
```

> **Note (2026-11-09):** with the ACL mounted via bind mount from the host, `640` prevents the container's `redis`
> user from reading it and Redis does not start ("Error loading ACLs … Permission denied"). The real script
> (`infra/redis/acl/render-acl.sh`) uses `644`: the file only contains SHA-256 hashes.

## Annex E — Base Docker Compose

```yaml
# infra/redis/docker-compose.redis.yml
services:
  redis-coord:
    image: redis:8.2.10-alpine       # D-02: pinned exact patched version (BK-15)
    command: ["redis-server", "/usr/local/etc/redis/redis.conf"]
    volumes:
      - ./conf/coord.conf:/usr/local/etc/redis/redis.conf:ro
      - ./acl/users.coord.acl:/usr/local/etc/redis/users.acl:ro
      - redis-coord-data:/data
    environment:
      REDISCLI_AUTH: ${REDIS_HEALTHCHECK_PASSWORD}
    healthcheck:
      test: ["CMD", "redis-cli", "--user", "healthcheck", "ping"]
      interval: 10s
      timeout: 3s
      retries: 3
    mem_limit: 1g
    restart: unless-stopped
    read_only: true
    security_opt: ["no-new-privileges:true"]
    networks: [backend]
    # WITHOUT "ports:" — Redis is not exposed outside the backend network

  redis-cache:
    image: redis:8.2.10-alpine       # D-02: pinned exact patched version (BK-15)
    command: ["redis-server", "/usr/local/etc/redis/redis.conf"]
    volumes:
      - ./conf/cache.conf:/usr/local/etc/redis/redis.conf:ro
      - ./acl/users.cache.acl:/usr/local/etc/redis/users.acl:ro
    environment:
      REDISCLI_AUTH: ${REDIS_HEALTHCHECK_PASSWORD}
    healthcheck:
      test: ["CMD", "redis-cli", "--user", "healthcheck", "ping"]
      interval: 10s
      timeout: 3s
      retries: 3
    mem_limit: 2g
    restart: unless-stopped
    read_only: true
    tmpfs: ["/data"]                 # no persistence, but Redis needs a writable dir
    security_opt: ["no-new-privileges:true"]
    networks: [backend]

  app:
    image: mi-app-spring:1.0.0
    environment:
      REDIS_COORD_HOST: redis-coord
      REDIS_COORD_USER: svc-pedidos-coord
      REDIS_COORD_PASSWORD: ${REDIS_SVC_PEDIDOS_COORD_PASSWORD}
      REDIS_CACHE_HOST: redis-cache
      REDIS_CACHE_USER: svc-pedidos-cache
      REDIS_CACHE_PASSWORD: ${REDIS_SVC_PEDIDOS_CACHE_PASSWORD}
    depends_on:
      redis-coord:
        condition: service_healthy
    networks: [backend, frontend]
    ports: ["8080:8080"]

networks:
  backend:
    internal: true                   # no Internet access
  frontend:

volumes:
  redis-coord-data:
```

## Annex F — Quick code review checklist (for the AI and the team)

- [ ] Does the key follow the convention and is it in the catalog?
- [ ] Does it have a TTL (or is it a documented exception)?
- [ ] Do keys used together share a hash tag?
- [ ] Is the interface used (`DistributedLock`, `RateLimiter`, Spring Cache) rather than Redis directly?
- [ ] Are read-compute-write operations atomic (Lua script)?
- [ ] Is there a timeout and defined behavior if Redis fails?
- [ ] Is serialization JSON and tolerant of new fields?
- [ ] No `KEYS`, `SELECT`, `FLUSH*`, or Java native serialization?
- [ ] No secrets, tokens, or personal data in code or logs?
- [ ] Metrics with low-cardinality tags?
- [ ] Was the documentation updated (catalog, ADR, protocol)?
