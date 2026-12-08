# ADR-002: Redis engine and version

- **Status:** Accepted (engine); exact patch **pending** to be pinned when implementing
- **Date:** 2026-10-10
- **Related decision:** D-02

## Context

An engine and a **fixed version** must be chosen (no `latest`). The current stack is Spring Boot 3.5.5 /
Java 21, which manages `spring-boot-starter-data-redis` through its BOM (client **Lettuce 6.5.x**). In the future
a managed service in the cloud is possible.

## Options considered

1. **Redis** (FOSS **AGPLv3** since v8) — pros: ecosystem and reference documentation; official
   image. Cons: AGPL license (irrelevant for self-hosted/internal use).
2. **Valkey** (Linux Foundation fork, drop-in for Redis 7.2) — pros: BSD, adopted by some
   managed services. Cons: somewhat newer ecosystem.

## Decision

**Redis**, **`8.2-alpine`** line. The **exact patch** is pinned when implementing (Phase 1), verifying the
latest patched version. Compatible with Lettuce 6.5.x (Spring Boot 3.5.5 BOM) and Java 21 (RESP2/RESP3).

## Consequences

Mature ecosystem and documentation. Since the project uses only **standard commands** and its own Lua
scripts (no proprietary modules), **Valkey remains a drop-in alternative** if a managed service
favors it. **Review** when deciding on topology/managed service (D-16/D-17, Phase 8).
