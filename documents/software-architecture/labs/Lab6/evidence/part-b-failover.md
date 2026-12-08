# Part B — Warm Spare failover evidence

> Fill the tables from `evidence/raw/failover-*.log` produced by `scripts/failover-watch.sh`.
> The watcher automates **detection + promotion**; fault injection and failback are manual.

## 1. Preconditions (normal state)

Both roles are Running/Ready, but only `role=active` is selected by the Service.

```text
kubectl -n serviya get pods -l app=gateway -o wide
# <paste: gateway-active + gateway-spare both Running/Ready>

kubectl -n serviya get svc gateway -o wide
# <paste: selector app=gateway,role=active; NodePort 30080>

kubectl -n serviya get endpointslice -l kubernetes.io/service-name=gateway -o wide
# <paste: only the active Pod IP>
```

The spare is warm: same image, same `serviya-secrets`, same configuration, Ready before the fault.

## 2. Fault injection

Terminal A:

```bash
./scripts/failover-watch.sh
```

Terminal B:

```bash
kubectl -n serviya scale deployment gateway-active --replicas=0
```

## 3. Watcher output

```text
# <paste evidence/raw/failover-*.log>

# expected shape:
# 2026-12-..T..:.. http=200
# ...
# ### DETECTED: 3 consecutive failures at ...
# ### PROMOTED to role=spare at ...
# ### FIRST SUCCESS after promotion at ...
```

## 4. Timestamps (measured)

| Event | Timestamp | Delta from fault |
|---|---|---|
| Fault injected (`scale --replicas=0`) | `_<ISO-8601>_` | 0 s |
| Detection (3 failed probes) | `_<ISO-8601>_` | `_<s>_` |
| Promotion (`kubectl patch svc`) | `_<ISO-8601>_` | `_<s>_` |
| First HTTP 200 from the spare | `_<ISO-8601>_` | `_<s>_` |

**RTO = first 200 − fault injection = `_<seconds>_` s** (target ≤ 15 s).

## 5. Availability and lost requests

| Metric | Value |
|---|---|
| Probe interval | 1 s |
| Requests during the drill | `_<n>_` |
| Non-200 responses | `_<n>_` |
| Availability | `_<%>_` |
| Target | ≥ 99 % |

## 6. State correctness

The gateway is **stateless**: routing configuration is injected from the same `Secret`/environment
in both roles. There is no durable state to replicate, so state divergence/loss is **N/A**. Durable
state (users, requests, notifications) lives in the backend and MySQL, which are outside this
failover unit. See the lab's allowance for justifying N/A.

## 7. Spare resources

| Resource | Value |
|---|---|
| Spare Pods | 1 |
| CPU request / limit | 100m / 1 |
| Memory request / limit | 256Mi / 512Mi |

## 8. Failback (manual)

```bash
./scripts/failback.sh
```

```text
# <paste: gateway-active scaled back, rollout complete, selector role=active,
#         EndpointSlice lists the active Pod again>
```

Automatic failback is intentionally **not** implemented: the operator decides when the primary is
healthy again. This avoids flapping between roles.

## 9. Interpretation

_Explain the failover path in 3–5 sentences: the watcher is the fault detector; promotion is one
atomic Service-selector patch; the spare was already warm, so recovery did not wait for JVM
startup; the measured RTO and availability come from the probe log. State explicitly that the
Deployment controller recreating a Pod is Part A self-healing, not this spare pattern._
