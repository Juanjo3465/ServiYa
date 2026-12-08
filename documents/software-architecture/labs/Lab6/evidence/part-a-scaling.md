# Part A — Scaling evidence

> Fill the tables from `evidence/raw/scaling-*.log` produced by `scripts/evidence-scaling.sh`.

## Command

```bash
./scripts/evidence-scaling.sh          # 2 -> 4 -> 2
```

## Before (normal state)

```text
kubectl -n serviya get deployment notifications-service -o wide
# <paste replicas=2, readyReplicas=2>

kubectl -n serviya get pods -l app=notifications-service -o wide
# <paste two Pods>
```

## Scale to 4

```text
kubectl -n serviya scale deployment notifications-service --replicas=4
kubectl -n serviya rollout status deployment notifications-service
# <paste>

kubectl -n serviya get pods -l app=notifications-service -o wide
# <paste four Running/Ready Pods>
```

## Restore to 2

```text
kubectl -n serviya scale deployment notifications-service --replicas=2
kubectl -n serviya rollout status deployment notifications-service
# <paste>

kubectl -n serviya get deployment notifications-service -o wide
# <paste replicas=2, readyReplicas=2>
```

## Measured table

| Transition | Requested | Reached | Elapsed |
|---|---|---|---|
| Normal → scale up | 4 | `_<n>_` | `_<seconds>_` |
| Scale up → normal | 2 | `_<n>_` | `_<seconds>_` |

## Interpretation

_The Deployment controller creates/removes Pods until `status.readyReplicas` equals the requested
count. The Service EndpointSlice grows/shrinks accordingly. State whether the new Pods passed their
readiness probes before being added to the endpoints._
