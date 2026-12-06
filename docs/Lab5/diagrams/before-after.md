# Lab 05 — Before / After deployment view

```mermaid
flowchart LR
    subgraph BEFORE["Before — single instance"]
        J1["JMeter"] --> G1["gateway-active<br/>NodePort :30080"]
        G1 --> S1["Service notifications-service"]
        S1 --> N1["notifications-service Pod ×1"]
        N1 --> DB1[("mysql-notifications")]
    end

    subgraph AFTER["After — Load Balancer, 3 replicas"]
        J2["JMeter"] --> G2["gateway-active<br/>NodePort :30080"]
        G2 --> S2["Service notifications-service<br/>kube-proxy L4 balancing"]
        S2 --> A1["Pod 1"]
        S2 --> A2["Pod 2"]
        S2 --> A3["Pod 3"]
        A1 --> DB2[("mysql-notifications")]
        A2 --> DB2
        A3 --> DB2
    end
```

## Differences

| | Before | After |
|---|---|---|
| Replicas | 1 | 3 |
| Load distribution | none | `Service` + `kube-proxy` iptables DNAT |
| Health checks | readiness probe present but only one backend | readiness probe removes unready Pods from the EndpointSlice |
| Session affinity | none | none (stateless read) |
| Downstream | `mysql-notifications` ×1 | `mysql-notifications` ×1 (unchanged bottleneck candidate) |

## Connectors

- `JMeter → gateway`: HTTP over NodePort 30080.
- `gateway → notifications-service`: HTTP over the cluster Service DNS `notifications-service:8082`.
- `notifications-service → mysql-notifications`: JDBC.
- `gateway` is the entry; it is **not** the component being replicated in this lab.
