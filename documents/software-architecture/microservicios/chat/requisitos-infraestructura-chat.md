# Infrastructure and Integration Requirements — Chat Microservice

> **Project:** Services Marketplace (Ingesoft 2)
> **Document:** What the rest of the system must have or implement for `chat-service` to work as planned, 
> **Status:** Draft v0.1 — living document
> **Main document:** `guia-microservicio-chat.md`
>
> **Implementation decisions:** `decisiones-infraestructura-implementacion.md`. That document
> fixes the real network (`serviya-redis-net`), the vhost `/`, the event envelope and the RabbitMQ
> topology. This document preserves the original requirements.

---

## Change log

| Version | Date | Author | Changes |
|---|---|---|---|
| 0.1 | 2026-10-26 | — | Initial version |
| 0.2 | 2026-10-26 | — | Tests and documentation move to the chat guide (§14 and §15). Redis: the project's existing instance is used; the adjustments it needs are defined (§9.1) |
| 0.3 | 2026-10-26 | — | Requests publishes `created` and `status_changed`; Notifications without message content; support with role `ADMIN`; Redis: Pub/Sub in the chat's own instance and presence in the cache one; frontend with filters and contact warning |
| 0.4 | 2026-11-06 | — | **Alignment with ServiYa's real stack.** IDs in events/claims are **`BIGINT`**, not UUID. JWT **HS256** with shared secret (DP-03). Exchanges with prefix **`serviya.*`**. **§6 rewritten**: Notifications is a **pure executor** — the chat composes and emits the existing `notification.requested.v1` command; Notifications only delivers. Real-status notes: the Requests/Users domain events **do not exist yet** (planned extraction from the monolith); Redis instance A is `redis-coord` (exists), the cache instance B **does not exist yet**. |

---

## Important notice: adapt to the real system

This document proposes **recommendations**, not impositions. Exchange names, routing keys, routes, JWT claims, tools and numeric goals are suggestions consistent with the chat guide. **Each team must contrast them with what the project already has implemented** and:

- If the system already has a convention (event names, error format, log structure, testing tool), **the existing one is respected** and this document is updated.
- If a recommendation does not apply, it is marked as *Not applicable* with a one-line justification, instead of deleting it.
- Decisions that change a contract between services are recorded as ADRs.

---

## Index

1. [Dependency summary](#1-dependency-summary)
2. [API Gateway](#2-api-gateway)
3. [Auth / JWT issuance](#3-auth--jwt-issuance)
4. [Main backend — Requests module](#4-main-backend--requests-module)
5. [Main backend — Users and Profiles](#5-main-backend--users-and-profiles)
6. [Notifications module](#6-notifications-module)
7. [Reports and Metrics modules](#7-reports-and-metrics-modules)
8. [RabbitMQ](#8-rabbitmq)
9. [Redis and additional infrastructure](#9-redis-and-additional-infrastructure)
10. [Docker networks and joint deployment](#10-docker-networks-and-joint-deployment)
11. [Cross-cutting observability](#11-cross-cutting-observability)
12. [Frontend](#12-frontend)
13. [Checklist by phase](#13-checklist-by-phase)

> The microservice's tests and documentation are in the main guide (§14 and §15).

---

## 1. Dependency summary

| Component | What it must provide to the chat | Phase | Criticality |
|---|---|---|---|
| API Gateway | REST and WebSocket routing to `/api/chat/**` | 0 | Blocking |
| Auth | JWT validation verifiable by the chat (keys, claims) | 0 | Blocking |
| Requests | Events for creation and for **every** change of the request status (**not published yet**; planned extraction) | 1 | Blocking for MVP |
| Users/Profiles | Events for user creation, changes and suspension + initial load (**not published yet**) | 1 | Blocking for MVP |
| Notifications | **Deliver** the `notification.requested.v1` command that the chat composes (existing contract); it does not decide or interpret | 1 | High |
| RabbitMQ | Exchanges, credentials, DLQ | 0 | Blocking |
| Locks/rate limiting Redis (existing) | ACL user, memory budget and network access for chat tickets and rate limiting | 0 | Blocking |
| Cache Redis (planned) | ACL user for presence and "typing…" | 2 | Blocking for phase 2 |
| Object storage (new) | Attachments | 3 | Blocking for phase 3 |
| Reports / Metrics | Consume chat events | 2 | Medium |
| Auth – role `ADMIN` | Role `ADMIN` in the token (administrators handle support and moderation) | 4 | Blocking for phase 4 |
| Frontend | WebSocket client with reconnection and `sync` | 1 | Blocking for MVP |

---

## 2. API Gateway

**Mandatory (Phase 0)**

- [ ] Route `/api/chat/**` → `chat-service` (agreed internal port, e.g. 8000).
- [ ] **WebSocket upgrade** support at `/api/chat/v1/ws` (`Upgrade` and `Connection` headers forwarded).
- [ ] **Idle timeout** of WebSocket connections greater than the heartbeat interval (recommended ≥ 60 s; the chat pings every ~25 s).
- [ ] TLS termination: public exposure only over **HTTPS/WSS**.
- [ ] Forward the correlation header (`X-Request-Id` or whatever the project uses); generate it if it is not present.
- [ ] CORS allowing the frontend origins for `/api/chat/**`.
- [ ] **Do not** expose `/health`, `/metrics` or internal chat routes.

**Recommended**

- [ ] General rate limiting per IP/user on `/api/chat/**` (the chat additionally applies its own per-user limit).
- [ ] JWT validation at the gateway for REST (the chat validates as well).
- [ ] **No** sticky sessions: they are not needed thanks to Redis; enable them only if the gateway requires it for WS.
- [ ] Body size limit for `/api/chat/**` (phase 3: consider that uploads go directly to storage with a signed URL, not through the gateway).

> **Phase 0 smoke test:** open a WebSocket through the gateway with a simple client (`websocat`, Python script) and keep it open for 5 minutes without drops.

---

## 3. Auth / JWT issuance

**Mandatory**

- [ ] Verification mechanism accessible to the chat:
  - **Current decision (ServiYa, DP-03 — updated 2026-11-08):** **ES256 + JWKS**. Auth signs with an EC P-256 private key and publishes the **public** keys at `GET /.well-known/jwks.json` (accessible over the internal network). The chat verifies with the public key from the JWKS; it **does not** have signing material and cannot issue tokens. This replaces the HS256 with shared secret that was originally proposed (the monolith and `notifications-service` also migrate, see the auth centralization guide `documents/software-architecture/microservicios/guia-implementacion-auth.md`).
  - **Config (standard resource server):** the chat acts as a *resource server* with `jwk-set-uri` pointing to the JWKS, `jws-algorithms: ES256` (library defaults are usually RS256 → **configure it explicitly**), validating `iss`, `aud` and `exp`. Do not write signature verification by hand.
  - The chat does **not** check `min_iat` (revocation): that check is done by the gateway. Behind the gateway, the chat trusts that the token already passed that filter, and only revalidates signature/claims as defense in depth.
- [ ] Claims in the token:

| Claim | Use in the chat | Status in ServiYa |
|---|---|---|
| `sub` | User ID — it is a **`BIGINT`** (same type used by events and projections), not UUID | ✅ Issued (`sub` = userId) |
| `roles` | Distinguish `CLIENT`, `OFFERER` and `ADMIN` (administrators handle support) | ✅ Issued as a list `["CLIENT"\|"OFFERER"\|"ADMIN"]` |
| `iss`, `aud` | Validate issuer and audience | ✅ **They are issued** with the new ES256 token (`aud` = `marketplace-api`; `iss` = stable logical URL of the issuer). The chat **must** validate them. |
| `kid`, `typ` | Key selection (rotation) and token type | ✅ `kid` in the header to choose the JWKS key; `typ` = `at+jwt` |
| `exp`, `iat` | Expiration | ✅ `exp`/`iat` issued |

- [ ] Documented key rotation policy (with JWKS, publish the new key before starting to sign with it).

**Phase 4**

- [ ] Role `ADMIN` present in the administrators' token. If it already exists, just confirm the claim name and its value.

> If a user can be both client and offerer, make it clear: the role in a conversation is determined by the request, not the token.

---

## 4. Main backend — Requests module

**Mandatory (MVP)**

> **Real status:** today the monolith **does not publish** these events to the bus (cross-domain flows use Spring in-process application events, which do not leave the process). Publishing them is **planned** work of the monolith extraction. The outbox mechanics already exist in ServiYa (the `notification_outbox` one) and are reusable. All the `*_id` in `data` are **`BIGINT`**.

- [ ] Publish request lifecycle events to the exchange `serviya.requests` (prefix `serviya.*`, the already existing convention), using the **Outbox pattern** or at least publishing after commit (`@TransactionalEventListener(phase = AFTER_COMMIT)` in Spring).
- [ ] Events and minimum payload:

| Routing key | Minimum `data` | Use in the chat |
|---|---|---|
| `requests.service_request.created` | `request_id`, `client_id`, `offerer_id`, `service_id`, `status`, `created_at` | Opens the conversation (DP-01: the chat is enabled when the request is created) |
| `requests.service_request.status_changed` | `request_id`, `previous_status`, `status`, `changed_by` | Updates the copied status for the **filters** and, if the status is terminal, switches the chat to indefinite read-only (DP-02) |

- [ ] Publish `status_changed` on **every** status transition, not only on terminal ones, because the chat filters by any status.
- [ ] The envelope's `occurred_at` must reflect the real time of the change: the chat uses it to ignore events that arrive out of order.
- [ ] Common event envelope (`event_id`, `event_type`, `event_version`, `occurred_at`, `producer`, `correlation_id`, `data`), the same as defined in the guide §9.1.
- [ ] **Internal** endpoint or **initial load** script of active requests to populate the chat's `request_directory` (paginated).

**Recommended**

- [ ] Define the list of **terminal statuses** (the ones that switch the chat to read-only) according to the real state machine (DP-11 of the guide). `status` values are sent as-is; the chat does not interpret them except for that list.
- [ ] If the module already publishes status-specific events (`accepted`, `cancelled`…), they can be kept, but the chat only depends on `created` and `status_changed`.
- [ ] Show chat access on the request detail screen, querying `GET /api/chat/v1/conversations/by-request/{id}`.

---

## 5. Main backend — Users and Profiles

**Mandatory (MVP)**

> **Real status:** they do not exist today either; same planned work as in §4. All `*_id` are **`BIGINT`**.

- [ ] Publish to `serviya.users`:

| Routing key | Minimum `data` |
|---|---|
| `users.user.registered` | `user_id`, `display_name`, `avatar_url`, `roles`, `status` |
| `users.user.updated` | `user_id` and changed visible fields (`display_name`, `avatar_url`) |
| `users.user.suspended` | `user_id`, `reason` (optional) |
| `users.user.reactivated` | `user_id` |
| `users.user.deleted` | `user_id` |

- [ ] Initial user load for `user_directory` (paginated internal endpoint or script).

**Recommended**

- [ ] Publish only data needed for display (name, avatar). **Do not** send email, phone or documents to the chat (personal data minimization).

---

## 6. Notifications module

> **ServiYa decision (revised ADR-011):** Notifications is a **pure executor** and does not decide or interpret the message. **Whoever decides and composes is the chat**: when the recipient is disconnected, the chat builds a generic notification ("You have a new message from {name}", with the name it has in its own `user_directory` projection) and emits the **`notification.requested.v1` command** over the existing `serviya.notifications` contract, **just as the monolith does today**. Notifications only delivers it. This **reduces** what this module must build for the chat: ideally, nothing new if the command reuses the current format.

**Mandatory (MVP)**

- [ ] Accept and **deliver** the `notification.requested.v1` command that the chat emits over `serviya.notifications`, in the modalities it already supports (in-app, email…), **without its own decision logic** about the message.
- [ ] Keep the **idempotent consumption** it already has.
- [ ] If the chat command needs a new field (e.g. a *deep link* `/chat/{conversation_id}`), agree on it as an extension of the notification contract, not as logic that Notifications must infer.

**Recommended**

- [ ] **Group** notifications (if the module already groups) — but the decision to group/silence lives where it already is today, it is not added to the module because of the chat.
- [ ] Respect user preferences (silence chat), if they already exist.

> **Note:** the domain event `chat.message.sent` is **no longer consumed by Notifications** (it remains only for Metrics, §7). Notifications does not find out about messages: it only delivers what the chat sends it composed.

---

## 7. Reports and Metrics modules

**Recommended (Phase 2)**

- [ ] **Reports:** consume `chat.message.reported` and create the report referencing the `message_id`/`conversation_id`. To review the content, an **administrator** will use a chat endpoint with role `ADMIN` and auditing (phase 4), not a copy of the message.
- [ ] **Metrics:** consume `chat.conversation.created` and `chat.message.sent` for indicators such as the offerer's first-response time, which can feed reputation (`offerer_metrics`). Agree on whether that metric enters the reputation model.
- [ ] **Metrics (optional):** count messages with `flags` that include `CONTACT_INFO` as an indicator of disintermediation (DP-06).

---

## 8. RabbitMQ

**Mandatory (Phase 0)**

- [ ] Durable *topic* exchanges: `serviya.requests`, `serviya.users`, `serviya.chat` (prefix `serviya.*`, already used by `serviya.notifications`).
- [ ] Own user for the chat with minimum permissions: *write* on `serviya.chat` and on `serviya.notifications` (to emit the notification command), *read* on its queues, *configure* only on `chat.*` resources.
- [ ] Durable chat queues with their **DLQ** (`chat.<name>.dlq`) via `x-dead-letter-exchange`.
- [ ] *Publisher confirms* enabled for the publishers.
- [ ] Persistent messages (`delivery_mode = 2`).

**Recommended**

- [ ] One vhost per environment (`dev`, `test`, `prod`). **Current implementation: vhost `/` for compatibility with the monolith and `notifications-service`; separation by environment remains as debt.**
- [ ] Retry policy with delay (wait queue with TTL that returns to the main one) before sending to the DLQ.
- [ ] Document all the system's events in a common **event catalog** (AsyncAPI per service + central index).
- [ ] Administration panel only on the internal network.

---

## 9. Redis and additional infrastructure

To discuss with the team. Each component is justified and alternatives are given.

### 9.1 Redis — necessary adjustments

The chat uses three instances (details of keys, TTL and failures in the guide §5.5):

| Instance | Owner | What the chat uses | From |
|---|---|---|---|
| **A — Locks / rate limiting** | Project (existing) | Message rate limiting and WebSocket tickets (TTL ~30 s). **No** Pub/Sub | Phase 0 |
| **B — Cache** | Project (planned) | Presence and "typing…" (DP-09) | Phase 2 |
| **C — Chat Pub/Sub** | Chat (in its own `docker-compose`) | Message broadcast between chat instances (DP-08) | Phase 0 |

Instance C is deployed and operated by the chat team; **it does not require anything from the shared infrastructure**. What the rest of the project must do:

**Mandatory on instance A (Phase 0)**

- [ ] **ACL user `chat`** with access only to keys `~chat:*` and to the necessary commands (strings and counters with TTL, `EXPIRE`, `GETDEL`/`DEL`, `PING`). Without `PUBLISH`/`SUBSCRIBE`, `KEYS`, `FLUSH*` or administration commands.
- [ ] **Memory budget** for the `chat:` prefix and alert threshold (DP-10). MVP estimate: on the order of hundreds of KB.
- [ ] **Accessible from the shared network** (`serviya-redis-net`), with authentication and without a port exposed to the host.
- [ ] **Monitoring of used memory** (it should already exist, since it is critical for locks).

**Mandatory on instance B (before Phase 2)**

- [ ] The cache instance must be deployed: the chat's presence depends on it.
- [ ] ACL user `chat` with keys `~chat:*`.
- [ ] Policy with eviction (e.g. `allkeys-lru`) and TTL on the chat's keys, so that presence never displaces important cache data.

**Recommended**

- [ ] Document in the infrastructure repository which services use each instance and with which prefix, to avoid collisions.

### 9.2 Object storage — Phase 3

| | |
|---|---|
| **What for** | Store attachments outside the database. |
| **Recommended option** | **MinIO** (S3-compatible) in Docker for development and own environments; S3 or another provider if deployed in the cloud. |
| **Requirements** | Private bucket, signed upload and download URLs, lifecycle policy for orphan files. |
| **Optional** | Antivirus (ClamAV) that scans before marking the attachment as available. |

### 9.3 Observability — recommended

| Need | Minimum option | Complete option |
|---|---|---|
| Logs | JSON logs to stdout + `docker compose logs` | Loki + Grafana or ELK stack |
| Metrics | `/metrics` endpoint | Prometheus + Grafana |
| Traces | Correlation ID in logs | OpenTelemetry + Jaeger/Tempo |

For an academic project, the minimum option is enough in the MVP; Prometheus + Grafana is a good next step if the team wants to demonstrate the performance NFRs.

---

## 10. Docker networks and joint deployment

Each service has its own `docker-compose`, so a way is needed for them to see each other.

**Mandatory**

- [ ] A **shared external Docker network**. Current implementation: reuse the existing `serviya-redis-net` network; do not create `marketplace-shared`.
- [ ] Gateway, RabbitMQ, shared Redis (instances A and B; C is internal to the chat), main backend and `chat-service` connected to that network. Each service's databases remain on their internal networks.
- [ ] Stable host names (service name or `container_name`) documented. Real names today in ServiYa: `rabbitmq` (`serviya-rabbitmq`), `redis-coord` (= instance A, already exists; network `serviya-redis-net`), the cache instance B **does not exist yet**, `gateway` (`serviya-gateway`), `backend` (`serviya-backend`), and the new `chat-service`.
- [ ] Chat environment variables documented in `.env.example`:

| Variable | Example | Description |
|---|---|---|
| `CHAT_DB_URL` | `mysql+asyncmy://...@chat-db:3306/chat_db` | Own DB (**MySQL 8.4**, the project's engine) |
| `REDIS_URL` | `redis://chat:***@redis-coord:6379/0` | Instance A (locks/rate limiting) = `redis-coord` (already exists), ACL user `chat` |
| `REDIS_PUBSUB_URL` | `redis://chat-pubsub:6379/0` | Instance C, own to the chat (internal network) |
| `REDIS_CACHE_URL` | `redis://chat:***@redis-cache:6379/0` | Instance B (cache), required from phase 2 (**does not exist yet**) |
| `RABBITMQ_URL` | `amqp://chat:***@rabbitmq:5672/` | Shared broker, vhost `/` |
| `JWT_JWKS_URL` | `http://<auth>/.well-known/jwks.json` | ES256 token verification by public key (see §3). `JWT_SECRET` is no longer used |
| `JWT_ISSUER`, `JWT_AUDIENCE` | `aud` = `marketplace-api` | Claim validation (mandatory with the ES256 token) |
| `ALLOWED_WS_ORIGINS` | `http://localhost:8081,http://localhost:5173` | Allowed origins (same as the gateway's CORS) |
| `LOG_LEVEL` | `INFO` | Log level |

**Recommended**

- [ ] Script or `Makefile` in an "infra" repository that brings everything up in order: network → RabbitMQ and Redis → gateway → backend → chat.
- [ ] Ports exposed to the host only for the gateway (and administration panels in development).

---

## 11. Cross-cutting observability

**Mandatory**

- [ ] **Correlation ID** propagated end to end: gateway → HTTP → event (`correlation_id`) → consumer. It is what makes it possible to follow a chat message all the way to the notification.
- [ ] Structured logs with common fields in all services: `timestamp`, `level`, `service`, `correlation_id`, `user_id` (if applicable), `event`.
- [ ] `live`/`ready` health checks in each service.

**Recommended**

- [ ] Key chat metrics: active WS connections, messages/second, send latency, pending outbox size, messages in DLQ.
- [ ] Alert (even if manual/review) when there are messages in a DLQ.

---

## 12. Frontend

**Mandatory (MVP)**

- [ ] Single WebSocket client per session with: ticket acquisition, heartbeat, reconnection with exponential *backoff* + jitter, sending `sync` on reconnect.
- [ ] Generation of `client_message_id` (UUID) per message and retry with the same id.
- [ ] Visual message states: sending → sent (ACK) → read.
- [ ] Render message text **as text**, never as HTML.
- [ ] REST fallback to send if the WebSocket is not available.
- [ ] List filters by conversation status and by request status (combinable, multiple values).
- [ ] Show the contact-data warning when the ACK brings `warnings: ["CONTACT_INFO"]` (DP-06); the message was already sent, so it is a notice, not an error.
- [ ] Show read-only conversations with the history visible and the text field disabled.
- [ ] In phase 2, the "Start chat" button is only shown to clients on an offerer's profile or service (DP-05).

**Recommended**

- [ ] Save unsent drafts locally.
- [ ] Load history with infinite *scroll* using `before_seq`.

---

## 13. Checklist by phase

### Phase 0 — Foundations
- [ ] Shared Docker network created
- [ ] Gateway routes REST and WebSocket to the chat
- [ ] JWT verification mechanism agreed (DP-03)
- [ ] User, exchanges and DLQ in RabbitMQ
- [ ] ACL user `chat`, memory budget and network access on the locks/rate limiting Redis instance
- [ ] Requests and Users event contracts agreed in writing (AsyncAPI)

### Phase 1 — MVP
- [ ] Requests publishes `created` and `status_changed` on every transition
- [ ] List of terminal statuses defined (DP-11)
- [ ] Users publishes events
- [ ] Initial projection load available
- [ ] Notifications **delivers** the `notification.requested.v1` command that the chat composes (without its own decision logic)
- [ ] Frontend with a complete WS client
- [ ] Correlation ID end to end

### Phase 2 — Direct chat
- [ ] Redis cache instance deployed, with ACL user `chat` (DP-09: presence)
- [ ] Direct-contact business rule defined (DP-05)
- [ ] Reports consumes `chat.message.reported`
- [ ] Metrics consumes chat events (optional)

### Phase 3 — Attachments
- [ ] MinIO/S3 deployed with a private bucket
- [ ] Gateway/CORS configured for direct uploads with signed URL (or upload via the chat)

### Phase 4 — Support
- [ ] Role `ADMIN` confirmed in the JWT
- [ ] Support inbox interface for administrators in the frontend
