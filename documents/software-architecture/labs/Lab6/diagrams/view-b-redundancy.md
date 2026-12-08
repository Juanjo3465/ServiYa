# View B — Warm Spare Redundancy

This view expresses the **semantics** of the spare pattern, not merely a replica count.

```mermaid
flowchart LR
    subgraph CLIENT["Client"]
        C["External client<br/>1 req/s probe"]
    end

    subgraph EDGE["Kubernetes Service"]
        SVC["Service gateway<br/>type: NodePort 30080<br/>selector: app=gateway, role=active"]
    end

    subgraph ACTIVE["Active role — serving"]
        A["Deployment gateway-active<br/>role=active<br/>replicas: 1"]
    end

    subgraph SPARE["Spare role — warm, not serving"]
        S["Deployment gateway-spare<br/>role=spare<br/>replicas: 1<br/>Running + Ready<br/>same image / Secret / ConfigMap"]
    end

    subgraph DEPS["Shared dependencies"]
        B["backend + GitHub JWKS"]
        N["notifications-service"]
    end

    subgraph CONTROL["Fault detector / promotion"]
        W["scripts/failover-watch.sh<br/>probe every 1 s<br/>3 consecutive failures"]
        P["kubectl patch svc gateway<br/>selector: role=spare"]
    end

    C --> SVC
    SVC -->|"normal: only active"| A
    SVC -.->|"after promotion"| S
    A --> B
    A --> N
    S --> B
    S --> N

    W -->|"detects non-200"| P
    P -->|"atomic selector change"| SVC

    F["Fault injection<br/>kubectl scale deploy gateway-active --replicas=0"] -.->|"active disappears"| A
```

## Semantics

- **Before failure:** only `gateway-active` is in the Service `EndpointSlice`. `gateway-spare` is
  Running/Ready but receives **no traffic**.
- **Fault:** the active Deployment is scaled to 0 (operator action / process loss). The Service has
  no endpoints.
- **Detection:** the watcher sees 3 consecutive non-200 responses through the public path.
- **Promotion:** one atomic `kubectl patch` changes the Service selector to `role=spare`.
- **After takeover:** the spare serves the same routes, with the same image, Secret and ConfigMap.
- **State:** the gateway is stateless; there is no durable state to replicate, so divergence is
  N/A. Durable state remains in the backend/MySQL, which are outside this failover unit.
- **Failback:** manual (`scripts/failback.sh`) after the operator restores `gateway-active`.

## Distinguishing evidence (required by the lab)

| Evidence | Where |
|---|---|
| Spare is Ready but not serving before the fault | `EndpointSlice` only lists the active Pod |
| Detection | watcher log: 3 consecutive failures |
| Promotion | watcher log: selector patch + timestamp |
| Continuity | first HTTP 200 from the spare + timestamp |
| State correctness | N/A (stateless gateway), justified |
| Spare resources | 1 Pod, requests/limits in the manifest |
