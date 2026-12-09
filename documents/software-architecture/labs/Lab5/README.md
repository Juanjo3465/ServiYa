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

| Member |
|---|
| Juan José Sánchez Mora |
| Cristian David Arcia Quintero |
| Ana Sofía Rodríguez Neira |
| Fabián Andrés Rozo Rodríguez |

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
- **Health checks:** readiness probe `GET /actuator/health/readiness` (liveness on
  `/actuator/health/liveness`) on port `9090`; unready Pods leave the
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
- A local `.env` with the real values (see step 0 below), plus `jq` for the helper scripts.
- A real user/token: `./scripts/create-test-user.sh`.

### 5.1.1 Step 0 — local `.env` (required)

`scripts/generate-secrets.py` reads the repository `.env`; without it every Deployment
starts with placeholders and the backend aborts (`JWT_PRIVATE_KEY`, `ENCRYPTION_KEY`).

```bash
cp .env.example .env
# generate the ES256 key pair (see the comments in .env.example) and fill:
#   JWT_PRIVATE_KEY, JWT_PUBLIC_KEY, ENCRYPTION_KEY, NOTIFICATIONS_PAYLOAD_KEY,
#   MYSQL_ROOT_PASSWORD, DB_PASSWORD, NOTIFICATIONS_DB_PASSWORD,
#   NOTIFICATIONS_MYSQL_ROOT_PASSWORD, RABBITMQ_PASSWORD
python3 scripts/generate-secrets.py     # writes k8s/secrets.yaml (git-ignored)
```

The `.env` and the generated Secret are shared by Lab 05 and Lab 06 and are never committed.

### 5.1.2 Windows / Docker Desktop (NodePort access)

With the Docker driver on Windows/macOS the node IP is not reachable from the host. Start
minikube with the NodePorts published and use `127.0.0.1` in every command:

```bash
minikube start --driver=docker --cpus=4 --memory=7168 \
  --ports=30080:30080 --ports=30082:30082
# then: -Jhost=127.0.0.1 and BASE=http://127.0.0.1:30080
```

Run the bash scripts from **Git Bash** (or WSL), not from a shell where `bash` resolves to a
WSL distribution without one installed.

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
  - readiness/liveness on `/actuator/health/readiness` and `/actuator/health/liveness` (port `9090`) -
  this is the health check the balancer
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
| Load levels | 1, 10, 50, 200, 500 threads (10 added to locate the knee) |
| Ramp-up | 10 s (gradual, not the 1 s sharp ramp) |
| Steady duration | 60 s |
| Repeats | 1 run per level (limitation stated; 3 repeats recommended by the lab when feasible) |
| Warm-up | first requests of each run act as warm-up; JVM/DB already warm from preceding levels |
| Load generator | JMeter on the host; same host as minikube (test-independence limitation) |
| State control | same user/token; read-only endpoint; no writes |
| Baseline vs after | identical `.jmx`, identical levels, identical duration; only replicas change |

**Limitation:** the lab prefers JMeter on a separate machine. Here it runs on the same host as
minikube, so CPU contention between the load generator and the cluster may cap throughput; some
other applications were also open on the host during the runs, sharing CPU and memory. This is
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

Measured values are in [`evidence/results.md`](evidence/results.md). Observation vs inference:

- **What improved:** throughput rose at every level when the Service had three Ready replicas instead
  of one — 28.7 → 58.2 req/s at 1 user, 43.9 → 66.8 at 50, 56.2 → 87.6 at 200 and 90.4 → 143.9 at 500
  (+52 % to +202 %). The error rate fell from 3.17 % to 1.51 % at 50 users, 12.57 % to 8.66 % at 200
  and 23.21 % to 17.36 % at 500.
- **What regressed / stayed bad:** the tail latency did not improve in absolute terms at 200/500
  users; p95 is pinned at ~15 s in both phases because the JMeter client timeout (15 s) censors it.
  The lab target (p95 ≤ 500 ms, error rate < 1 % at 200 users) is therefore **not met**; three
  replicas reduce but do not remove saturation. The only HTTP 500s (60) appear with 1 replica at 500
  users.
- **Knee:** latency jumps between 1 and 10 users with one replica (26 ms → 8 061 ms) and between 10
  and 50 users with three replicas (1 959 ms → 7 150 ms); the added 10-user level locates it.
  Throughput never flattens within the tested range, so the top end is limited by the load
  generator/host, not by the Service.
- **Where is the bottleneck now?** The shared `mysql-notifications` and the single-node host that also
  runs JMeter. Replication removes application-tier queuing but every replica still shares the same
  database and the same CPU/RAM budget.
- **What would a service mesh or throttling change?** A mesh would add telemetry and retries/timeouts,
  but not database capacity; throttling would turn saturation into controlled 429s (better tail
  behaviour, lower throughput). Neither fixes the single MySQL dependency — indexes, read replicas
  or caching would.

### 9.1 Expected behaviour with better-resourced runs

The measured curve is bounded by the test environment, not only by the pattern. Under more free
CPU/RAM — and ideally with JMeter on a separate machine — the expected behaviour is:

- **Less noise and no cold-start distortion.** With RAM free, the Docker VM stops paging and the
  JVMs (JMeter, gateway, notifications, MySQL) stop competing for pages. Repeated runs would produce
  much tighter values, and the 1-user before/after gap would stop being dominated by warm-up.
- **Fewer client timeouts, so the tail becomes real.** Today p95 is pinned at ~15 s because of the
  JMeter `response_timeout=15000`: anything slower is recorded as a `SocketTimeoutException`. With
  enough CPU for JMeter and the cluster, most requests would finish below 15 s, so p95 would show
  the actual tail and the large timeout blocks would largely disappear.
- **The knee moves to higher concurrency.** Throughput would rise more steadily with users and then
  flatten when a real bottleneck is reached, instead of latency exploding at low concurrency.
  Latency follows Little's law: at low concurrency throughput ≈ users / latency; after saturation,
  extra users only add queueing time.
- **A clearer before/after signal.** One replica would saturate earlier and three replicas would
  scale closer to linearly until the shared database becomes the limiter, making the benefit of the
  Load Balancer more convincing than the current +52 % to +202 %.

What would **not** change:

| Constraint | Effect even with free host resources |
|---|---|
| `mysql-notifications` limited to 1 CPU / 1 GiB | The shared database remains the bottleneck; more notification replicas cannot exceed what one MySQL pod serves |
| Each `notifications-service` Pod limited to 1 CPU | Throughput scales with replicas only up to three CPUs, then per-Pod CPU caps |
| Single-node cluster | No node-level redundancy; all Pods still share one kernel and one disk |
| 15 s JMeter timeout | Still censors anything slower; lowering it would increase errors, raising it would reveal a longer tail |
| One run per level | Still no confidence interval; three repeats would be needed to claim stability |

**Practical consequence:** better host resources alone are unlikely to reach the Lab 05 target
(p95 ≤ 500 ms and < 1 % errors at 200 users). The next levers are the shared database's limits,
indexing/query cost, and possibly read replicas or caching — not only more notification replicas.

---

## 10. Recommendations

1. **Scale the actual bottleneck, not just the front tier.** If the MySQL query is the limit, more
   notification replicas will flatten throughput; add indexes/read replicas or a cache before
   adding instances.
2. **Run JMeter on a separate machine and repeat each level at least 3 times.** Same-host load
   generation hides the real capacity ceiling and adds variance to the knee.
3. **Keep the same request semantics and warm-up across before/after.** Changing users, data, or
   ramp between phases invalidates the comparison.
