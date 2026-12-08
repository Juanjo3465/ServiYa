# Lab 06 — Reliability (Kubernetes Cluster Pattern + Warm Spare)

Course: Software Architecture · 2026-II
Project: **ServiYa** — marketplace platform (Spring Boot modular monolith + extracted services)
Selected redundancy pattern: **Passive Redundancy / Warm Spare** on the API gateway.

> This guide is the technical README required by the lab. It covers **Part A** (Kubernetes
> Cluster Pattern with self-healing and scaling) and **Part B** (Warm Spare failover).
> Raw command output lives in [`evidence/`](evidence/) and is produced by the scripts in
> [`scripts/`](../../../../scripts/).

---

## 1. Team information

| Member |
|---|
| Juan José Sánchez Mora |
| Cristian David Arcia Quintero |
| Fabián Andrés Rozo Rodríguez |
| Ana Sofía Rodríguez Neira |

- **Project:** ServiYa
- **Selected Part B pattern:** Passive Redundancy (**Warm Spare**)
- **Cluster:** minikube (single node, Docker driver), local deployment
- **Namespace:** `serviya`

---

## 2. Architectural views

- **View A — Cluster:** [`diagrams/view-a-cluster.md`](diagrams/view-a-cluster.md)
- **View B — Redundancy:** [`diagrams/view-b-redundancy.md`](diagrams/view-b-redundancy.md)

Both views are Mermaid sources so they render on GitHub and can be exported to PNG for the PDF.

---

## 3. Part A — Pattern and cluster type

### 3.1 Pattern

**Cluster Pattern**: a group of managed instances acting as one logical service. Kubernetes
provides the three mechanics the lab asks for:

| Mechanic | Kubernetes object | What it does here |
|---|---|---|
| Desired-state reconciliation | `Deployment` | keeps `notifications-service` at 2 Ready replicas |
| Service discovery | `Service` | stable DNS `notifications-service` + NodePort `30082` |
| Recovery | `ReplicaSet` controller | replaces a deleted Pod automatically |

The deployed component is **real project code**: `backend/notifications-service` (the first
service extracted from the monolith), not a sample app.

### 3.2 Cluster type

**Active/Active (High Performance).** Both `notifications-service` replicas are Ready and both are
in the Service `EndpointSlice`; a request can be served by either one. This is verified by the
EndpointSlice output in the evidence.

Limitation of the local setup: minikube is a **single-node** cluster. The redundancy is therefore
**Pod-level**, not node-level. Losing the node loses every Pod; horizontal Pod redundancy protects
against process/Pod failure, which is exactly what Part A demonstrates. The lab allows a local
cluster, and this limitation is stated explicitly rather than hidden.

> This is **not** labelled Active/Passive. Kubernetes replacing a Pod is self-healing, not a spare
> pattern; Part B handles the explicit active/spare relationship.

---

## 4. Part A — Implementation

### 4.1 Manifests

| File | Purpose |
|---|---|
| [`k8s/apps/notifications-service.yaml`](../../../../k8s/apps/notifications-service.yaml) | `Deployment` (`replicas: 2`) + `Service` (`NodePort 30082`) |
| [`k8s/infra/mysql-notifications.yaml`](../../../../k8s/infra/mysql-notifications.yaml) | service-owned database (Flyway schema) |
| [`k8s/infra/rabbitmq.yaml`](../../../../k8s/infra/rabbitmq.yaml) | event bus consumed by notifications |
| [`k8s/apps/backend.yaml`](../../../../k8s/apps/backend.yaml) | JWT issuer / JWKS used by the resource server |
| [`k8s/apps/gateway-active.yaml`](../../../../k8s/apps/gateway-active.yaml) | entry point, also used in Part B |

Consequential parameters:

- `replicas: 2` — normal condition required by the lab.
- `readinessProbe` / `livenessProbe` on `/actuator/health/readiness` and `/actuator/health/liveness`
  (management port `9090`). The probe groups exclude the optional `redis-coord` health indicator,
  which is DOWN in this minimal stack; only Ready Pods
  enter the `EndpointSlice`, so a starting Pod does not receive traffic.
- `resources.requests/limits` — 100m/384Mi request, 1 CPU/768Mi limit.
- `Service.type: NodePort`, `nodePort: 30082` — external client entry, as allowed by the lab.

### 4.2 Commands

```bash
# 0) local secrets (required: the backend aborts with empty JWT/encryption keys)
cp .env.example .env            # fill JWT_*, ENCRYPTION_KEY, NOTIFICATIONS_PAYLOAD_KEY, DB/RabbitMQ passwords
python3 scripts/generate-secrets.py

# 1) cluster + stack
minikube start --driver=docker --cpus=4 --memory=7168 \
  --ports=30080:30080 --ports=30082:30082
kubectl config use-context minikube
kubectl apply -f k8s/namespace.yaml
kubectl apply -f k8s/secrets.yaml
kubectl apply -k k8s/

kubectl -n serviya get nodes -o wide
kubectl -n serviya get deployment,replicaset,pods,services -o wide
kubectl -n serviya get endpointslice -l kubernetes.io/service-name=notifications-service -o wide
```

> **Windows / Docker Desktop:** the node IP is not reachable from the host, so `--ports`
> publishes both NodePorts on `127.0.0.1`. Use `127.0.0.1` instead of `$(minikube ip)` below,
> and run the scripts from **Git Bash** (or WSL). On Linux the same commands work unchanged.
> `scripts/apply-minikube.sh` already starts minikube with these ports.

Create a real user and token for the routing test. **Register/login go through the gateway
(:30080); the Part A Service is the direct NodePort (:30082):**

```bash
TOKEN=$(BASE=http://$(minikube ip):30080 ./scripts/create-test-user.sh | tail -1)
curl -s -o /dev/null -w '%{http_code}\n' \
  -H "Authorization: Bearer $TOKEN" \
  "http://$(minikube ip):30082/api/v1/notifications?page=0&size=20"
```

---

## 5. Part A — Evidence

Scripts write timestamped logs to [`evidence/raw/`](evidence/raw/).

### 5.1 Self-healing (delete one live Pod)

```bash
./scripts/evidence-selfhealing.sh
```

Captured in [`evidence/part-a-selfhealing.md`](evidence/part-a-selfhealing.md). It records:

- the Pod that was deleted and its deletion timestamp;
- the replacement Pod name and the time until `readyReplicas = 2`;
- the `EndpointSlice` before and after;
- elapsed time to restore the desired count.

### 5.2 Scaling (change desired replicas)

```bash
./scripts/evidence-scaling.sh          # 2 -> 4 -> 2
```

Captured in [`evidence/part-a-scaling.md`](evidence/part-a-scaling.md): desired count, Ready count,
pods scheduled, and elapsed time to reach the requested count.

### 5.3 Was the service usable during replacement?

The evidence includes a probe loop against the real endpoint. Because the Service only routes to
Ready Pods, deleting one of two replicas leaves the other serving. The result is reported as
**failed requests / total requests**, not inferred from Pod readiness alone.

---

## 6. Part B — Pattern and six-part reliability scenario

### 6.1 Pattern

**Passive Redundancy — Warm Spare.**

```
                 ┌──────────────────────────────┐
external client ─┤ Service gateway              │ selector: app=gateway, role=active
                 └───────────────┬──────────────┘
                                 │
                 ┌───────────────┴───────────────┐
                 ▼                               ▼
        gateway-active (role=active)     gateway-spare (role=spare)
        serving traffic                  Running + Ready, NOT in EndpointSlice
```

The spare is a **warm** standby: it is already running with the same image, `Secret` and
`ConfigMap` (identical configuration), so promotion does not wait for image pull or JVM startup.
It is **not** in the Service endpoints until the selector is patched. That is what distinguishes
it from "two ordinary replicas".

**State handling:** the gateway is stateless — it holds only routing configuration, which is
identical in both roles and injected from the same Kubernetes objects. There is no durable state to
replicate, so state divergence is **N/A** (the lab explicitly allows justifying N/A). Durable state
lives in the backend and MySQL, which are not part of this failover unit.

### 6.2 Six-part scenario

| Element | Definition |
|---|---|
| **Source** | Operator-induced failure / process loss |
| **Stimulus** | `kubectl scale deploy/gateway-active --replicas=0` (the active role disappears) while a 1 req/s probe runs |
| **Artifact** | `gateway-active` Deployment and the `gateway` Service (`role=active`) |
| **Environment** | Normal operation, single-node minikube, lab stack running |
| **Response** | The watcher observes 3 consecutive non-200 responses, patches the Service selector to `role=spare`; the warm spare starts receiving traffic |
| **Response measure** | **RTO ≤ 15 s** (fault → first HTTP 200 from the spare), **availability ≥ 99 %** during the drill, **0 configuration divergence**, state loss N/A |

The target is a lab target, not a production SLO. Measured values are recorded in
[`evidence/part-b-failover.md`](evidence/part-b-failover.md).

The probe targets the public route `GET /api/v1/services` (gateway → backend); `/.well-known/jwks.json`
is deliberately not public at the edge. The watcher times the fault by polling
`deployment/gateway-active .spec.replicas`, so the RTO is not inferred from probe timing, and it keeps
probing for 600 s after the first 200 (`POST_SUCCESS_SECONDS`) so availability can be reported over a
defined window as well as over the outage interval.

---

## 7. Part B — Implementation

| File | Purpose |
|---|---|
| [`k8s/apps/gateway-active.yaml`](../../../../k8s/apps/gateway-active.yaml) | active role (`role=active`) |
| [`k8s/apps/gateway-spare.yaml`](../../../../k8s/apps/gateway-spare.yaml) | warm spare (`role=spare`) |
| [`k8s/apps/gateway-service.yaml`](../../../../k8s/apps/gateway-service.yaml) | Service selector `role=active` |
| [`scripts/failover-watch.sh`](../../../../scripts/failover-watch.sh) | fault detector + promotion |
| [`scripts/failback.sh`](../../../../scripts/failback.sh) | manual restoration |

Promotion is a single atomic patch:

```bash
kubectl -n serviya patch svc gateway --type=merge \
  -p '{"spec":{"selector":{"app":"gateway","role":"spare"}}}'
```

The watcher automates **detection and promotion**; the **fault injection** and the **failback** are
manual operator actions. This distinction is stated explicitly, as the lab requires.

### 7.1 Drill

Terminal A:

```bash
# Windows/Docker: URL=http://127.0.0.1:30080/api/v1/services
./scripts/failover-watch.sh
```

Terminal B (inject the fault):

```bash
kubectl -n serviya scale deployment gateway-active --replicas=0
```

The watcher prints the fault/detection/promotion/first-success timestamps, RTO, probe counts and both
availability windows, then keeps probing for `POST_SUCCESS_SECONDS` (default 600 s) before exiting.

After the first successful response, restore:

```bash
./scripts/failback.sh
```

---

## 8. Part B — Evidence

[`evidence/part-b-failover.md`](evidence/part-b-failover.md) records:

- timestamps: fault injection, detection, promotion, first successful response;
- the Service selector and `EndpointSlice` before/after;
- failed requests during the gap and availability;
- the spare's resource usage;
- state correctness: N/A (stateless), with the justification above;
- the manual failback.

---

## 9. Discussion and recommendations

**Limitations**

- Single-node minikube: Pod-level redundancy only; no host-level fault tolerance.
- The gateway is stateless, so the drill measures availability, not data consistency.
- Manual fault injection and manual failback; automatic failback was deliberately not implemented.
- The watcher is a lab-grade detector (HTTP probing + `kubectl patch`), not a production
  controller/operator.

**Recommendations**

1. **Make the spare's readiness meaningful.** A warm spare is only useful if its readiness probe
   reflects the real dependency set. In production, include downstream connectivity (JWKS, backend)
   in the readiness decision; otherwise a Ready spare can fail immediately after promotion.
2. **Automate failback with hysteresis.** Promotion is easy; flapping between roles is the real risk.
   Require N consecutive healthy probes before returning traffic to the active role.
3. **Use a real controller for production.** The watcher demonstrates the semantics; a Kubernetes
   Operator or a service-mesh failover policy is the production-grade replacement.
