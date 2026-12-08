# Kubernetes manifests — Lab 05 / Lab 06

Minimal stack for the two labs. It deploys **real project components**, not a sample app.

## What is deployed

| Workload | Replicas | Purpose |
|---|---|---|
| `mysql-serviya` | 1 | monolith schema (init SQL ConfigMap) |
| `mysql-notifications` | 1 | notifications schema (Flyway) |
| `rabbitmq` | 1 | event bus for notifications |
| `backend` | 1 | JWT issuer/JWKS + login (monolith) |
| `notifications-service` | **2** | Lab 06 Part A workload (NodePort 30082) |
| `gateway-active` | 1 | serving role (Lab 06 Part B) |
| `gateway-spare` | 1 | warm spare, not selected by the Service |
| `gateway` (Service) | — | NodePort 30080, selector `role=active` |

Not deployed: chat, frontend, MinIO, Redis, the remaining monolith databases. The labs do not need
them. Redis is intentionally omitted: the gateway's `min_iat` check is fail-open and rate limiting
is disabled for Lab 05. This is documented in the guides.

## Prerequisites

- Docker
- minikube
- kubectl
- python3 + PyYAML

## Apply

```bash
./scripts/apply-minikube.sh
```

Or manually:

```bash
minikube start --driver=docker --cpus=4 --memory=8192
docker build -t serviya-backend:latest backend/serviya
docker build -t serviya-gateway:latest backend/api-gateway
docker build -t serviya-notifications-service:latest backend/notifications-service
minikube image load serviya-backend:latest
minikube image load serviya-gateway:latest
minikube image load serviya-notifications-service:latest

kubectl apply -f k8s/namespace.yaml
python3 scripts/generate-secrets.py
kubectl apply -f k8s/secrets.yaml
kubectl apply -k k8s/
```

## Access

```bash
minikube ip
# gateway:        http://<ip>:30080
# notifications:  http://<ip>:30082
```

Create a real user and token:

```bash
BASE=http://$(minikube ip):30080 ./scripts/create-test-user.sh
```

## Lab 06 operations

```bash
# Part A
./scripts/evidence-selfhealing.sh
./scripts/evidence-scaling.sh

# Part B (two terminals)
./scripts/failover-watch.sh
kubectl -n serviya scale deployment gateway-active --replicas=0
./scripts/failback.sh
```

## Notes / limitations

- minikube is **single-node**; redundancy is Pod-level, not node-level. Stated in the guide.
- `backend` stays at 1 replica because its uploads volume is `ReadWriteOnce`. The 2-replica
  requirement is satisfied by `notifications-service`.
- `k8s/secrets.yaml` is generated from `.env` and is git-ignored. Never commit it.
- RabbitMQ runs as uid 999 (`runAsUser`/`fsGroup`) to avoid the `.erlang.cookie` permission issue
  described in `docker-compose.yml`.
- If you rebuild an image, load it again and restart the Deployment:
  `kubectl -n serviya rollout restart deploy/backend deploy/gateway-active deploy/gateway-spare deploy/notifications-service`.
