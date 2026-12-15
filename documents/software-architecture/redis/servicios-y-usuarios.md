# Services that use Redis and their ACL users — ServiYa

> Task 5 of Phase 0. **One ACL user per service and per instance** (rule §3.2). Passwords
> different per user and environment (>= 32 random chars), managed by `.env` (local) / secret
> manager (prod, D-14 / ADR-004). The real `users.acl` is **not** versioned; the `users.acl.tpl` template is.

## Initial services (Path B)

Today the system is a **monolith** → a single logical service: **`serviya`** (Spring Boot backend).
When migrating to microservices, each service will have its own pair of users with the same pattern
(`svc-<service>-coord`, `svc-<service>-cache`).

**First microservice (2026-10-12): `notifications-service`** → user `svc-notifications-coord`. It uses neither locks
nor keys (its retry is coordinated with `SKIP LOCKED` in its own DB); it only does `PING` to know whether
`redis-coord` is down and defer the emails. See `documents/software-architecture/microservicios/notifications-service.md`.

## ACL users

### `redis-coord` instance (locks + rate limit)

| User | What for | Key pattern | Permissions (summary) |
|---|---|---|---|
| `default` | — | — | **Disabled** (`off`) |
| `admin` | Human emergency operation | `~*` | `+@all`; only from a bastion; audited |
| `healthcheck` | Container healthcheck | — | `+ping` only |
| `monitor` | `redis_exporter` (Phase 5) | `~*` | Read-only + `INFO`/`SLOWLOG`/`LATENCY`/... |
| `svc-serviya-coord` | The backend monolith: locks (Phase 2) + domain rate limiting (Phase 3). `~auth:min_iat:*` removed in Phase 8A Slice 4 (S4-03; owned exclusively by `svc-identity-coord`) | `~lock:*` `~fence:*` `~rl:*` | R/W + scripting; `-@dangerous` |
| `svc-identity-coord` *(Phase 8A Slice 2)* | `identity-service`: `min_iat` writes (revocation) + cleanup scheduler locks + auth/email rate limiting (dedicated ACL user, never shares `svc-serviya-coord`) | `~lock:*` `~fence:*` `~rl:*` `~auth:min_iat:*` | R/W + scripting (same allowlist as `svc-serviya-coord`); `-@dangerous` |
| `svc-gateway-coord` *(Phase 4)* | The gateway: reads `min_iat` (revocation) + rate limiting on `rl:*` — global token-bucket ceiling **and** per-IP auth quotas in a sliding window (ported from the monolith, T4.9) | `~auth:min_iat:*` `~rl:*` | `+@connection +ping +get +hmget +hset +pexpire +time +zadd +zcard +zrange +zremrangebyscore +eval +evalsha +script\|load +script\|exists` (no `lock:*`) |
| `svc-notifications-coord` | `notifications-service`: availability probing (degraded mode D-07/1a) | none (`resetkeys`) | `+@connection +ping` only |
| `chat` | `chat-service`: message rate limiting and single-use WS tickets | `~chat:*` | R/W + `EXPIRE`/`TTL`/`INCR`/`SCAN`; no PUB/SUB, `KEYS`, or `FLUSH*` |

> Exact commands for `svc-serviya-coord` (allowlist, deny-by-default) in `users.coord.acl.tpl`:
> `+@connection +ping +get +set +del +incr +pexpire +pttl +hmget +hset +time +zadd +zcard +zrange`
> `+zremrangebyscore +eval +evalsha +script|load +script|exists`. The rate limit ones (`+time` and the
> sliding-window `z*`) were added in Phase 3: the slice's ACL requires them. In **Phase 2B** the
> key pattern `~auth:min_iat:*` was added (the `SET key val PX <ms>` is covered by `+set`, with no new command). **On
> deployment you must re-render** `users.coord.acl` from the `.tpl` and reload (`ACL LOAD` or restart).

### `redis-cache` instance (cache; enabled in Phase 6)

| User | What for | Key pattern | Permissions (summary) |
|---|---|---|---|
| `svc-serviya-cache` | The backend monolith: application DTO cache (`platform-stats`, `categories`, `service-feedback-tags`, `client-feedback-tags`, `geocoding`, `offerer-summary`, `service-detail`) | `~cache:serviya:*` | R/W + `SCAN` (`+@connection +ping +get +set +del +unlink +exists +pexpire +pttl +mget +scan`); no `KEYS`, `-@dangerous` |

#### Microservice boundaries for `redis-cache` (F6-25)

Not every microservice needs `redis-cache`; adding a Redis dependency only makes sense when a service owns expensive or high-fanout read-mostly data:

- **`api-gateway`**: **does NOT use `redis-cache`**. Its hot-path reads (`auth:min_iat:*` and `rl:v1:*`) are coordination state that lives exclusively in `redis-coord` (`noeviction`).
- **`notifications-service`**: **does NOT use `redis-cache`**. Its only static catalog (`notification_channels`: 2 rows) is cached locally in JVM memory (`NotificationChannelService`), keeping zero runtime dependency on `redis-cache`.
- **`chat-service`**: **does NOT use `redis-cache` today**. It only needs to provision `svc-chat-cache` (`~cache:chat:*`) if future load justifies caching its `user-projection` directory; **never** move single-use WebSocket tickets (`chat:ws-ticket:*`, security/one-time) or online presence/rate-limits out of `redis-coord` / `chat-pubsub` into an LFU-evictable cache.
- **`identity-service`**: **does NOT use `redis-cache`**. Auth state (`auth:min_iat:*`, auth rate-limits, scheduler locks) is coordination/security state that belongs exclusively in `redis-coord` (`noeviction`) under `svc-identity-coord`.

> The app's `client-name` = `spring.application.name` (to identify the connection in `CLIENT LIST`).
> During the tests of each phase, review `ACL LOG` and trim permissions to the minimum necessary.
