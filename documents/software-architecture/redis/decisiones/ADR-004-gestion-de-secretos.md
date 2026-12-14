# ADR-004: Redis secret management

- **Status:** Accepted (local); production manager **pending**
- **Date:** 2026-10-10
- **Related decision:** D-14

## Context

The passwords of the Redis ACL users (and the app's connections) **cannot** go into the repository
or be baked into the image. There are two horizons: local development and production.

## Options considered

1. **Local:** non-versioned `.env` file (already the repo convention) vs. a heavyweight secret manager.
2. **Production:** Vault / AWS Secrets Manager / Azure Key Vault / GCP Secret Manager.

## Decision

**Local:** non-versioned `.env`. Only `infra/redis/.env.example` is versioned (names, no values)
and the `users.acl.tpl` template; the **generated** `users.acl` (with **SHA-256 hashes**, never passwords in
clear) is **not versioned**. **Production:** secret manager **PENDING** — decided in Phase 7.

## Consequences

Simple and reproducible locally; no secrets in the repo or in the image. Rotation (ACLs allow two active
passwords at a time) and integration with a manager remain **pending** for prod.
**Review** in Phase 7 (hardening) together with TLS (D-15).
