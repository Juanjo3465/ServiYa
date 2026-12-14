# Lab 05 — Results

> Measured on the lab machine from `evidence/raw/*.jtl` via `scripts/plot-results.py`
> (`charts/summary.csv`). No value below is illustrative.

## Environment

| Item | Value |
|---|---|
| Cluster | minikube v1.39.0, single node, Docker driver, Kubernetes v1.37.0 |
| Host CPU / RAM | AMD Ryzen 5 5600 (6 cores / 12 threads) / 15.9 GiB |
| Java / JMeter | Temurin 21.0.13.1 / Apache JMeter 5.6.3 |
| Gateway | `gateway-active`, NodePort 30080 (published on 127.0.0.1) |
| Component under test | `notifications-service` (1 replica before, 3 replicas after) |
| Load generator | JMeter on the host (same machine as minikube) |

## Required table

| Phase | Active users | Ramp-up / steady | Avg latency (ms) | p95 latency (ms) | Throughput (req/s) | Error rate (%) |
|---|---|---|---|---|---|---|
| Before | 1   | 10 s / 60 s | 35.4   | 26    | 28.72  | 0.00  |
| Before | 50  | 10 s / 60 s | 1185.5 | 11507 | 43.88  | 3.17  |
| Before | 200 | 10 s / 60 s | 3725.0 | 15011 | 56.24  | 12.57 |
| Before | 500 | 10 s / 60 s | 5575.2 | 15013 | 90.42  | 23.21 |
| After  | 1   | 10 s / 60 s | 17.0   | 7     | 58.15  | 0.00  |
| After  | 50  | 10 s / 60 s | 769.2  | 7150  | 66.84  | 1.51  |
| After  | 200 | 10 s / 60 s | 2501.2 | 15002 | 87.60  | 8.66  |
| After  | 500 | 10 s / 60 s | 3410.4 | 15011 | 143.91 | 17.36 |

Intermediate level added for the knee (see below):

| Phase | Active users | Avg latency (ms) | p95 latency (ms) | Throughput (req/s) | Error rate (%) |
|---|---|---|---|---|---|
| Before | 10 | 1027.7 | 8061  | 9.74   | 2.59  |
| After  | 10 | 362.6  | 1959  | 29.41  | 0.17  |

> The p95 values of ~15 000 ms are the **JMeter client timeout** (`response_timeout=15000` in
> `lb-flow.jmx`), not the server's true latency: every request slower than 15 s is recorded as a
> `SocketTimeoutException`, so the tail is censored at 15 s. This is a real client-visible failure,
> but the p95 should be read as "≥ 15 s", not as an exact value.

## Charts

![p95 latency vs active users](../charts/latency-vs-users.png)

![Throughput vs active users](../charts/throughput-vs-users.png)

## Knee analysis

| Question | Answer |
|---|---|
| Concurrency where p95 starts growing disproportionately | **Between 1 and 10 users** with 1 replica (26 ms → 8 061 ms); with 3 replicas **between 10 and 50 users** (1 959 ms → 7 150 ms) |
| Concurrency where throughput flattens | No clean plateau: throughput still rises 50 → 500 (43.9 → 90.4 req/s before, 66.8 → 143.9 req/s after), so the load generator/host, not the service, caps the top end |
| Did the tested levels bracket the knee? | The original 1–50 pair bracketed it; the added 10-user level locates it |
| If not, which intermediate level was added? | **10 users**, measured before and after |
| Bottleneck after the change | Shared **MySQL** and the **same-host load generator** (single-node cluster); the gateway is not the limiter at these levels |

At 1 user the service answers in tens of milliseconds (35 ms before, 17 ms after). Adding concurrency
produces a sharp knee: at 10 users the single replica already averages 1 028 ms with 2.59 % errors,
while three replicas average 363 ms with 0.17 %. The extra replicas raise throughput at every level
(+52 % to +202 %) and cut the error rate at 50/200/500, but they do not remove the 15 s tail: the
shared MySQL and the single-node host (which also runs JMeter) remain the limit.

## Error interpretation

| Error class | Count | Interpretation |
|---|---|---|
| HTTP 200 | 33 114 | successful samples (login + inbox) |
| HTTP 4xx | 0 | no auth/validation failures in the measured runs |
| HTTP 5xx | 60 | all in `before-500` (`500`), server saturation at 1 replica |
| 429 | 0 | expected: `RATE_LIMIT_ENABLED=false` |
| Client socket timeout (> 15 s) | 3 767 | JMeter `response_timeout`; the request never produced an HTTP status (before: 1 730, after: 2 037) |

Success = HTTP 200 assertion passed. Error rate = failed samples / total samples.
Total samples: 13 720 before + 23 221 after = 36 941; overall error rate 10.36 %.

## Raw evidence

- `evidence/raw/before-*.jtl`, `evidence/raw/after-*.jtl` (1, 10, 50, 200, 500 users)
- `charts/summary.csv`
- JMeter plan: `tests/performance/lb-flow.jmx`
- JMeter HTML reports: `evidence/report-{before,after}-*` (not committed)

## Observation vs inference

| Observation (measured) | Inference (explanation) |
|---|---|
| Throughput at 500 users: 90.4 req/s (1 replica) → 143.9 req/s (3 replicas), +59 % | Three notification Pods behind the Service remove head-of-line queuing on the application tier; the gain is sub-linear because MySQL is shared |
| Error rate at 200 users: 12.57 % → 8.66 %; at 500: 23.21 % → 17.36 % | Replication reduces saturation but does not eliminate it; the remaining failures are 15 s client timeouts against the shared DB |
| p95 at 200/500 users is pinned at ~15 000 ms in both phases | The JMeter response timeout (15 s) censors the tail; the true p95 is at least that value, so the lab target p95 ≤ 500 ms at 200 users is **not met** |
| 60 HTTP 500s appear only in `before-500` | The single replica's thread pool / DB connections saturate at the highest level, producing server errors |
| Before 1 user: 28.7 req/s (35 ms avg) vs After 1 user: 58.2 req/s (17 ms avg) | The first run includes cold-start effects (JVM/JIT/MySQL cache); the single-user difference is not a load-balancing effect |

**Limitations:** one run per level, load generator on the same host as the cluster, some other
applications were open on the host during the runs (shared CPU/RAM with desktop use), single-node
cluster, read-only endpoint, 15 s client timeout censoring the tail. These bound how far the numbers
generalize; the before/after comparison is still fair because both phases use the same setup.

**Expected behaviour with more resources:** with free CPU/RAM — and ideally JMeter on a separate
machine — the noise and the cold-start distortion would shrink, most of the 15 s client timeouts would
disappear (so p95 would show the real tail), the knee would move to higher concurrency, and the
1-vs-3-replica difference would become cleaner and larger. What would not change is the ceiling
imposed by the shared `mysql-notifications` pod (1 CPU / 1 GiB), the per-pod 1 CPU limits, the
single-node cluster, the 15 s timeout and the single run per level. Better host resources alone are
therefore unlikely to reach p95 ≤ 500 ms and < 1 % errors at 200 users; indexing, query cost and
database capacity/scaling are the next levers. See `README.md` §9.1.
