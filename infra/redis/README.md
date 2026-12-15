# infra/redis — infraestructura de Redis (ServiYa)

Sustrato de coordinación (`redis-coord`) y caché efímera (`redis-cache`, Fase 6).
Fuente de verdad: `documents/software-architecture/redis/guia-redis-implementacion.md`.

## Contenido

- `.env.example` — nombres de variables (sin valores). Copiar a `.env` (no versionado) y rellenar.
- `conf/` — `coord.conf` (`noeviction`, AOF+RDB) y `cache.conf` (`allkeys-lfu`, sin persistencia).
- `acl/` — `users.coord.acl.tpl`, `users.cache.acl.tpl` (plantillas versionadas) + `render-acl.sh`.
  Los archivos `users.*.acl` **generados** NO se versionan (solo contienen hashes SHA-256).
- `docker-compose.redis.yml` — define `redis-coord`, `redis-exporter`, `redis-cache` y `redis-cache-exporter`
  en la red interna `serviya-redis-net` (sin puertos publicados al host).

## Uso

```bash
set -a
. ./.env
set +a
(cd infra/redis/acl && sh ./render-acl.sh users.coord.acl.tpl users.coord.acl)
(cd infra/redis/acl && sh ./render-acl.sh users.cache.acl.tpl users.cache.acl)
docker compose -f docker-compose.yml -f infra/redis/docker-compose.redis.yml up -d redis-coord redis-exporter redis-cache redis-cache-exporter
```

Redis **no** expone puertos fuera de la red interna de Docker. Acceso de depuración local:
`docker compose exec redis-coord redis-cli --user admin`.
