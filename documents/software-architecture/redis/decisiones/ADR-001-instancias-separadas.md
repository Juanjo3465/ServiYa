# ADR-001: Two separate Redis instances (coord / cache)

- **Status:** Accepted
- **Date:** 2026-10-10
- **Related decision:** D-01

## Context

Redis will be used for coordination (locks, then rate limit) and for cache. The **memory eviction
policy is global per instance**: locks must **never** be evicted (losing a lock is a
correctness bug), whereas the cache **must** be able to be evicted under memory pressure. In addition, the
persistence needs are opposite (locks want durability; the cache is disposable).

## Options considered

1. **A single shared instance** — pros: less infra. Cons: a single `maxmemory-policy` does not
   serve both uses; an eviction under cache pressure could drop locks; it mixes durability levels.
2. **Two instances by purpose** — pros: isolates memory and persistence policies, they scale
   separately. Cons: two containers to operate.

## Decision

Two instances: `redis-coord` (`noeviction` + AOF/RDB) and `redis-cache` (`allkeys-lfu`, no
persistence). In the **Path B** adoption only `redis-coord` is deployed for now; `redis-cache` arrives in
Phase 6. The **configuration contract for both** (`app.redis.coord.*` / `app.redis.cache.*`) exists
from Phase 1 so it does not have to change later.

## Consequences

Correct isolation of policies from day 1. The cost of the second container is mitigated by deferring
`redis-cache` until it is used. **Review** if migrating to a managed service that forces a single
instance or Cluster mode (D-16/D-17, Phase 8).
