# Part A — Self-healing evidence

> Fill the tables from the timestamped output of `scripts/evidence-selfhealing.sh`
> (`evidence/raw/selfhealing-*.log`). Do not fabricate values.

## Environment

| Item | Value |
|---|---|
| Cluster | minikube, single node, Docker driver |
| Node | `_<paste kubectl get nodes output>_` |
| Deployment | `notifications-service` |
| Desired replicas | `2` |
| Namespace | `serviya` |

## Command

```bash
./scripts/evidence-selfhealing.sh
```

## Before

```text
kubectl -n serviya get deployment notifications-service -o wide
# <paste>

kubectl -n serviya get pods -l app=notifications-service -o wide
# <paste>

kubectl -n serviya get endpointslice -l kubernetes.io/service-name=notifications-service -o wide
# <paste>
```

## Deletion

```text
kubectl -n serviya delete pod <ACTUAL_POD_NAME>
# <paste>
```

## Reconciliation

```text
kubectl -n serviya get pods -l app=notifications-service --watch
# <paste the replacement Pod reaching Running/Ready>
```

## After

```text
kubectl -n serviya get deployment notifications-service -o wide
# <paste readyReplicas=2>

kubectl -n serviya get endpointslice -l kubernetes.io/service-name=notifications-service -o wide
# <paste two endpoints>
```

## Measured table

| Measurement | Value |
|---|---|
| Pod deleted | `_<name>_` |
| Deletion timestamp | `_<ISO-8601>_` |
| Replacement Pod | `_<name>_` |
| Replacement Ready timestamp | `_<ISO-8601>_` |
| Elapsed to `readyReplicas=2` | `_<seconds>_` |

## Was the service usable during replacement?

Run a probe loop against the real endpoint and report the result, rather than equating Pod readiness
with continuity.

```bash
# The token is issued by the gateway; the probe targets the Part A NodePort directly.
TOKEN=$(BASE=http://$(minikube ip):30080 ./scripts/create-test-user.sh 2>/dev/null | tail -1)
while true; do
  curl -s -o /dev/null -w "%{http_code} %{time_total}\n" \
    -H "Authorization: Bearer $TOKEN" \
    "http://$(minikube ip):30082/api/v1/notifications?page=0&size=20"
  sleep 0.2
done
```

| Metric | Value |
|---|---|
| Requests during the drill | `_<n>_` |
| Non-200 responses | `_<n>_` |
| Availability | `_<%>_` |

## Interpretation

_Briefly explain: the Service only routes to Ready Pods, so with 2 replicas the surviving Pod keeps
serving while the ReplicaSet creates the replacement. If any request failed, explain why (e.g. the
probe hit the terminating Pod during the readiness window)._
