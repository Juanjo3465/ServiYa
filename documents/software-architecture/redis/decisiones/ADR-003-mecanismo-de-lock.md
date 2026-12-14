# ADR-003: Distributed lock mechanism

- **Status:** Accepted
- **Date:** 2026-10-10
- **Related decision:** D-04 (and D-05 fencing, D-08 failure)

## Context

First use: give **mutual exclusion** to the backend's 6 `@Scheduled` tasks (requests ×4, notification
retry, reset-token cleanup) so that the monolith can be deployed on **≥2 instances** without
double execution (debt #1 of `ESTADO-ACTUAL-Y-PLAN-FUTURO.md`). Horizon: migration to microservices and
**possible services in other languages**, so locking should be interoperable and reusable.

## Options considered

1. **Redisson** (`RLock` with watchdog) — pros: complete, renewal watchdog. Cons: **Java only**,
   not interoperable; proprietary key/pubsub format.
2. **Custom protocol** (`SET NX PX` + Lua) behind the `DistributedLock` interface — pros: a **single**
   coherent, interoperable system (shared Lua), fits the repo's hexagonal style, reusable
   for other critical sections. Cons: a bit more code than a library.
3. **ShedLock** (Redis provider, only for `@Scheduled`) — pros: extremely quick to add. Cons: it uses its
   **own opaque key scheme** (not `lock:{...}`), does **not** go through the `DistributedLock` interface, does not
   use the Lua scripts or the `~lock:*` ACL convention; it would be a **second** lock system in parallel.

## Decision

**Option B (custom protocol).** ShedLock (3) **discarded** for inconsistency with the rest of the guide
(single interface, key convention, Lua, interop). Redisson (1) discarded for being non-interoperable and for
overlapping with B. The **fencing token** (D-05) will be available in the `LockHandle` API, but is **NOT used in
the schedulers**: they are idempotent maintenance tasks, with no per-entity protected write to
version — mutual exclusion is enough. If Redis fails, the job **does not run** (D-08).

## Consequences

A single locking system, coherent and reusable for the PENDING proposal race (debt **B8**)
and for future locks (including multi-language). In exchange for somewhat more initial code than ShedLock.
**Review** if neither multi-language nor new locks ever appear: B would still be valid, only with more
initial effort relative to the alternative.
