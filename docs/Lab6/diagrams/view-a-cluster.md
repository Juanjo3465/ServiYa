# View A — Kubernetes Cluster Pattern

Rendered by GitHub/GitLab Mermaid. Export to PNG for the submission PDF.

```mermaid
flowchart TB
    subgraph CLIENT["Clients"]
        EXT["External client<br/>(curl / JMeter)"]
        INT["Internal client<br/>(gateway pod)"]
    end

    subgraph NODE["minikube node (single node)"]
        subgraph CP["Control plane"]
            API["kube-apiserver"]
            SCHED["kube-scheduler"]
            CM["controller-manager"]
            ETCD["etcd"]
        end

        SVC["Service notifications-service<br/>type: NodePort<br/>port 8082 / nodePort 30082<br/>selector: app=notifications-service"]

        subgraph DEP["Deployment notifications-service (replicas: 2)"]
            RS["ReplicaSet"]
            subgraph P1["Pod 1"]
                C1["container: notifications-service<br/>http :8082 / management :9090"]
            end
            subgraph P2["Pod 2"]
                C2["container: notifications-service<br/>http :8082 / management :9090"]
            end
        end

        subgraph DATA["Backing services (same node)"]
            MYSQL[("mysql-notifications<br/>Service :3306")]
            RABBIT[("rabbitmq<br/>Service :5672")]
            BACKEND["backend (monolith)<br/>Service :8080 / :9090<br/>JWKS + login"]
        end
    end

    EXT -->|"http://NODE_IP:30082"| SVC
    INT -->|"http://notifications-service:8082"| SVC
    SVC -->|"routes only to Ready Pods"| P1
    SVC -->|"routes only to Ready Pods"| P2
    RS -->|"maintains desired count"| P1
    RS -->|"maintains desired count"| P2
    DEP -->|"owned by"| RS

    P1 --> MYSQL
    P2 --> MYSQL
    P1 --> RABBIT
    P2 --> RABBIT
    P1 -->|"JWT JWKS"| BACKEND
    P2 -->|"JWT JWKS"| BACKEND

    API -.->|"watches desired state"| DEP
    SCHED -.->|"places Pods"| P1
    CM -.->|"reconciles replicas"| RS
    ETCD -.->|"stores state"| API
```

## Legend / placement

- **Node:** there is exactly one minikube node in this deployment. Every Pod in the diagram runs on
  that node; nothing is spread across nodes.
- **Deployment → ReplicaSet → Pods:** the Deployment declares `replicas: 2`; the ReplicaSet owns the
  two Pods; deleting a Pod makes the ReplicaSet create a replacement.
- **Service:** stable virtual IP/DNS + NodePort `30082`; only Pods whose readiness probe passes are
  in the EndpointSlice.
- **External client:** `http://<minikube ip>:30082`.
- **Internal client:** the gateway proxy, which calls `http://notifications-service:8082` over
  cluster DNS.
- **Managed data path:** Pod → `mysql-notifications` (owned schema) and Pod → `rabbitmq`
  (event bus); JWKS for token validation comes from `backend`.

## Cluster type

**Active/Active (High Performance).** Both Pods are Ready and both are in the Service endpoints, so
either can serve a request.
