# Implementation decisions — chat infrastructure

> Working document derived from `requisitos-infraestructura-chat.md` and from the decisions
> taken with the team. Source of truth for the implementation of the shared infrastructure.
>
> **Scope:** integration of `chat-service` with ServiYa's infrastructure.
> **Out of scope:** `chat-service` code (it lives in `backend/chat-service/`, with its README and ADRs),
> the WebSocket frontend and the Redis cache instance (`redis-cache`, phase 2).
>
> **Status:** decisions closed. Shared infrastructure implemented; the end-to-end integration
> remains pending on `chat-service` and the `api-gateway` branch (ES256/JWKS).

## 1. Closed decisions

| Topic | Decision | Reason |
|---|---|---|
| Shared network | **`serviya-redis-net`** | It already exists and groups gateway, backend, RabbitMQ and Redis. A second network is avoided. |
| RabbitMQ vhost | **`/` (default)** | It is the vhost already used by the monolith and `notifications-service`. `/dev` is discarded so as not to break notifications. |
| Chat port | **8000**, internal only | There is no conflict and it matches the document's example. |
| Gateway REST | `/api/chat/**` → `http://chat-service:8000` | Document contract. |
| Gateway WebSocket | `/api/chat/v1/ws` → `ws://chat-service:8000` | Requires preserving `Upgrade`/`Connection`. |
| JWT | **ES256 + JWKS** | Auth decision 2026-11-08. The chat has no private key. |
| JWKS | `http://gateway:8080/.well-known/jwks.json` | Stable URL through the gateway; today it routes to the issuer (monolith) and later to the identity service. |
| Redis A | Reuse **`redis-coord`** | Rate limiting and WebSocket tickets. ACL user `chat`, prefix `chat:`. |
| Redis B (cache) | **Excluded** | Presence/typing are phase 2; they are not part of this delivery. |
| Redis C (Pub/Sub) | Owned by the chat team | `chat-pubsub` container in the chat's compose. |
| RabbitMQ: queue owner | **`chat-service`** declares queues, bindings and DLQ | The service owns its lifecycle; infra declares exchanges and ACL. |
| Monolith events | **In scope** | `requests` and `users` publish to the bus via outbox. |
| Object storage | **MinIO-compatible local in shared infrastructure** | Phase 3. S3-compatible, no cloud cost. |
| Local image | **`pgsty/silo`** | MinIO's community images disappeared from Docker Hub/Quay in 2026; Silo is a compatible fork that includes `mc`/`mcli`. |
| Attachment upload | **Presigned URLs direct to MinIO** | Document recommendation. Private bucket and short expiration. |
| Bucket | `chat-attachments` | Private; no anonymous access. |
| Event envelope | `event_id`, `event_type`, `event_version`, `occurred_at`, `producer`, `subject`, `correlation_id`, `causation_id`, `data` | Sufficient traceability without over-engineering. |

## 2. Conscious deviations from the original document

The requirements document is kept as a reference, with these adaptations:

1. **Vhost `/`** instead of the `/dev` example. The document should be updated to avoid confusion.
2. **`serviya-redis-net` network** instead of `marketplace-shared`. It is the project's real network.
3. **JWKS through the gateway** instead of pointing directly to the monolith. The gateway is the
   stable point; the issuer can change without touching the chat.
4. **MinIO in shared infrastructure**, not in the chat's compose. Storage is a
   shared resource and the chat consumes it over the internal network.
5. **`redis-cache` is not implemented now**; it is only documented as a phase 2 dependency.

## 3. RabbitMQ topology

Vhost: `/`.

### 3.1 Exchanges

| Exchange | Type | Use |
|---|---|---|
| `serviya.requests` | topic, durable | Request lifecycle events |
| `serviya.users` | topic, durable | User lifecycle events |
| `serviya.chat` | topic, durable | Chat events for metrics/reports/support |
| `serviya.notifications` | topic, durable (existing) | Already-composed notification commands |
| `serviya.chat.dlx` | direct, durable | Dead-letter for the chat's queues |

### 3.2 Routing keys

```text
requests.service_request.created
requests.service_request.status_changed

users.user.registered
users.user.updated
users.user.suspended
users.user.reactivated
users.user.deleted

chat.conversation.created
chat.message.sent
chat.conversation.read_only
chat.message.reported
chat.support.ticket_opened
chat.support.ticket_resolved
```

The existing notification command keeps its routing key:

```text
notification.requested.v1
```

### 3.3 Chat queues

| Queue | Exchange | Routing keys | DLQ |
|---|---|---|---|
| `chat-service.requests` | `serviya.requests` | `requests.service_request.*` | `chat-service.requests.dlq` |
| `chat-service.users` | `serviya.users` | `users.user.*` | `chat-service.users.dlq` |

The queues and their bindings are declared by `chat-service`. Infrastructure declares the exchanges,
`serviya.chat.dlx` and the ACL user.

### 3.4 RabbitMQ user `chat`

Permissions on vhost `/`:

- **configure:** `^(chat-service\..*|serviya\.chat|serviya\.chat\.dlx)$`
- **write:** `^(chat-service\..*|serviya\.chat|serviya\.chat\.dlx|serviya\.notifications)$`
- **read:** `^(chat-service\..*|serviya\.requests|serviya\.users|serviya\.chat\.dlx)$`

It cannot publish to `serviya.requests` or `serviya.users`.

> **Correction (2026-11-09, when integrating the real `chat-service`).** The original permissions (write
> `^(serviya\.chat|serviya\.notifications)$`, read `^chat-service\..*$`) prevented the chat from declaring what
> this document assigns to it: RabbitMQ requires **write on the DLX** to declare a queue with `x-dead-letter-exchange`,
> and **write on the queue + read on the source exchange** for each `queue.bind`. With them the chat would not start
> (`ACCESS_REFUSED - write access to exchange 'serviya.chat.dlx'`). `read` on `serviya.requests`/`serviya.users`
> only allows binding queues; publishing requires `write`, which is still not granted. The chat tests read these
> expressions from `setup-topology.sh` and verify both things (it starts, and it cannot publish to other teams' exchanges).

## 4. Domain event envelope

```json
{
  "event_id": "550e8400-e29b-41d4-a716-446655440000",
  "event_type": "requests.service_request.status_changed",
  "event_version": 1,
  "occurred_at": "2026-11-09T13:00:00Z",
  "producer": "serviya-monolith",
  "subject": "service_request/123",
  "correlation_id": "f1c2...",
  "causation_id": "b7a1...",
  "data": {
    "request_id": 123,
    "previous_status": "PENDING",
    "status": "ACCEPTED",
    "changed_by": 45
  }
}
```

Rules:

- `event_id` is a UUID; it is used as the RabbitMQ `message_id` and for idempotency.
- `event_version` is the schema version, not the aggregate version.
- `occurred_at` is UTC.
- `subject` identifies the aggregate: `service_request/{id}`, `user/{id}`,
  `conversation/{id}`.
- `causation_id` references the `event_id` that caused the event; it can be `null`.
- IDs are `BIGINT`, not UUID.
- Consumers ignore unknown fields and are idempotent by `event_id`.
- `notification.requested.v1` is **not** migrated to this envelope: it is a command with its own contract
  and encrypted payload.

## 5. Environment variables

### Chat service

> The original example assumed Python (`mysql+asyncmy://`, `REDIS_URL`…). The service is Java/Spring
> (`backend/chat-service/docs/adr/0002`); these are its real variables in the root `docker-compose.yml`:

```env
CHAT_PORT=8000

CHAT_DB_URL=jdbc:mysql://chat-mysql:3306/chat_db?useUnicode=true&connectionCollation=utf8mb4_unicode_ci&serverTimezone=UTC
CHAT_DB_USER=chat
CHAT_DB_PASSWORD=
CHAT_DB_ROOT_PASSWORD=

# Redis A — shared (ACL user `chat`)
REDIS_COORD_HOST=redis-coord
REDIS_CHAT_PASSWORD=

# Redis C — own to the chat
CHAT_PUBSUB_HOST=chat-pubsub

# RabbitMQ (vhost /, user `chat`)
RABBITMQ_HOST=rabbitmq
CHAT_RABBITMQ_PASSWORD=

# Auth (ES256 fixed in the code)
JWT_JWKS_URL=http://gateway:8080/.well-known/jwks.json
JWT_ISSUER=https://auth.serviya.local
JWT_AUDIENCE=marketplace-api

# Frontend
ALLOWED_WS_ORIGINS=http://localhost:5173,http://localhost:8081
```

Correlation uses `X-Request-Id` (fixed) and the log level uses the Spring standard (`LOGGING_LEVEL_ROOT`).
`REDIS_CACHE_URL` is not defined in this delivery.

### MinIO / S3

```env
MINIO_ROOT_USER=
MINIO_ROOT_PASSWORD=
MINIO_CHAT_ACCESS_KEY=
MINIO_CHAT_SECRET_KEY=
MINIO_BUCKET=chat-attachments
MINIO_REGION=us-east-1
S3_INTERNAL_ENDPOINT=http://minio:9000
S3_PUBLIC_ENDPOINT=http://localhost:9000
```

`S3_PUBLIC_ENDPOINT` is the host used by the browser for the presigned URL; it must not be the internal
Docker name.

## 6. Local MinIO

- `minio` service in the root `docker-compose.yml`, with profile `minio`. **Current implementation:** it uses `pgsty/silo`, an S3-compatible MinIO fork (the official MinIO images are no longer publicly available).
- Console at `:9001` for development only.
- S3 API at `:9000` for the browser's presigned URLs locally.
- Bucket `chat-attachments` private.
- Idempotent initialization with `minio/mc`.
- Shared network `serviya-redis-net`; host ports only in development.
- CORS configured for the frontend origins.
- MIME/size validation and participant authorization in `chat-service` before signing.
- Lifecycle for orphan attachments: phase 3, it is documented but does not block the MVP.

## 7. Gateway and JWT

- The chat route must be declared before the monolith's catch-all.
- The gateway must not remove `Origin` on the WebSocket route: the chat validates the handshake origin.
  This requires reviewing the global filter `RemoveRequestHeader=Origin` (today it applies to everything).
- The gateway propagates/generates `X-Request-Id`.
- The chat validates ES256/JWKS on its own (defense in depth).
- `min_iat` is validated only at the gateway.
- The complete integration remains blocked until `origin/api-gateway` (ES256/JWKS) is
  available in the deployment environment.

## 8. Dependencies and blockers

| Dependency | Status | Impact |
|---|---|---|
| `chat-service` | **Implemented** in `backend/chat-service/` (phase 1/MVP; attachments are phase 3) | — |
| `origin/api-gateway` ES256/JWKS | Separate branch, not in `main` | Blocks real JWT validation |
| `redis-cache` | Excluded | Only blocks phase 2 presence/typing |
| Frontend WS | Another team | Does not block the infrastructure |
| Centralized authentication | Later phase | JWKS is consumed via the gateway from now on |

## 9. Implementation order

1. Shared network and environment variables. **Done:** `serviya-redis-net` is reused.
2. Redis A: `chat` ACL and memory budget. **Done:** user `chat` in
   `infra/redis/acl/users.coord.acl.tpl`, restricted to `~chat:*`.
3. RabbitMQ: exchanges, DLX, user `chat` and permissions. **Done:**
   `infra/rabbitmq/setup-topology.sh`.
4. Gateway: REST/WS routes, CORS, correlation and handling of `Origin`. **Done:** routes in
   `backend/api-gateway/src/main/resources/application.yaml` and `OriginHeaderFilter`.
5. MinIO: container, private bucket, CORS and credentials. **Done:** `minio` profile of
   `docker-compose.yml` with `pgsty/silo`; bucket `chat-attachments`.
6. Monolith: outbox of `requests` and `users` events, common envelope and backfill. **Done
   (publication):** `domain_event_outbox`, `ChatEventPublisher` and calls from requests/users/
   profiles. **Pending:** initial backfill endpoint/script for the chat projections.
7. Observability: end-to-end correlation and smoke tests. **Done in gateway and monolith:** the
   gateway generates/propagates `X-Request-Id`, the monolith keeps it in the MDC and the envelope includes it. The
   propagation to `chat-service` is left to that service.
8. Final documentation and update of the requirements documents. **Done:** this document,
   `infra/redis/README.md`, `infra/minio/README.md`, `infra/rabbitmq/README.md` and the run guide.

## 10. Acceptance criteria

- [x] `docker compose config` valid.
- [x] `redis-coord` healthy; the `chat` user only operates on `chat:*`.
- [x] RabbitMQ creates exchanges, DLX and permissions without affecting `serviya.notifications`.
- [x] Gateway routes the chat's REST and WebSocket and does not expose health/metrics.
- [x] MinIO/Silo starts, the bucket is private and the `chat` user only accesses its bucket.
- [x] The monolith publishes `users.user.registered` with the agreed envelope and survives RabbitMQ being down
  (transactional outbox).
- [x] The monolith tests remain green.
- [x] `redis-cache` is still not implemented.
- [x] End-to-end REST/WS test with the real `chat-service`: `ChatEndToEndIntegrationTest` (MySQL, both Redis with the
  real ACL, RabbitMQ with the `setup-topology.sh` permissions); the pass through the gateway is covered by `ApiGatewayWebSocketTest`.
- [ ] Initial backfill of `user_directory` (the chat does not use `request_directory`: the conversation stores its
  participants and the request status).
- [ ] Real ES256 JWT validation with the deployed `api-gateway` branch.
