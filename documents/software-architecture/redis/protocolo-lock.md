# Distributed lock protocol — ServiYa

> Implements debt #1 (mutual exclusion of the `@Scheduled` so they can be deployed on ≥2 instances without double
> execution). Mechanism: **custom protocol** `SET NX PX` + Lua behind the `DistributedLock` interface
> (ADR-003 / D-04). **No** ShedLock, **no** Redisson.

## Pieces

| Piece | Where |
|---|---|
| `DistributedLock` + `LockHandle` interface | `backend/.../shared/lock/` |
| `RedisDistributedLock` implementation (on `coordRedisTemplate`) | `backend/.../shared/lock/` |
| Lua scripts | `backend/serviya/src/main/resources/redis-scripts/*.lua` (classpath) |
| Key catalog | `documents/software-architecture/redis/catalogo-claves.md` |
| Concurrency test (Testcontainers) | `backend/.../shared/lock/RedisDistributedLockTest.java` |

> **Script location:** they go in the **backend classpath**, not in the root `redis-scripts/`,
> because the Docker image build context is `./backend/serviya` (anything outside does not enter
> the image) and they are loaded with `ClassPathResource`. The root `redis-scripts/` remains as the spec/README and as the
> future shared origin once there are services in other languages (Phase 9).

## Protocol

1. **Acquire:** generate a unique token (UUID v4) per acquisition. Execute `lock_acquire.lua`
   (`KEYS=[lock:{recurso}]`, `ARGV=[token, ttlMs]`). Returns 1 if acquired, 0 if busy.
   - Variant with **fencing** (`lock_acquire_fenced.lua`, `KEYS=[lock:{recurso}, fence:{recurso}]`):
     returns a strictly increasing fencing token (>0) or 0. Only for per-entity critical sections.
2. **Renew** (long operations): `lock_renew.lua` every ~TTL/3 (`GET`+`PEXPIRE` if the token matches).
   If it returns 0, the lock **was lost**: abort as soon as possible and log `WARN`.
3. **Release:** always when closing the `LockHandle` (`AutoCloseable`) with `lock_release.lua`
   (**compare-and-delete**: only deletes if the value is still our token). It never releases someone else's lock.
4. **Fencing (only if applicable):** the protected write includes the token and is rejected if it is lower than the
   last applied one (or optimistic locking with a `version` column).

**TTL:** 2–3× the p99 of the critical section. Wait (`wait`): short or none.

## Failure mode (D-08) — fail closed

If Redis does not respond, `tryAcquire`/`tryAcquireFenced` return **empty** (the lock is not granted) and
log the error; the critical section **is not executed**. For the `@Scheduled` this is the right behavior: better not to
run than to run twice. The task resumes on the next cron.

## Fencing in this slice (ADR-003)

The 6 `@Scheduled` are **idempotent maintenance** (there is no per-entity write to version): they use
`tryAcquire` **without** fencing, which is why they **do not** create `fence:` keys. Fencing is **available in the
API** (`tryAcquireFenced` + `LockHandle.fencingToken()`) for the first per-entity case — the race of duplicated
PENDING proposals, debt **B8** — where it will also be necessary to add a `version`/`last_fencing_token` column.

## Use in the schedulers

Each `@Scheduled` method wraps its call in `distributedLock.runIfAcquired("sched:<tarea>", ttl, task)`:
acquire → execute → always release. With ≥2 instances, only the one that wins the lock executes; the others skip.
The 6 keys are in the catalog (`lock:{sched:...}`).

## Acceptance criteria (Phase 2) — state

- [x] Concurrency: N threads competing for the same resource → only one enters at a time (`bajoConcurrenciaSoloUnoGana`).
- [x] A process cannot release someone else's lock (compare-and-delete) (`noSePuedeLiberarUnLockAjeno`).
- [x] If the process dies, the lock expires only after the TTL (SET PX; verified by the TTL in the catalog).
- [x] Renewal keeps the lock and detects loss (`renovarMantieneYDetectaPerdida`).
- [x] Fencing tokens strictly increasing per resource (`fencingTokensEstrictamenteCrecientes`).
- [x] If Redis does not respond, it is not executed and the error is logged (`fallaCerradoSiRedisNoResponde`, D-08).
- [x] Keys in the catalog; this `protocolo-lock.md` written.

> The expanded multi-instance concurrency test suite and lock observability are addressed in Phase 5
> (deferral tracker in guide §2.1).
