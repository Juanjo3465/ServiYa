# Lab 05 — Results

> Fill every blank with measured data from `evidence/raw/*.jtl` (or `charts/summary.csv`).
> Do not use the lab's illustrative numbers.

## Environment

| Item | Value |
|---|---|
| Cluster | minikube, single node, Docker driver |
| Host CPU / RAM | `_<fill>_` |
| Java / JMeter | `_<java -version>_` / `_<jmeter -v>_` |
| Gateway | `gateway-active`, NodePort 30080 |
| Component under test | `notifications-service` |
| Load generator | JMeter on the host (same machine as minikube) |

## Required table

| Phase | Active users | Ramp-up / steady | Avg latency (ms) | p95 latency (ms) | Throughput (req/s) | Error rate (%) |
|---|---|---|---|---|---|---|
| Before | 1   | 10 s / 60 s | | | | |
| Before | 50  | 10 s / 60 s | | | | |
| Before | 200 | 10 s / 60 s | | | | |
| Before | 500 | 10 s / 60 s | | | | |
| After  | 1   | 10 s / 60 s | | | | |
| After  | 50  | 10 s / 60 s | | | | |
| After  | 200 | 10 s / 60 s | | | | |
| After  | 500 | 10 s / 60 s | | | | |

## Charts

![p95 latency vs active users](../charts/latency-vs-users.png)

![Throughput vs active users](../charts/throughput-vs-users.png)

## Knee analysis

| Question | Answer |
|---|---|
| Concurrency where p95 starts growing disproportionately | `_<interval>_` |
| Concurrency where throughput flattens | `_<interval>_` |
| Did the tested levels bracket the knee? | `_<yes/no>_` |
| If not, which intermediate level was added? | `_<value>_` |
| Bottleneck after the change | `_<gateway / notifications / MySQL / load generator>_` |

_Explain the knee: at low concurrency the Service distributes cheaply; as concurrency rises, the
shared MySQL (or the single gateway) becomes the limiter and extra notification replicas stop
buying throughput. If no knee was bracketed, state that explicitly and justify the added level._

## Error interpretation

| Error class | Count | Interpretation |
|---|---|---|
| HTTP 200 | | expected success |
| HTTP 4xx | | `_<e.g. expired token / test data>_` |
| HTTP 5xx | | `_<server saturation / DB>_` |
| 429 | | should be **0** because `RATE_LIMIT_ENABLED=false`; report separately if present |

Success = HTTP 200 assertion passed. Error rate = failed samples / total samples.

## Raw evidence

- `evidence/raw/before-*.jtl`, `evidence/raw/after-*.jtl`
- `charts/summary.csv`
- JMeter plan: `tests/performance/lb-flow.jmx`

## Observation vs inference

| Observation (measured) | Inference (explanation) |
|---|---|
| `_<e.g. p95 improved from X to Y at 200 users>_` | `_<e.g. three replicas removed CPU queuing in notifications>_` |
| `_<e.g. throughput plateaued at Z req/s>_` | `_<e.g. shared MySQL connection/CPU limit>_` |

_Limitations: single run per level, same-host load generator, single-node cluster, read-only
endpoint. These bound how far the numbers generalize._
