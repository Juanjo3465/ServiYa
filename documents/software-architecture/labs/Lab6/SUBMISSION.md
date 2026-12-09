# Lab 06 — Submission

Course: Software Architecture · 2026-II
Project: **ServiYa** — services marketplace
Part A: **Kubernetes Cluster Pattern** (self-healing + scaling)
Part B: **Passive Redundancy / Warm Spare** on the API gateway
Branch: `lab05-06-submission`
Pull request: `https://github.com/Juanjo3465/ServiYa/pull/PENDING`

## Team

| Member |
|---|
| Juan José Sánchez Mora |
| Cristian David Arcia Quintero |
| Ana Sofía Rodríguez Neira |
| Fabián Andrés Rozo Rodríguez |

## Deliverables

| Requirement | Artifact |
|---|---|
| Technical guide | [`README.md`](README.md) — cluster type, manifests, commands, Part A/Part B scenarios |
| Architecture | [`diagrams/view-a-cluster.md`](diagrams/view-a-cluster.md), [`diagrams/view-b-redundancy.md`](diagrams/view-b-redundancy.md) |
| Evidence | [`evidence/part-a-selfhealing.md`](evidence/part-a-selfhealing.md), [`evidence/part-a-scaling.md`](evidence/part-a-scaling.md), [`evidence/part-b-failover.md`](evidence/part-b-failover.md), [`evidence/raw/`](evidence/raw/) |
| Results | Measured tables inside the three evidence files |
| Discussion | [`README.md` §9](README.md#9-discussion-and-recommendations) |
| Recommendations | [`README.md` §9](README.md#9-discussion-and-recommendations) (three, at least two required) |
| Code / configuration | `k8s/apps/notifications-service.yaml`, `gateway-active.yaml`, `gateway-spare.yaml`, `gateway-service.yaml`, `k8s/infra/`, `scripts/` |
| Test plan | Lab 05's `.jmx` is included in the same PR; Lab 06 is command/drill based by design |

## Architecture

- **Part A — Cluster:** `notifications-service` ×2 behind a `Service` (NodePort 30082); only Ready Pods
  are endpoints; the ReplicaSet recreates a deleted Pod (self-healing) and follows replica changes.
- **Part B — Warm Spare:** `gateway-active` (`role=active`) is the only role in the `gateway` Service;
  `gateway-spare` (`role=spare`) runs Ready but receives no traffic. Promotion is one atomic selector
  patch to `role=spare`; failback is manual.
- Full views: [`view-a-cluster.md`](diagrams/view-a-cluster.md), [`view-b-redundancy.md`](diagrams/view-b-redundancy.md).

## Test method (and documented changes)

- **Self-healing:** delete one live `notifications-service` Pod while an authenticated probe hits the
  Service every 200 ms; record deletion/Ready timestamps and availability.
- **Scaling:** 2 → 4 → 2 replicas; record time to the requested Ready count and EndpointSlice size.
- **Failover:** probe the public route `GET /api/v1/services` every second; after 3 consecutive
  non-200 responses patch the Service selector to `role=spare`; keep probing for 600 s.
- **Adaptations:** NodePorts published with `minikube start --ports=...` and accessed via `127.0.0.1`;
  readiness/liveness use `/actuator/health/readiness` and `/actuator/health/liveness` with health groups
  that exclude the optional `redis-coord` indicator; explicit `RABBITMQ_PORT=5672` (service-link
  collision); failover probes a public route because JWKS is deliberately not public at the edge.
- **Fault injection and failback are manual**; detection and promotion are automated. The drill's
  availability is measured over a defined 600 s window; the outage interval is reported separately.

## Results

| Drill | Measurement |
|---|---|
| Self-healing | Pod deleted `2026-12-08T16:54:39-05:00`; replacement Ready `16:55:10`; `readyReplicas=2` at `16:55:12` → **33 s**; probe **100/100 HTTP 200 → 100 % availability** |
| Scaling | 2 → 4 in **32 s** (4 EndpointSlice endpoints), 4 → 2 in **1 s** (back to 2 endpoints) |
| Failover | Fault `16:56:15`; first failed probe `16:56:16`; detection + promotion `16:56:19`; first 200 `16:56:21` → **RTO 6 s** (4 s from the watcher's own fault observation), target ≤ 15 s |
| Failover availability | 528 probes, 3 non-200 → **99.43 %** over the 600 s window, target ≥ 99 % |
| Failback | Manual `17:07:09`; selector back to `role=active`; public route `200` |

## Discussion (summary)

The Service routes only to Ready Pods, so deleting one of two replicas kept the inbox available
(100 % of probes) while the ReplicaSet rebuilt the Pod in 33 s. The warm spare was already Running and
Ready with the same image and configuration, so promotion did not wait for startup: RTO 6 s and 99.43 %
availability. The deployment controller recreating a Pod is self-healing (Part A), not the spare
pattern (Part B). The single-node cluster limits this to Pod-level redundancy; failback is manual to
avoid flapping.

## Recommendations

1. **Make the spare's readiness meaningful.** Include downstream connectivity (JWKS, backend) in the
   readiness decision; a Ready spare that cannot reach its dependencies fails immediately after promotion.
2. **Automate failback with hysteresis.** Require N consecutive healthy probes before returning traffic
   to the active role, to avoid flapping between roles.
3. **Use a real controller in production.** Replace the lab watcher (HTTP probe + `kubectl patch`) with
   a Kubernetes Operator or a service-mesh failover policy.

## Pull request compliance

The open pull request contains:

- [x] code/configuration (Kubernetes manifests for the cluster, active/spare, Service, infra; scripts)
- [x] `README.md` (technical guide, architecture views, evidence index, discussion, recommendations)
- [x] appropriate evidence (three filled evidence files and timestamped raw logs)
- [x] Lab 05 `.jmx` test plan in the same PR

**Complete PR URL:** `https://github.com/Juanjo3465/ServiYa/pull/PENDING`
