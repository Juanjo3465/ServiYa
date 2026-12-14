# Part A — Scaling evidence

> Generated from `evidence/raw/scaling-20261208-165520.log` produced by
> `scripts/evidence-scaling.sh` on the lab machine.

## Command

```bash
./scripts/evidence-scaling.sh          # 2 -> 4 -> 2
```

## Before (normal state)

```text
NAME                    READY   UP-TO-DATE   AVAILABLE   AGE
notifications-service   2/2     2            2           18m

NAME                                     READY   STATUS    RESTARTS   AGE    IP
notifications-service-77d5cf7494-hfkrb   1/1     Running   0          41s    10.244.0.22
notifications-service-77d5cf7494-q6p97   1/1     Running   0          15m    10.244.0.15

NAME                          ADDRESSTYPE   PORTS   ENDPOINTS
notifications-service-lttxq   IPv4          8082    10.244.0.15,10.244.0.22
```

## Scale to 4

```text
$ kubectl -n serviya scale deployment notifications-service --replicas=4
deployment.apps/notifications-service scaled
Waiting for deployment "notifications-service" rollout to finish: 2 of 4 updated replicas are available...
Waiting for deployment "notifications-service" rollout to finish: 3 of 4 updated replicas are available...
deployment "notifications-service" successfully rolled out
ready in 32 s
readyReplicas=4

NAME                                     READY   STATUS    RESTARTS   AGE    IP
notifications-service-77d5cf7494-bc5mw   1/1     Running   0          32s    10.244.0.23
notifications-service-77d5cf7494-bw8pl   1/1     Running   0          32s    10.244.0.24
notifications-service-77d5cf7494-hfkrb   1/1     Running   0          74s    10.244.0.22
notifications-service-77d5cf7494-q6p97   1/1     Running   0          15m    10.244.0.15

NAME                          ADDRESSTYPE   PORTS   ENDPOINTS
notifications-service-lttxq   IPv4          8082    10.244.0.15,10.244.0.22,10.244.0.23 + 1 more...
```

## Restore to 2

```text
$ kubectl -n serviya scale deployment notifications-service --replicas=2
deployment.apps/notifications-service scaled
deployment "notifications-service" successfully rolled out
restored in 1 s
readyReplicas=2

NAME                                     READY   STATUS        RESTARTS   AGE
notifications-service-77d5cf7494-bc5mw   1/1     Terminating   0          33s
notifications-service-77d5cf7494-bw8pl   1/1     Terminating   0          33s
notifications-service-77d5cf7494-hfkrb   1/1     Running       0          75s
notifications-service-77d5cf7494-q6p97   1/1     Running       0          15m

NAME                          ADDRESSTYPE   PORTS   ENDPOINTS
notifications-service-lttxq   IPv4          8082    10.244.0.15,10.244.0.22
```

## Measured table

| Transition | Requested | Reached | Elapsed |
|---|---|---|---|
| Normal → scale up | 4 | 4 | 32 s |
| Scale up → normal | 2 | 2 | 1 s |

Endpoint count followed the Ready count: 2 → 4 → 2.

## Interpretation

The Deployment controller creates or removes Pods until `status.readyReplicas` equals the requested
count. Scaling **2 → 4** took **32 s**: two new Pods were scheduled, started the JVM, passed the
readiness probe (`/actuator/health/readiness` on `:9090`) and only then appeared in the
`EndpointSlice` (4 endpoints), which is why no traffic reached a starting Pod.

Scaling **4 → 2** reported `readyReplicas=2` after **1 s**; the two removed Pods stayed in
`Terminating` state briefly while their endpoints were withdrawn, and the `EndpointSlice` went back
to the two surviving Pods. The asymmetry (32 s up vs 1 s down) is expected: scaling up waits for
readiness, scaling down only waits for the desired count to be observed.
