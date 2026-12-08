# Part B — Warm Spare failover evidence

> Generated from `evidence/raw/failover-20261208-165601.log` on the lab machine. The watcher
> automates detection + promotion; the fault and the failback were operator actions. All counters
> below come from the probe stream, not from manual counting.

## 1. Preconditions (normal state)

Both roles Running/Ready, only `role=active` selected by the Service:

```text
NAME                             READY   STATUS    RESTARTS   AGE    IP
gateway-active-97f7d864b-mtzjv   1/1     Running   0          43s    10.244.0.20
gateway-spare-5bb76b648c-b85s6   1/1     Running   0          43s    10.244.0.19

$ kubectl -n serviya get svc gateway -o wide
NAME      TYPE       CLUSTER-IP     PORT(S)        SELECTOR
gateway   NodePort   10.98.122.39   8080:30080/TCP app=gateway,role=active

$ kubectl -n serviya get endpointslice -l kubernetes.io/service-name=gateway -o wide
NAME            ADDRESSTYPE   PORTS   ENDPOINTS
gateway-wrrr6   IPv4          8080    10.244.0.20
```

The spare is warm: same image, same `serviya-secrets`, same configuration, Ready before the fault.

## 2. Fault injection

Terminal A (watcher):

```bash
URL=http://127.0.0.1:30080/api/v1/services ./scripts/failover-watch.sh
```

Terminal B (fault, issued at `2026-12-08T16:56:15-05:00`):

```bash
kubectl -n serviya scale deployment gateway-active --replicas=0
```

## 3. Watcher output (excerpt)

```text
### probe: http://127.0.0.1:30080/api/v1/services
### probe interval: 1s | max consecutive failures: 3
### fault source of truth: deployment/gateway-active .spec.replicas == 0
### selector before: {"app":"gateway","role":"active"}
### endpoints before:  gateway-wrrr6  IPv4  8080  10.244.0.20

2026-12-08T16:56:15-05:00 http=200
2026-12-08T16:56:16-05:00 http=000
### FAULT OBSERVED: deployment/gateway-active replicas=0 at 2026-12-08T16:56:17-05:00
### FIRST FAILED PROBE at 2026-12-08T16:56:16-05:00
2026-12-08T16:56:18-05:00 http=000
2026-12-08T16:56:19-05:00 http=000
### DETECTED: 3 consecutive failures at 2026-12-08T16:56:19-05:00
### endpoints before promotion: gateway-wrrr6  IPv4  <unset>  <unset>
service/gateway patched
### PROMOTED to role=spare at 2026-12-08T16:56:19-05:00
### selector now: {"app":"gateway","role":"spare"}
### endpoints after promotion: gateway-wrrr6  IPv4  8080  10.244.0.19
2026-12-08T16:56:21-05:00 http=200
### FIRST SUCCESS after promotion at 2026-12-08T16:56:21-05:00
```

Observation window: 600 s after the first success (until `17:06:21`).

## 4. Timestamps (measured)

| Event | Timestamp | Delta from fault |
|---|---|---|
| Fault injected (`scale --replicas=0`, operator command) | `2026-12-08T16:56:15-05:00` | 0 s |
| First failed probe (`http=000`) | `2026-12-08T16:56:16-05:00` | 1 s |
| Detection (3 failed probes) | `2026-12-08T16:56:19-05:00` | 4 s |
| Promotion (`kubectl patch svc`) | `2026-12-08T16:56:19-05:00` | 4 s |
| First HTTP 200 from the spare | `2026-12-08T16:56:21-05:00` | 6 s |

**RTO = first 200 − fault injection = 6 s** (target ≤ 15 s).

The watcher's own summary times the fault from the first poll that observed
`deployment/gateway-active .spec.replicas == 0` (`16:56:17`), which gives **4 s**. Both figures are
below the 15 s target; the 6 s value is used as the headline because the operator command timestamp
is the true fault instant.

## 5. Availability and lost requests

| Metric | Value |
|---|---|
| Probe interval | 1 s |
| Requests during the drill (600 s window) | `528` |
| Non-200 responses | `3` |
| Availability over the observation window | `99.43 %` |
| Target | ≥ 99 % |

During the outage itself (first failure `16:56:16` → recovery `16:56:21`) the probe saw 4 requests,
1 success and 3 failures; that seconds-long window is reported for transparency but is not the
99 % target window — the target is evaluated over the drill session, where the service was available
99.43 % of the time. The three failed probes are exactly the detection window (`MAX_FAILURES=3`).

## 6. State correctness

The gateway is **stateless**: routing configuration is injected from the same `Secret`/environment
in both roles. There is no durable state to replicate, so state divergence/loss is **N/A**; zero
configuration divergence was introduced by promotion (one atomic selector patch, no new image, no
secret change). Durable state (users, requests, notifications) lives in the backend and MySQL,
outside this failover unit.

## 7. Spare resources

| Resource | Value |
|---|---|
| Spare Pods | 1 (`gateway-spare`, Running + Ready before the fault, not in the EndpointSlice) |
| CPU request / limit | 100m / 1 |
| Memory request / limit | 256Mi / 512Mi |

## 8. Failback (manual)

```text
$ ./scripts/failback.sh
deployment.apps/gateway-active scaled
deployment "gateway-active" successfully rolled out
gateway-active-97f7d864b-7vt4c   1/1   Running
### switching Service selector back to role=active at 2026-12-08T17:07:09-05:00
service/gateway patched
NAME      TYPE       CLUSTER-IP     PORT(S)        SELECTOR
gateway   NodePort   10.98.122.39   8080:30080/TCP app=gateway,role=active
gateway-wrrr6   IPv4   8080   10.244.0.25

$ curl -o /dev/null -w '%{http_code}' http://127.0.0.1:30080/api/v1/services
200
```

Automatic failback is intentionally **not** implemented: the operator decides when the primary is
healthy again, which avoids flapping between roles.

## 9. Interpretation

The watcher is the fault detector: it probes the public end-to-end route `GET /api/v1/services`
through the Service every second and declares a failure after 3 consecutive non-200 responses.
Promotion is one atomic `kubectl patch` of the Service selector to `role=spare`; the spare was
already Running and Ready with the same image and configuration, so recovery did not wait for an
image pull or JVM startup. The measured RTO was 6 s (4 s from the watcher's own fault observation)
and availability over the 600 s drill was 99.43 %, both within target. The Deployment controller
recreating a Pod after `gateway-active` returns is Part A self-healing; it is not this spare pattern.
