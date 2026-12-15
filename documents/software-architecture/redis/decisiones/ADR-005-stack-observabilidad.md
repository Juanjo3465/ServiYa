# ADR-005: Observability stack for Redis (Micrometer + Prometheus + Grafana + redis_exporter)

- **Status:** Accepted
- **Date:** 2026-12-14
- **Related decision:** D-18

## Context
ServiYa uses Redis across multiple services (`serviya` monolith, `api-gateway`, `notifications-service`,
`chat-service`) for distributed locks, rate limiting, `min_iat` revocation, and application caching.
The repository already runs Prometheus and Grafana for microservices/auth observability
(`documents/microservicios/observability/`). We need end-to-end operational visibility for Redis
(memory, evictions, OOM errors, p99 latency, connected/rejected clients, circuit breakers, rate-limit
decisions, and distributed locks) without introducing duplicate monitoring infrastructure.

## Options considered
1. **Dedicated Redis monitoring stack (second Prometheus/Grafana or Redis Insight)** — pros: isolated;
   cons: duplicates containers, dashboards, and alert pipelines; increases local and prod footprint.
2. **Integrate `oliver006/redis_exporter` + Micrometer metrics into the existing Prometheus/Grafana stack** —
   pros: single pane of glass, single alert rule pipeline (`prometheus-alerts.yml`), zero port exposure
   outside `serviya-redis-net`, least-privilege ACL user `monitor`; cons: Prometheus connects to both
   `default` and `redis-net`.

## Decision
Adopt **Option 2**: deploy `oliver006/redis_exporter:v1.66.0-alpine` (one per Redis instance:
`redis-exporter` for `redis-coord` and `redis-cache-exporter` for `redis-cache`) inside the internal
`serviya-redis-net` network with no published host ports, authenticating via the read-only ACL user
`monitor`. Scrape them from the existing Prometheus instance, consolidate all alert rules in
`documents/microservicios/observability/prometheus-alerts.yml`, and auto-provision the Grafana dashboard
`documents/microservicios/observability/dashboards/serviya-redis.json`.

## Consequences
- All application and infrastructure metrics live in one Prometheus/Grafana stack.
- Alerts cover memory >80 %, evictions >0 in coord, OOM errors, p99 latency >50 ms (Redis 8.2 native
  percentiles), client saturation/spikes, instance down, breaker open, and lost locks on renew/release.
- Adding future Redis instances or microservices only requires an exporter/scrape target and ACL user.
