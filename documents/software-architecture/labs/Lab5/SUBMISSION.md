# Lab 05 — Submission

Course: Software Architecture · 2026-II
Project: **ServiYa** — services marketplace
Selected pattern: **Load Balancer**
Component under test: `notifications-service` (real project component)
Branch: `lab05-06-submission`
Pull request: `https://github.com/Juanjo3465/ServiYa/pull/PENDING`

## Team

| Member |
|---|
| Juan José Sánchez Mora |
| Cristian David Arcia Quintero |
| Ana Sofía Rodríguez Neira |
| Fabián Andrés Rozo Rodríguez |

## Deliverables

| Requirement | Artifact |
|---|---|
| Technical guide | [`README.md`](README.md) (pattern, scenario, implementation, test method, discussion, recommendations) |
| Architecture | [`diagrams/before-after.md`](diagrams/before-after.md) |
| Test plan | [`tests/performance/lb-flow.jmx`](tests/performance/lb-flow.jmx) |
| Evidence | [`evidence/raw/`](evidence/raw/) — 10 `.jtl` files (before/after × 1, 10, 50, 200, 500 users) |
| Results | [`evidence/results.md`](evidence/results.md), [`charts/summary.csv`](charts/summary.csv), `charts/*.png` |
| Discussion | [`README.md` §9 and §9.1](README.md#9-discussion) |
| Recommendations | [`README.md` §10](README.md#10-recommendations) (three, at least two required) |
| Code / configuration | `k8s/` manifests, `scripts/` tooling, gateway health fix, `RABBITMQ_PORT` fix |

## Architecture

- **Before:** `notifications-service` ×1 behind the `gateway` (NodePort 30080).
- **After:** `notifications-service` ×3 behind its Kubernetes `Service` (NodePort 30082); only Ready Pods
  are endpoints; kube-proxy distributes L4 connections.
- Request path: JMeter → gateway `:30080` → notifications `Service :8082` → Ready Pod → `mysql-notifications`.
- Full before/after view: [`diagrams/before-after.md`](diagrams/before-after.md).

## Test method (and documented changes)

- JMeter 5.6.3, headless, single plan [`lb-flow.jmx`](tests/performance/lb-flow.jmx):
  setUp logs in once and exports the token; the load group sends authenticated
  `GET /api/v1/notifications?page=0&size=20` and asserts HTTP 200.
- Levels **1, 10, 50, 200, 500** users; ramp-up 10 s; steady 60 s; identical plan for before/after;
  only the replica count changes (1 → 3).
- **Added level:** 10 users, to locate the knee that the 1–50 gap could not resolve.
- **Measurement adaptation:** JMeter `response_timeout=15000`; slower samples are recorded as socket
  timeouts, so p95 is censored at ~15 s. Reported explicitly in results.
- **Platform adaptation:** NodePorts published with `minikube start --ports=...` and accessed through
  `127.0.0.1` (Docker driver on Windows does not expose the node IP).
- **Plan fix:** the login sampler now sends `Content-Type: application/json` with its raw JSON body.
- **Declared limitations:** one run per level, load generator on the same host as the cluster, some
  other desktop applications were open, single-node cluster, read-only endpoint.

## Results

| Phase | Users | Avg (ms) | p95 (ms) | Throughput (req/s) | Error (%) |
|---|---|---|---|---|---|
| Before (1 replica) | 1 | 35.4 | 26 | 28.72 | 0.00 |
| Before (1 replica) | 10 | 1027.7 | 8061 | 9.74 | 2.59 |
| Before (1 replica) | 50 | 1185.5 | 11507 | 43.88 | 3.17 |
| Before (1 replica) | 200 | 3725.0 | 15011 | 56.24 | 12.57 |
| Before (1 replica) | 500 | 5575.2 | 15013 | 90.42 | 23.21 |
| After (3 replicas) | 1 | 17.0 | 7 | 58.15 | 0.00 |
| After (3 replicas) | 10 | 362.6 | 1959 | 29.41 | 0.17 |
| After (3 replicas) | 50 | 769.2 | 7150 | 66.84 | 1.51 |
| After (3 replicas) | 200 | 2501.2 | 15002 | 87.60 | 8.66 |
| After (3 replicas) | 500 | 3410.4 | 15011 | 143.91 | 17.36 |

Errors: 0 HTTP 4xx, 60 HTTP 5xx (before-500), 0 HTTP 429; 3 767 client socket timeouts.

## Discussion (summary)

Three replicas raise throughput at every level (+52 % to +202 %) and cut the error rate, but do not
remove the 15 s tail. The knee appears between 1 and 10 users with one replica and between 10 and 50
with three. The shared `mysql-notifications` and the single-node host (which also runs JMeter) remain
the bottlenecks, so the target p95 ≤ 500 ms / < 1 % at 200 users is **not met**. Under better-resourced
runs the noise and timeout censoring would shrink and the knee would move, but the database and Pod
limits would still cap throughput. See [`README.md` §9](README.md#9-discussion) and §9.1.

## Recommendations

1. **Scale the actual bottleneck, not only the front tier.** Add indexes, read replicas or a cache
   before adding more notification replicas, otherwise throughput flattens at the shared database.
2. **Run JMeter on a separate machine and repeat each level at least 3 times.** Same-host load
   generation hides the real capacity ceiling and adds variance to the knee.
3. **Keep request semantics and warm-up identical across before/after.** Changing users, data or ramp
   invalidates the comparison.

## Pull request compliance

The open pull request contains:

- [x] code/configuration (`k8s/`, `scripts/`, gateway health and `RABBITMQ_PORT` fixes)
- [x] `README.md` (technical guide, architecture, evidence index, results, discussion, recommendations)
- [x] `.jmx` test plan (`tests/performance/lb-flow.jmx`)
- [x] appropriate evidence (`.jtl` files, charts, filled results and raw logs)

**Complete PR URL:** `https://github.com/Juanjo3465/ServiYa/pull/PENDING`
