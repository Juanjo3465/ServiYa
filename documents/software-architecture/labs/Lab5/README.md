# Lab 05 — Performance & Scalability (Load Balancer)

Course: Software Architecture · 2026-II
Project: **ServiYa**
Selected pattern: **Load Balancer**
Target of the study: the `notifications-service` tier, reached through the API gateway.

> This README is the technical guide required by the lab. Measured values live in
> [`evidence/results.md`](evidence/results.md); raw JMeter `.jtl` files go in
> [`evidence/raw/`](evidence/raw/). Never replace blanks with invented numbers.

---

## 1. Team information

| Member | Role |
|---|---|
| Juan Jose Sanchez Mora |
| Cristian David Arcia Quintero |
| Ana Sofia Rodriguez Neira | 
| Fabian Andres Rozo Rodriguez | 

- **Project:** ServiYa
- **Selected pattern:** Load Balancer
- **Component under test:** `notifications-service` (real project component extracted from the monolith)

---

## 2. Architectural view

See [`diagrams/before-after.md`](diagrams/before-after.md).

| | Before | After |
|---|---|---|
| Instances | `notifications-service` ×1 | `notifications-service` ×3 |
| Distribution | none (single backend) | Kubernetes `Service` distributes L4 connections |
| Endpoint | `http://<node>:30080/api/v1/notifications` | same request semantics |
| Introduced infrastructure | — | extra replicas + `Service`/kube-proxy balancing |

The request path is real project functionality:

```
JMeter → API gateway (:30080, NodePort)
       → notifications-service Service (:8082)
       → one of the Ready Pods
       → mysql-notifications
```

---

## 3. Pattern and tactic

**Load Balancer.** Maintain multiple copies of the service and distribute requests across them.
Associated tactic: *manage resources / increase efficiency*.

- **Mechanism:** the Kubernetes `Service` is a stable virtual IP/DNS. `kube-proxy` programs
  iptables rules so a connection to the Service IP is DNAT'd to one endpoint from the
  `EndpointSlice`. Only Pods whose readiness probe passes are endpoints.
- **Balancing algorithm:** k3s/minikube uses kube-proxy in iptables mode. Selection is
  statistical/random per connection, not strict round-robin; over a sustained load test the
  distribution converges. (IPVS mode would allow explicit `rr`/`lc`.)
- **Health checks:** readiness probe `GET /actuator/health` on port `9090`; unready Pods leave the
  endpoint list.
- **Session affinity:** none. The endpoint is a stateless read, so no session is required.
- **Limitations:** the shared MySQL is a single downstream dependency; adding replicas does not
  scale the database. The gateway is a single entry in this lab and can become a bottleneck. More
  instances consume memory/CPU, and the balancer itself is an extra hop.

---

## 4. Six-part quality scenario

| Element | Definition |
|---|---|
| **Source** | Automated JMeter clients |
| **Stimulus** | Authenticated `GET /api/v1/notifications` at 1, 50, 200, 500 concurrent users |
| **Artifact** | `notifications-service` behind the Kubernetes `Service`, through the gateway |
| **Environment** | Normal operation → rising load; same host/cluster for before and after |
| **Response** | The `Service` distributes requests across the available replicas |
| **Response measure** | p95 latency ≤ 500 ms at 200 users, error rate < 1 %, and throughput increases with replicas without proportional latency growth |

These are **team targets**; adjust them to the group's quality scenario and state the change. The
lab's example thresholds are illustrative, not universal.

---

## 5. Implementation steps

### 5.1 Prerequisites

- minikube + kubectl (see `documents/software-architecture/labs/Lab6/README.md`).
- Apache JMeter 5.6.x on the host (not inside the cluster).
- The minimal stack from `k8s/` running.
- A real user/token: `./scripts/create-test-user.sh`.

### 5.2 Change sequence

```bash
# 0) stack up
./scripts/apply-minikube.sh

# 1) baseline: single instance
kubectl -n serviya scale deployment notifications-service --replicas=1
kubectl -n serviya rollout status deployment notifications-service

# 2) before runs
for n in 1 50 200 500; do
  rm -rf documents/software-architecture/labs/Lab5/evidence/report-before-$n
  jmeter -n -t documents/software-architecture/labs/Lab5/tests/performance/lb-flow.jmx \
    -Jthreads=$n -Jramp=10 -Jduration=60 \
    -Jhost=$(minikube ip) -Jport=30080 \
    -Jemail=lab5.user@example.com -Jpassword='Password123!' \
    -l documents/software-architecture/labs/Lab5/evidence/raw/before-$n.jtl \
    -e -o documents/software-architecture/labs/Lab5/evidence/report-before-$n
done

# 3) pattern: three instances behind the Service
kubectl -n serviya scale deployment notifications-service --replicas=3
kubectl -n serviya rollout status deployment notifications-service

# 4) after runs (identical settings)
for n in 1 50 200 500; do
  rm -rf documents/software-architecture/labs/Lab5/evidence/report-after-$n
  jmeter -n -t documents/software-architecture/labs/Lab5/tests/performance/lb-flow.jmx \
    -Jthreads=$n -Jramp=10 -Jduration=60 \
    -Jhost=$(minikube ip) -Jport=30080 \
    -Jemail=lab5.user@example.com -Jpassword='Password123!' \
    -l documents/software-architecture/labs/Lab5/evidence/raw/after-$n.jtl \
    -e -o documents/software-architecture/labs/Lab5/evidence/report-after-$n
done

# 5) table + charts
python3 scripts/plot-results.py
```

### 5.3 Cleanup

```bash
kubectl -n serviya scale deployment notifications-service --replicas=2
```

---

## 6. Configuration / code excerpts

- **JMeter plan:** [`tests/performance/lb-flow.jmx`](tests/performance/lb-flow.jmx)
  - `setUp Thread Group` logs in once and exports the token to a JMeter property.
  - The load Thread Group uses `${__P(threads)}`, `${__P(ramp)}`, `${__P(duration)}`, so the same
    `.jmx` is reused for every level and for before/after.
  - Credentials are **not** embedded: pass `-Jemail` and `-Jpassword`. A login Response Assertion
    fails the setUp if authentication breaks.
  - `Authorization: Bearer ${__P(token)}`; a Response Assertion requires HTTP 200 on every sample.
  - `-e -o` writes the JMeter HTML report into a fresh directory; the Summary Report listener is
    included but disabled (enable it in the GUI only for low-load inspection).
- **Kubernetes Service:** [`k8s/apps/notifications-service.yaml`](../../../../k8s/apps/notifications-service.yaml)
  - `selector: app=notifications-service`
  - `type: NodePort`, `nodePort: 30082`
  - readiness/liveness on `/actuator/health` (port `9090`) — this is the health check the balancer
    effectively uses.
- **Gateway:** [`k8s/apps/gateway-active.yaml`](../../../../k8s/apps/gateway-active.yaml)
  - `RATE_LIMIT_ENABLED=false` for this lab: the selected pattern is Load Balancer, not Throttling,
    so 429s must not contaminate the result.
- **Decision alternative:** a service mesh (Linkerd/Istio) would add mTLS and richer telemetry, but
  it is a different pattern and adds sidecar latency/operational cost. We deliberately chose the
  simpler L4 Kubernetes `Service` so the measured effect is attributable to replication + balancing.

---

## 7. Load-testing method

| Item | Value |
|---|---|
| Functionality | `GET /api/v1/notifications?page=0&size=20` (real authenticated inbox) |
| Tool | Apache JMeter 5.6.x, headless (`-n`) |
| Load levels | 1, 50, 200, 500 threads |
| Ramp-up | 10 s (gradual, not the 1 s sharp ramp) |
| Steady duration | 60 s |
| Repeats | 1 run per level (limitation stated; 3 repeats recommended by the lab when feasible) |
| Warm-up | first requests of each run act as warm-up; JVM/DB already warm from preceding levels |
| Load generator | JMeter on the host; same host as minikube (test-independence limitation) |
| State control | same user/token; read-only endpoint; no writes |
| Baseline vs after | identical `.jmx`, identical levels, identical duration; only replicas change |

**Limitation:** the lab prefers JMeter on a separate machine. Here it runs on the same host as
minikube, so CPU contention between the load generator and the cluster may cap throughput. This is
declared, and the before/after comparison remains fair because both phases use the same setup.

---

## 8. Results

Fill [`evidence/results.md`](evidence/results.md) from `scripts/plot-results.py`.

Required artifacts:

- table with Avg latency, p95 latency, Throughput, Error rate for before/after × 1/50/200/500;
- `charts/latency-vs-users.png`;
- `charts/throughput-vs-users.png`;
- knee conclusion.

**Knee analysis:** identify the concurrency where latency grows disproportionately or throughput
flattens. If the tested levels do not bracket a knee, say so explicitly and add an intermediate
level rather than inventing one.

---

## 9. Discussion

_Complete after the measurements._ Separate observation from inference:

- What improved (throughput, p95) and by how much?
- What regressed (resource use, tail latency, DB contention)?
- Why: the Service distributes connections, but the shared MySQL remains a single dependency.
- Where is the bottleneck now? (gateway, notifications CPU, MySQL, load generator)
- What would the service mesh or throttling pattern change in this curve?

---

## 10. Recommendations

1. **Scale the actual bottleneck, not just the front tier.** If the MySQL query is the limit, more
   notification replicas will flatten throughput; add indexes/read replicas or a cache before
   adding instances.
2. **Run JMeter on a separate machine and repeat each level at least 3 times.** Same-host load
   generation hides the real capacity ceiling and adds variance to the knee.
3. **Keep the same request semantics and warm-up across before/after.** Changing users, data, or
   ramp between phases invalidates the comparison.
