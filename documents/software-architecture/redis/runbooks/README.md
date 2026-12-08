# Redis runbooks — ServiYa

Operational procedures. **They are written in Phase 7** (production hardening):

- `redis-caido.md` — what to do if an instance does not respond.
- `memoria-llena.md` — OOM / unexpected evictions.
- `rotar-credenciales.md` — rotation of ACL passwords (two active at a time).
- `restaurar-backup.md` — restoration of the `redis-coord` RDB.
- `actualizar-version.md` — image update (includes security advisories for the Lua engine).
