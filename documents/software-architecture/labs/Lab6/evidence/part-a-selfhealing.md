# Part A — Self-healing evidence

> Generated from `evidence/raw/selfhealing-20261208-165437.log` and
> `evidence/raw/selfhealing-probes-20261208-165437.log` on the lab machine.
> No value below is estimated: the timestamps and counters are printed by
> `scripts/evidence-selfhealing.sh`.

## Environment

| Item | Value |
|---|---|
| Cluster | minikube, single node, Docker driver |
| Node | `minikube   Ready   control-plane   v1.37.0   192.168.49.2   Debian GNU/Linux 12 (bookworm)` |
| Deployment | `notifications-service` |
| Desired replicas | `2` |
| Namespace | `serviya` |
| Access from host | NodePort `30082` published on `127.0.0.1` (`minikube start --ports=30082:30082`) |

## Command

```bash
NODE_HOST=127.0.0.1 ./scripts/evidence-selfhealing.sh
```

The script polls the real authenticated endpoint every 200 ms while it deletes the Pod, so
continuity is measured instead of inferred from Pod readiness.

## Before

```text
NAME                    READY   UP-TO-DATE   AVAILABLE   AGE
notifications-service   2/2     2            2           18m

NAME                                     READY   STATUS    RESTARTS   AGE    IP
notifications-service-77d5cf7494-c5599   1/1     Running   0          15m    10.244.0.13
notifications-service-77d5cf7494-q6p97   1/1     Running   0          14m    10.244.0.15

NAME                          ADDRESSTYPE   PORTS   ENDPOINTS
notifications-service-lttxq   IPv4          8082    10.244.0.13,10.244.0.15
```

## Deletion

```text
pod "notifications-service-77d5cf7494-c5599" deleted from serviya namespace
```

## Reconciliation

```text
2026-12-08T16:54:40-05:00 readyReplicas=1/2
2026-12-08T16:54:43-05:00 readyReplicas=1/2
2026-12-08T16:54:45-05:00 readyReplicas=1/2
2026-12-08T16:54:47-05:00 readyReplicas=1/2
2026-12-08T16:54:50-05:00 readyReplicas=1/2
2026-12-08T16:54:52-05:00 readyReplicas=1/2
2026-12-08T16:54:54-05:00 readyReplicas=1/2
2026-12-08T16:54:56-05:00 readyReplicas=1/2
2026-12-08T16:54:59-05:00 readyReplicas=1/2
2026-12-08T16:55:01-05:00 readyReplicas=1/2
2026-12-08T16:55:03-05:00 readyReplicas=1/2
2026-12-08T16:55:05-05:00 readyReplicas=1/2
2026-12-08T16:55:08-05:00 readyReplicas=1/2
2026-12-08T16:55:10-05:00 readyReplicas=1/2
2026-12-08T16:55:12-05:00 readyReplicas=2/2
```

## After

```text
NAME                    READY   UP-TO-DATE   AVAILABLE   AGE
notifications-service   2/2     2            2           18m

notifications-service-77d5cf7494-hfkrb
notifications-service-77d5cf7494-q6p97

NAME                          ADDRESSTYPE   PORTS   ENDPOINTS
notifications-service-lttxq   IPv4          8082    10.244.0.15,10.244.0.22
```

## Measured table

| Measurement | Value |
|---|---|
| Pod deleted | `notifications-service-77d5cf7494-c5599` |
| Deletion timestamp | `2026-12-08T16:54:39-05:00` |
| Replacement Pod | `notifications-service-77d5cf7494-hfkrb` |
| Replacement Ready timestamp | `2026-12-08T16:55:10-05:00` (logged as `21:55:10Z` by the API) |
| Elapsed to `readyReplicas=2` | `33 s` (31 s until the replacement Pod was Ready) |

## Was the service usable during replacement?

The probe loop requested the real inbox (`GET /api/v1/notifications?page=0&size=20`) on the
Part A NodePort every 200 ms during the whole drill:

| Metric | Value |
|---|---|
| Requests during the drill | `100` |
| Non-200 responses | `0` |
| Availability | `100.00 %` |
| Probe interval | `200 ms` |

## Interpretation

The Deployment controller owns the desired state (`replicas: 2`). Deleting one Pod made
`readyReplicas` drop to `1/2`; the ReplicaSet created `notifications-service-77d5cf7494-hfkrb`,
whose readiness probe (`/actuator/health/readiness` on `:9090`) passed ~31 s later, and
`readyReplicas` returned to `2/2` at 33 s.

Because the Service routes only to Ready Pods, the surviving replica kept serving while the
replacement started: all 100 authenticated probes returned HTTP 200, so the measured
availability is 100 %. The 33 s includes JVM startup and the readiness probe's
`initialDelaySeconds: 30`; no request was lost during that window.
