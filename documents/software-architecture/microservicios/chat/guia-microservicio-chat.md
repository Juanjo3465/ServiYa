# Architecture Guide — Chat Microservice

> **Project:** Services Marketplace (Ingesoft 2)
> **Document:** Architecture guide and decisions for the `chat-service` microservice
> **Status:** Draft v0.1 — living document, built incrementally
> **Complementary document:** `requisitos-infraestructura-chat.md` (what the rest of the system must implement to integrate with the chat)

---

## Change log

| Version | Date | Author | Changes |
|---|---|---|---|
| 0.1 | 2026-10-26 | — | Initial version: context, requirements, MVP, architecture and base decisions |
| 0.2 | 2026-10-26 | — | Added Testing (§14) and Documentation (§15) sections for the microservice. Redis: the project's existing instance is reused (new §5.5, ADR-005 updated, compose without its own Redis) |
| 0.3 | 2026-10-26 | — | Database engine analysis (§7.5, ADR-004); filters by conversation status and request status (RF-CHAT-31, §7.4); support handled by administrators; DP-01, 02, 04, 05, 06, 08 and 09 resolved; chat's own Redis Pub/Sub; contact-data warning (RF-CHAT-32) |
| 0.4 | 2026-11-06 | — | **Alignment with ServiYa's real stack** (after contrasting it with the code): (1) **`BIGINT` IDs**, not UUID — ServiYa uses `BIGINT` for users and requests; `client_message_id` remains an opaque client token. (2) **DB engine: MySQL 8.4**, not PostgreSQL — it is the project's engine (§6, §7, ADR-004 rewritten). (3) **Inverted notification model** (DP-04, ADR-011, §9.3): Notifications is a pure executor; **the chat decides and composes** the notification and emits a **command** over the existing `serviya.notifications` contract. (4) Exchange prefix **`serviya.*`** (already existing convention), not `marketplace.*`. (5) Real-status notes: the Requests/Users domain events are **not yet published** in the monolith (planned extraction); JWT is **HS256** with a shared secret (DP-03). |

---

## Index

1. [Purpose and scope](#1-purpose-and-scope)
2. [System context](#2-system-context)
3. [Requirements](#3-requirements)
   - 3.1 Functional requirements
   - 3.2 Non-functional requirements
   - 3.3 MVP
4. [Roadmap by phases](#4-roadmap-by-phases)
5. [Microservice architecture](#5-microservice-architecture)
6. [Technology stack](#6-technology-stack)
7. [Domain and data model](#7-domain-and-data-model)
8. [Interfaces: REST API and WebSocket protocol](#8-interfaces-rest-api-and-websocket-protocol)
9. [Asynchronous integration (RabbitMQ events)](#9-asynchronous-integration-rabbitmq-events)
10. [Security](#10-security)
11. [Scalability and reliability](#11-scalability-and-reliability)
12. [Deployment](#12-deployment)
13. [Decision log (ADR)](#13-decision-log-adr)
14. [Tests](#14-tests)
15. [Documentation](#15-documentation)
16. [Considerations and recommendations](#16-considerations-and-recommendations)
17. [Pending and resolved decisions](#17-pending-and-resolved-decisions)
18. [Glossary](#18-glossary)

---

## 1. Purpose and scope

This document guides the design and implementation of a **chat module** conceived from scratch as an **independent microservice** separate from the main backend (Java + Spring Boot). It captures the *what* (requirements), the *how* (architecture) and the *why* (decisions and discarded alternatives).

**Within scope**

- 1-to-1 chat between **client** and **offerer**.
- Stage 1: conversation **associated with a service request**.
- Stage 2: conversation **not associated** with a request (direct contact).
- Later stages: **attachments** and **support chat** (handled by the platform's **administrators**, not by a separate support role).

**Out of scope**

- Group chats.
- Voice or video calls.
- Sending push/email notifications (done by the Notifications module from chat events).

---

## 2. System context

The chat is an autonomous service: it has **its own code, database, deployment and lifecycle**. It communicates with the rest of the system only through explicit contracts: HTTP/WebSocket through the API Gateway and events through RabbitMQ.

```mermaid
flowchart LR
    FE[Web / mobile frontend] -->|HTTPS REST + WSS| GW[API Gateway]
    GW -->|/api/chat/**| CHAT[chat-service]
    GW -->|/api/**| CORE[Main backend<br/>Spring Boot]

    CORE -->|events: requests, users| MQ[(RabbitMQ)]
    MQ -->|consume| CHAT
    CHAT -->|events: messages, conversations| MQ
    MQ -->|consume| NOTIF[Notifications module]

    CHAT --- DB[(MySQL 8.4<br/>chat_db)]
    CHAT --- REDIS[(Existing Redis<br/>locks + rate limiting)]
    CHAT --- PUBSUB[(Redis Pub/Sub<br/>own to the chat)]
    CHAT -.phase 2.- CACHE[(Project<br/>Redis cache)]
    AUTH[Auth / JWT issuer] -.->|JWKS / public key| CHAT
```

**Guiding principles**

1. **Database per service.** The chat never reads tables from the main backend and nobody reads the chat's tables.
2. **Runtime autonomy.** If the main backend goes down, the chat keeps working for existing conversations.
3. **Asynchronous communication by default.** The chat learns about requests and users through events, not synchronous calls.
4. **The chat does not decide other domains' business rules.** It does not know *why* a request was cancelled; it only reacts to the event.

---

## 3. Requirements

Identifier convention: `RF-CHAT-XX` (functional), `RNF-CHAT-XX` (non-functional). The **Phase** column indicates in which stage it is delivered (see section 4). Priority according to MoSCoW: **M**ust, **S**hould, **C**ould, **W**on't (for now).

### 3.1 Functional requirements

#### Conversations

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| RF-CHAT-01 | The system must create a conversation between the client and the offerer **when the service request is created** (DP-01). | M | 1 |
| RF-CHAT-02 | There can only be **one** active conversation per service request. | M | 1 |
| RF-CHAT-03 | A user must be able to list their conversations ordered by most recent activity, with the last message and the number of unread messages. | M | 1 |
| RF-CHAT-31 | The conversation list must be **filterable by conversation status** (`ACTIVE`, `READ_ONLY`, …) and **by the associated request status** (the statuses handled by the Requests module), combinable with each other and with multi-value selection. In phase 2 the filter by type (`REQUEST`, `DIRECT`) is added. | M | 1 |
| RF-CHAT-04 | A user can only see and participate in conversations they are a participant of. | M | 1 |
| RF-CHAT-05 | When the request reaches a terminal status (e.g. rejected, cancelled or completed), the associated conversation becomes **indefinitely read-only**: it is kept and the history can be consulted, but no one can write and it is not reopened (DP-02). | M | 1 |
| RF-CHAT-06 | A **client** must be able to start a direct conversation with an offerer **without an associated request**. The offerer can reply, but cannot start this type of conversation (DP-05). | M | 2 |
| RF-CHAT-07 | There can only be one active direct conversation per client–offerer pair. | M | 2 |
| RF-CHAT-08 | A user must be able to archive/hide a conversation from their list without affecting the other participant. | S | 2 |
| RF-CHAT-09 | A user must be able to block another user so that they cannot write to them. | S | 2 |

#### Messages

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| RF-CHAT-10 | A participant must be able to send text messages in an active conversation. | M | 1 |
| RF-CHAT-11 | Messages must be delivered in **real time** to the other participant if they are connected. | M | 1 |
| RF-CHAT-12 | A user must be able to consult a conversation's history with pagination (from the most recent backwards). | M | 1 |
| RF-CHAT-13 | Messages must be displayed in a consistent order for both participants. | M | 1 |
| RF-CHAT-14 | The system must record up to which message each participant has read (read receipt). | M | 1 |
| RF-CHAT-15 | If the recipient is not connected, **the chat decides** to notify them: it composes a generic notification (without the content or a preview of the message) with the sender's name that it already has in `user_directory`, and emits a **notification command** so that the Notifications module only **delivers** it (push/email/in-app). Notifications does not decide or interpret the message (DP-04, ADR-011). | M | 1 |
| RF-CHAT-16 | If the client resends a message because it did not receive the server confirmation (network drop, timeout, reconnection), the system **must not store or deliver it twice**: it recognizes the resend by its `client_message_id` and responds with the already-stored message (idempotency). | M | 1 |
| RF-CHAT-17 | The system must validate the maximum message length (proposal: 2,000 characters). | M | 1 |
| RF-CHAT-32 | If a message appears to contain contact data (phone, email or link), the system must **warn** the sender about the risks of negotiating outside the platform, **without blocking** the message, and flag it for metrics (DP-06). | S | 1 |
| RF-CHAT-18 | The system must show the "typing…" indicator. | C | 2 |
| RF-CHAT-19 | The system must show the other participant's online status / last connection. | C | 2 |
| RF-CHAT-20 | A user must be able to delete one of their own messages (logical deletion, "message deleted" is shown). | C | 2 |

#### Attachments (phase 3)

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| RF-CHAT-21 | A participant must be able to attach images and documents (configurable allowed types, e.g. JPG, PNG, PDF). | M | 3 |
| RF-CHAT-22 | The system must validate maximum size and real type (MIME by content, not by extension). | M | 3 |
| RF-CHAT-23 | Attachments must only be downloadable by the conversation participants (signed URLs with expiration). | M | 3 |
| RF-CHAT-24 | The system must generate thumbnails for images. | C | 3 |

#### Support (phase 4)

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| RF-CHAT-25 | A user (client or offerer) must be able to open a support conversation, which is handled by an **administrator**. | M | 4 |
| RF-CHAT-26 | **Administrators** must see an inbox of open support conversations and be able to assign them to themselves. | M | 4 |
| RF-CHAT-27 | A support conversation must be able to be marked as resolved and reopened. | S | 4 |
| RF-CHAT-28 | An **administrator** must be able to consult (read-only) a reported client–offerer conversation, with an audit log of each access. | S | 4 |

#### Moderation and reports (cross-cutting)

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| RF-CHAT-29 | A participant must be able to report a message or conversation; the chat publishes an event for the Reports module. | S | 2 |
| RF-CHAT-30 | If a user is suspended/blocked on the platform, they must not be able to send messages. | M | 1 |

### 3.2 Non-functional requirements

| ID | Category | Requirement | Proposed goal (adjust) | Phase |
|---|---|---|---|---|
| RNF-CHAT-01 | Performance | Message delivery latency between connected participants. | p95 < 500 ms | 1 |
| RNF-CHAT-02 | Performance | Response time of read REST endpoints (list conversations, history). | p95 < 300 ms | 1 |
| RNF-CHAT-03 | Capacity | Concurrent WebSocket connections per instance. | ≥ 1,000 in MVP | 1 |
| RNF-CHAT-04 | Scalability | The service must be able to scale horizontally (several instances) without sticky sessions. | Design ready from MVP | 1 |
| RNF-CHAT-05 | Availability | Monthly service availability. | ≥ 99% (academic project) | 1 |
| RNF-CHAT-06 | Durability | A message acknowledged (ACK) to the sender is not lost. | 0 losses | 1 |
| RNF-CHAT-07 | Consistency | Total order of messages within each conversation. | Sequence per conversation | 1 |
| RNF-CHAT-08 | Reliability | Published events are not lost if RabbitMQ is momentarily unavailable. | Outbox pattern | 1 |
| RNF-CHAT-09 | Reliability | Processing of consumed events is idempotent. | Processed-events table | 1 |
| RNF-CHAT-10 | Security | All external traffic encrypted. | HTTPS / WSS at the gateway | 1 |
| RNF-CHAT-11 | Security | Authentication with the system's JWTs and per-participant authorization on each operation. | 100% of endpoints | 1 |
| RNF-CHAT-12 | Security | Per-user message sending limit (anti-spam). | e.g. 20 msg / 10 s | 1 |
| RNF-CHAT-13 | Security | Message content does not appear in logs. | Mandatory | 1 |
| RNF-CHAT-14 | Privacy | Defined personal data retention and deletion policy (Law 1581 of 2012 in Colombia, if applicable). | Documented | 2 |
| RNF-CHAT-15 | Resilience | If the main backend is unavailable, the chat keeps operating with existing conversations. | Mandatory | 1 |
| RNF-CHAT-16 | Resilience | Clients reconnect automatically and recover messages lost during the disconnection. | Mandatory | 1 |
| RNF-CHAT-17 | Observability | Structured logs (JSON) with correlation ID; health checks; basic metrics. | Mandatory | 1 |
| RNF-CHAT-18 | Maintainability | Hexagonal architecture; the domain does not depend on frameworks. | Review in PR | 1 |
| RNF-CHAT-19 | Maintainability | Test coverage in domain and use cases. | ≥ 80% in those layers | 1 |
| RNF-CHAT-20 | Portability | Reproducible deployment with Docker and its own `docker-compose`. | Mandatory | 1 |
| RNF-CHAT-21 | Documentation | Published contracts: OpenAPI (REST) and AsyncAPI (events and WebSocket). | Mandatory | 1 |
| RNF-CHAT-22 | Storage | Attachments outside the database (object storage). | Mandatory | 3 |

> **Note:** the numeric goals are reasonable proposals for a project of this size. Adjust them with the team according to the expected load and what can actually be measured.

### 3.3 MVP

The MVP corresponds to **Phase 1**: 1-to-1 chat associated with a service request, text only.

**Includes**

- RF-CHAT-01 to 05, 10 to 17, 30, 31 (filters by conversation and request status) and 32 (contact-data warning).
- Phase 1 NFRs (table above).
- A single instance in production, but **designed to scale** (broadcast between instances through the chat's own Redis Pub/Sub instance, see §5.5).
- Published contracts: OpenAPI + AsyncAPI.

**Does not include**

- Chat without a request, blocking between users, archiving, "typing…", presence, message deletion.
- Attachments, support, advanced moderation.
- Message editing (it is recommended never to implement it, or very late; it complicates the model and moderation).

**MVP acceptance criteria**

1. When a request is created, client and offerer see the conversation in their list without manual action.
2. A message sent by one appears in less than 1 s on the other's screen (both connected).
3. If the recipient is disconnected, on reconnecting they see the messages in order, and Notifications received the corresponding event.
4. Resending the same message (same `client_message_id`) does not create duplicates.
5. An authenticated third party trying to read or write in the conversation receives 403 / connection close.
6. When the request is cancelled, the conversation becomes read-only and its history remains available.
7. Restarting the chat container does not lose already-acknowledged messages.
8. Stopping RabbitMQ for a few minutes does not lose events: they are published when it returns.
9. The list correctly filters by conversation status, by request status and by both combined.
10. A message with a phone number is sent, but the sender sees the warning.

---

## 4. Roadmap by phases

| Phase | Name | Main content | Depends on |
|---|---|---|---|
| 0 | Foundations | Repository, hexagonal structure, Docker Compose, CI, health checks, JWT validation, RabbitMQ and Redis connection | Agreements with Auth and Gateway |
| 1 | **MVP** | Chat per request, text only, real time, history, reading, events | Requests and Users events |
| 2 | Direct chat | Conversations without a request, blocking, archiving, presence, "typing…", reports | Direct-contact business rules |
| 3 | Attachments | Upload/download with object storage, validation, optional antivirus | MinIO/S3 |
| 4 | Support | Support inbox for administrators, assignment, resolution, auditing | Role `ADMIN` in the JWT |

```mermaid
gantt
    dateFormat  YYYY-MM-DD
    title Tentative roadmap (adjust to the course calendar)
    section Foundation
    Phase 0 Foundations   :f0, 2026-11-02, 7d
    section Deliveries
    Phase 1 MVP           :f1, after f0, 21d
    Phase 2 Direct chat   :f2, after f1, 14d
    Phase 3 Attachments   :f3, after f2, 14d
    Phase 4 Support       :f4, after f3, 14d
```

---

## 5. Microservice architecture

### 5.1 Style: hexagonal architecture

The same philosophy of the main backend is kept: **School B** (the ports live in the `application` layer, not in `domain`), with organization by *feature* + layer. This allows someone who knows the Spring backend to recognize the structure even if the language changes.

```mermaid
flowchart TB
    subgraph IN[Input adapters]
        REST[HTTP REST<br/>FastAPI routers]
        WS[WebSocket gateway]
        CONS[RabbitMQ consumers]
    end
    subgraph APP[Application]
        UC[Use cases]
        PIN[Input ports]
        POUT[Output ports]
    end
    subgraph DOM[Domain]
        ENT[Entities, value objects,<br/>rules and invariants]
    end
    subgraph OUT[Output adapters]
        REPO[MySQL repositories]
        PUB[Outbox publisher → RabbitMQ]
        BUS[Real-time broadcast<br/>Redis Pub/Sub]
        STORE[Object storage<br/>phase 3]
    end
    REST --> PIN
    WS --> PIN
    CONS --> PIN
    PIN --> UC
    UC --> ENT
    UC --> POUT
    POUT -.implements.- REPO
    POUT -.implements.- PUB
    POUT -.implements.- BUS
    POUT -.implements.- STORE
```

**Dependency rule:** `infrastructure → application → domain`. The domain does not import FastAPI, SQLAlchemy, Pydantic, aio-pika or Redis.

### 5.2 Proposed folder structure

```text
chat-service/
├── src/chat_service/
│   ├── conversations/
│   │   ├── domain/            # Conversation, Participant, ConversationStatus, rules
│   │   ├── application/
│   │   │   ├── ports/         # in: use cases (interfaces) / out: repos, publishers
│   │   │   ├── commands/      # input dataclasses
│   │   │   └── use_cases/     # OpenRequestConversation, ListMyConversations, ...
│   │   └── infrastructure/
│   │       ├── http/          # FastAPI routers + Pydantic schemas
│   │       ├── persistence/   # SQLAlchemy models + repository adapters
│   │       └── messaging/     # request event consumers
│   ├── messaging/             # "messages" feature (Message, sending, history, reading)
│   │   ├── domain/
│   │   ├── application/
│   │   └── infrastructure/
│   │       ├── ws/            # WebSocket endpoint, local connection manager
│   │       └── realtime/      # Redis Pub/Sub adapter
│   ├── directory/             # local projections of users and requests
│   └── shared/
│       ├── domain/            # base errors, IDs, clock
│       ├── application/       # unit of work, event port
│       └── infrastructure/    # config, DB session, auth JWT, outbox, logging
├── migrations/                # Alembic
├── tests/
│   ├── unit/
│   ├── integration/
│   └── contract/
├── docs/
│   ├── adr/
│   ├── openapi.json           # generated
│   └── asyncapi.yaml
├── Dockerfile
├── docker-compose.yml
├── pyproject.toml
└── README.md
```

> The name `messaging` as a feature can be confused with RabbitMQ messaging; if the team prefers, call it `messages`.

### 5.3 MVP use cases

| Use case | Trigger | Output ports it uses |
|---|---|---|
| `OpenRequestConversation` | Request-enabled event | `ConversationRepository`, `EventPublisher` |
| `CloseRequestConversation` | Request cancelled/completed event | `ConversationRepository`, `RealtimeNotifier` |
| `SendMessage` | WebSocket (or REST as fallback) | `ConversationRepository`, `MessageRepository`, `RealtimeNotifier`, `EventPublisher`, `RateLimiter` |
| `GetConversationHistory` | REST | `MessageRepository` |
| `ListMyConversations` | REST | `ConversationReadModel` |
| `MarkAsRead` | WebSocket or REST | `ParticipantRepository`, `RealtimeNotifier` |
| `SyncUserProjection` | User events | `UserDirectory` |

### 5.4 Message sending flow

```mermaid
sequenceDiagram
    autonumber
    participant A as Client A (WS)
    participant I1 as chat-service instance 1
    participant DB as MySQL
    participant R as Redis Pub/Sub
    participant I2 as chat-service instance 2
    participant B as Client B (WS)
    participant O as Outbox relay
    participant MQ as RabbitMQ

    A->>I1: message.send {conversation_id, client_message_id, body}
    I1->>I1: Authorizes participant, validates, rate limit
    I1->>DB: TX: INSERT message (seq++) + INSERT outbox_event
    DB-->>I1: OK (or conflict on client_message_id → returns the existing one)
    I1-->>A: message.ack {client_message_id, message_id, seq, created_at}
    I1->>R: PUBLISH conv:{id} message.new
    R-->>I2: message.new
    I2-->>B: message.new
    O->>DB: reads pending outbox
    O->>MQ: chat.message.sent
    O->>DB: marks as published
```

Key points:

- **The ACK is sent after the commit**, never before (RNF-CHAT-06).
- The Redis broadcast is *best effort*: if B does not receive the `message.new`, it recovers it on reconnecting by requesting messages with `seq > last_known_seq` (RNF-CHAT-16).
- The event to RabbitMQ goes out through the **outbox**, not directly from the use case (RNF-CHAT-08).

### 5.5 Redis usage

The chat uses three Redis instances, each with a policy suited to what it stores:

| Instance | Owner | Use | Memory policy |
|---|---|---|---|
| **A — Locks / rate limiting** | Project (existing, shared) | Distributed locks and rate limiting for the whole system | When full, **rejects writes** (`noeviction`) |
| **B — Cache** | Project (planned, shared) | Cache | With key eviction (e.g. `allkeys-lru`) |
| **C — Chat Pub/Sub** | **Chat** (new, in its `docker-compose`) | Real-time message broadcast between chat instances | No persistence; memory and subscriber-buffer limits |

| Use in the chat | Instance | Key / channel pattern | TTL | If it fails or is full |
|---|---|---|---|---|
| Message sending rate limiting | A | `chat:rl:{user_id}:{ventana}` | Window duration | *Fail-open* with a per-instance in-memory limiter + metric and alert |
| WebSocket connection tickets | A | `chat:wsticket:{ticket}` | ~30 s | `503` on `POST /ws-tickets`; the client retries with backoff and meanwhile uses REST |
| Broadcast between instances (Pub/Sub) | **C** (DP-08) | Channels `chat:conv:{id}` and `chat:user:{id}` | Not applicable | Messages are stored anyway; the recipient recovers them via `sync`/REST |
| Presence and "typing…" (phase 2) | **B** (DP-09) | `chat:presence:{user_id}`, `chat:typing:{conv_id}` | 30–60 s | "Offline" is shown; does not affect messages |
| Distributed locks | **Not used** | — | — | Message order is guaranteed in MySQL (§7.3) |

**Why this distribution**

- **Tickets and rate limiting in A:** they must not disappear due to eviction (an evicted ticket breaks the WebSocket login and an evicted counter nullifies the limit), and their volume is minimal.
- **Pub/Sub in its own instance (C):** Redis serves the commands of each instance on a single main thread, so a high broadcast volume would compete with the system's locks and rate limiting. In addition, subscriber buffers count as used memory; on instance A, which rejects writes when full, a slow subscriber could end up blocking other modules' locks. With its own instance, the chat scales the broadcast without affecting the rest and, if in the future a single instance is not enough, it can migrate to Redis Cluster with sharded pub/sub without touching the other services.
- **Presence in B:** this is data that can be lost without harm; if evicted, someone appears "offline" for a few seconds.
- The chat **does not store messages or conversations in Redis**: the source of truth is MySQL.

**Mandatory rules on the shared instances (A and B)**

1. **Every key has a TTL.** Filling instance A affects locks and rate limiting for the whole system.
2. **Prefix `chat:`** on all keys.
3. **Own ACL user** (`chat`) restricted to `chat:*` keys and the necessary commands.
4. **Forbidden:** `KEYS`, `FLUSHDB`, `FLUSHALL` and O(N) operations on large collections.
5. **Memory budget agreed** with infrastructure (DP-10) and periodic measurement of usage per prefix (diagnostic job with `SCAN` + `MEMORY USAGE`, never on the critical path).

**Configuration of instance C (own)**

- No persistence (`save ""`, `appendonly no`): published messages are ephemeral by design.
- Bounded `maxmemory` and `client-output-buffer-limit pubsub` configured to disconnect slow subscribers (the client recovers with `sync`).
- Only accessible from the chat's internal network.

**Memory estimate in A (MVP):** with ~1,000 active users, tickets and counters occupy on the order of hundreds of KB.

**Output ports:** the application only knows `RateLimiter` and `WsTicketStore` (adapters over A), `RealtimeNotifier` (over C) and `PresenceStore` (over B, phase 2). Changing instance is a configuration change, without touching the domain or the use cases.

---

## 6. Technology stack

Recommendation for Python:

| Need | Recommended choice | Alternatives considered |
|---|---|---|
| Language | **Python 3.12+** | Node.js (TypeScript), Go, Java |
| Web framework + WebSocket | **FastAPI** (on Starlette, Uvicorn server) | Django Channels, Litestar |
| Validation / schemas | **Pydantic v2** (adapters only) | marshmallow |
| ORM / data access | **SQLAlchemy 2 (async)** + `asyncmy` driver (or `aiomysql`) | SQLModel, Tortoise ORM |
| Migrations | **Alembic** (Python-native; equivalent to the Flyway used by the project's Java microservices) | — |
| Database | **MySQL 8.4** (chat's own instance) — it is the project's engine; analysis in §7.5 | PostgreSQL, MongoDB, Cassandra/ScyllaDB (discarded, §7.5) |
| WS tickets and rate limiting | **Existing Redis** for locks/rate limiting (prefix `chat:`, ACL user) — §5.5 | Dedicated Redis |
| Broadcast between instances | **Chat's own Redis Pub/Sub** — §5.5 | RabbitMQ for fan-out; Pub/Sub on the locks instance |
| Presence (phase 2) | **Project's Redis cache** — §5.5 | — |
| Redis client | **redis-py** (`asyncio` mode) | — |
| RabbitMQ client | **aio-pika** (or **FastStream** if generated AsyncAPI is desired) | pika (synchronous) |
| JWT | **PyJWT** verifying **ES256 via JWKS** (DP-03, decision 2026-11-08; the issuer publishes the public key at `/.well-known/jwks.json` — the chat never has signing material). Cache the JWKS by `kid` | python-jose |
| Configuration | **pydantic-settings** (environment variables) | dynaconf |
| Tests | **pytest**, pytest-asyncio, httpx, **Testcontainers** | — |
| Quality | **Ruff** (lint + format), **mypy**, **import-linter** (verifies hexagonal layers) | flake8, black, pylint |
| Dependency management | **uv** or Poetry | pip + requirements |
| Logs | **structlog** (JSON) | standard logging |

**Why Python + FastAPI fits here:** the chat is an **I/O**-intensive service (many open connections waiting), not CPU-intensive. The `asyncio` model handles thousands of WebSockets per process with low consumption, FastAPI has native WebSocket support and generates OpenAPI automatically, and the learning curve is low.

**What is lost compared to Java/Spring:** libraries and conventions from the main backend are not reused, and the team must maintain two stacks. It is mitigated by keeping the same architecture (hexagonal, School B) and well-documented contracts.

> Verify the current stable versions of each library at the start of Phase 0 and pin them in `pyproject.toml`.

---

## 7. Domain and data model

### 7.1 Domain concepts

- **Conversation:** 1-to-1 channel. It has a **type** (`REQUEST`, `DIRECT`, `SUPPORT`), an optional **context** (`context_id` = request id when it is `REQUEST`) and a **status**: `ACTIVE` or `READ_ONLY` for request and direct conversations; `ACTIVE` or `RESOLVED` for support. There is no definitive closed state: read-only is indefinite (DP-02). `REQUEST` conversations also store a copy of the **current request status** (`context_status`) so they can filter without querying another service (§7.4).
- **Participant:** user within a conversation, with their **role** in it (`CLIENT`, `OFFERER`, `ADMIN`) and their `last_read_seq`. The `ADMIN` role only appears in support conversations.
- **Message:** immutable content with a **sequence** number within the conversation.
- **Local projections:** minimal copies of data from other services (users, requests) that the chat needs to authorize and display, maintained by events.

**Domain invariants**

1. A `REQUEST` conversation has exactly one `CLIENT` and one `OFFERER`.
2. Writing is only allowed in `ACTIVE` conversations.
3. Only participants can read or write. Exception (phase 4): an `ADMIN` can **read** a reported conversation; each access is audited.
4. The message sequence is strictly increasing and gap-free within a conversation.
5. A message does not change content after it is created (it can only be marked as deleted, phase 2).
6. A `DIRECT` conversation is only created by the client (DP-05).
7. In `REQUEST` conversations, `READ_ONLY` is definitive: they do not return to `ACTIVE` (DP-02).

> **Why `type` + `context_id` from the MVP:** it allows adding direct chat (phase 2) and support (phase 4) without migrating data or redesigning the table.

### 7.2 Proposed relational schema

```mermaid
erDiagram
    CONVERSATIONS ||--|{ CONVERSATION_PARTICIPANTS : has
    CONVERSATIONS ||--o{ MESSAGES : contains
    MESSAGES ||--o{ ATTACHMENTS : "phase 3"

    CONVERSATIONS {
        bigint id PK
        varchar type "REQUEST | DIRECT | SUPPORT"
        bigint context_id "request id, nullable"
        varchar status "ACTIVE | READ_ONLY | RESOLVED"
        varchar context_status "request status, nullable"
        datetime context_status_at "date of the event that set it"
        bigint last_seq
        datetime last_message_at
        datetime created_at
    }
    CONVERSATION_PARTICIPANTS {
        bigint conversation_id PK,FK
        bigint user_id PK
        varchar role "CLIENT | OFFERER | ADMIN"
        bigint last_read_seq
        datetime archived_at "phase 2"
        datetime joined_at
    }
    MESSAGES {
        bigint id PK
        bigint conversation_id FK
        bigint seq
        bigint sender_id
        char client_message_id "client opaque token (UUID char(36))"
        varchar kind "TEXT | SYSTEM | ATTACHMENT"
        json flags "e.g. [\"CONTACT_INFO\"]"
        text body
        datetime created_at
        datetime deleted_at "phase 2"
    }
    ATTACHMENTS {
        bigint id PK
        bigint message_id FK
        varchar storage_key
        varchar mime_type
        bigint size_bytes
    }
```

> **Types (MySQL 8.4):** all identifiers are `BIGINT` to align with the rest of ServiYa (users and requests are `BIGINT`). `context_id` stores the monolith's `request_id`. `client_message_id` is **not** a server id but an idempotency token generated by the client, so it is stored as `CHAR(36)` (a UUID from the frontend) and is never interpreted. `flags` uses a `JSON` column (MySQL has no native arrays). Dates are `DATETIME(6)` in UTC.

Technical support tables:

| Table | Purpose |
|---|---|
| `outbox_events` | Events pending publication to RabbitMQ (id, type, JSON payload, created_at, published_at). |
| `processed_events` | IDs of consumed events to guarantee idempotency. |
| `user_directory` | Projection: `user_id`, display name, avatar, status (active/suspended), `updated_at`. |
| `request_directory` | Projection: `request_id`, `client_id`, `offerer_id`, status, `updated_at`. |

**Key constraints and indexes**

> **MySQL 8.4 has no partial indexes (`WHERE ...`) like PostgreSQL.** The equivalent is a **generated column** that is `NULL` except for the type of interest, plus a normal unique index: in MySQL a `UNIQUE` index allows multiple `NULL`s, so uniqueness only applies to the marked rows. The same applies to the "support only" indexes.

```sql
-- One REQUEST conversation per request: generated column NULL except when type='REQUEST'
ALTER TABLE conversations
  ADD COLUMN request_ctx BIGINT
    GENERATED ALWAYS AS (IF(type = 'REQUEST', context_id, NULL)) VIRTUAL;
CREATE UNIQUE INDEX ux_conv_request ON conversations (request_ctx);

-- Sequence order and uniqueness
CREATE UNIQUE INDEX ux_msg_conv_seq ON messages (conversation_id, seq);

-- Send idempotency
CREATE UNIQUE INDEX ux_msg_client_id
  ON messages (conversation_id, sender_id, client_message_id);

-- A user's list and filters (§7.4)
CREATE INDEX ix_participant_user ON conversation_participants (user_id, conversation_id);
CREATE INDEX ix_conv_last_message ON conversations (last_message_at DESC, id DESC);

-- Support inbox for administrators (phase 4): composite key only for SUPPORT
ALTER TABLE conversations
  ADD COLUMN support_last_message_at DATETIME(6)
    GENERATED ALWAYS AS (IF(type = 'SUPPORT', last_message_at, NULL)) VIRTUAL;
CREATE INDEX ix_conv_support_inbox ON conversations (status, support_last_message_at DESC);
```

For direct chat (phase 2), the per-pair uniqueness is resolved with a generated `pair_key` column: `NULL` except when `type = 'DIRECT'`, with value `CONCAT(LEAST(user_a,user_b), ':', GREATEST(user_a,user_b))`, and a `UNIQUE` index on it (same generated-column + unique pattern).

### 7.3 Sequence assignment

Within the same transaction as the `INSERT` (MySQL 8.4 has no `RETURNING`, so the row is locked with `SELECT ... FOR UPDATE` and then incremented):

```sql
-- 1) Locks the conversation row and verifies that it is still active.
--    If it returns no row → nonexistent or read-only → the send is rejected.
SELECT last_seq
  FROM conversations
 WHERE id = :conversation_id AND status = 'ACTIVE'
   FOR UPDATE;

-- 2) The new seq is (read last_seq + 1). With the row already locked, no one else changes it.
UPDATE conversations
   SET last_seq = last_seq + 1, last_message_at = NOW(6)
 WHERE id = :conversation_id;
```

The `SELECT ... FOR UPDATE` locks the conversation row, which serializes sends **only within that conversation** (in a 1-to-1 chat contention is minimal) and at the same time verifies that it is still active.

### 7.4 Listing with status filters

To satisfy RF-CHAT-31 without calling the Requests module on every query, the request status is **denormalized** in the conversation (`context_status`), and it is updated when consuming the status-change event (§9.2).

```sql
-- Multi-valued filters are expressed with IN (...) and the adapter OMITS the clause
-- when the list is empty (MySQL has no arrays or ANY(array) like PostgreSQL).
-- The parts between /* ... */ are added by the repository only if there is a filter.
SELECT c.id, c.type, c.status, c.context_id, c.context_status,
       c.last_message_at,
       c.last_seq - p.last_read_seq AS unread_count,
       m.sender_id AS last_sender_id, m.body AS last_body, m.kind AS last_kind
  FROM conversation_participants p
  JOIN conversations c ON c.id = p.conversation_id
  LEFT JOIN messages m ON m.conversation_id = c.id AND m.seq = c.last_seq
 WHERE p.user_id = :user_id
   AND p.archived_at IS NULL
   /* AND c.status         IN (:statuses)          -- only if there are conversation statuses */
   /* AND c.context_status IN (:request_statuses)  -- only if there are request statuses   */
   AND (:cursor_ts IS NULL OR (c.last_message_at, c.id) < (:cursor_ts, :cursor_id))
 ORDER BY c.last_message_at DESC, c.id DESC
 LIMIT :limit;
```

Notes:

- **Multi-valued filters:** MySQL has no arrays; the repository builds an `IN (...)` with as many placeholders as values and **omits** the clause when the list is empty (user text is not interpolated: each value is a parameter). The tuple comparison `(last_message_at, id) < (:cursor_ts, :cursor_id)` does work in MySQL 8.
- **Scale:** a user has tens or hundreds of conversations, so the index by `user_id` reduces the set and the filters apply to few rows. There is no need for an index per filter combination.
- **Out-of-order events:** `context_status_at` (the event's `occurred_at`) is stored and any event older than the last applied one is ignored.
- **Unread:** `last_seq - last_read_seq`. When sending a message, the sender advances their own `last_read_seq` up to that message so it is not counted as unread.
- **Recently created conversation:** `last_message_at` is initialized with the creation date so it appears in the listing and in the correct order.
- **`context_status` values:** the chat stores the status as Requests publishes it (text), without interpreting it, except for the configurable list of terminal statuses that switch the conversation to read-only. Thus, if Requests adds a status, the filter works without changing the chat.

### 7.5 Database engine choice: relational or non-relational?

**Chat access patterns**

1. Store a message, increment the sequence and record the event in the outbox **in a single transaction**.
2. Read a conversation's history by sequence range (key + range access).
3. List a user's conversations with filters (status, request status, type), ordered by activity and with unread counts.
4. Guarantee uniqueness: one conversation per request, one direct per client–offerer pair, one message per `client_message_id`.
5. Update projections (*upsert*) from events, idempotently.

**Estimated volume (order of magnitude):** 10,000 requests/month × 30 messages ≈ 300,000 messages/month ≈ 3.6 M/year, a few GB with indexes. Even multiplied by 100, it remains within what MySQL handles comfortably using partitioning.

> **Project decision:** the engine is **MySQL 8.4**, the same one used by the monolith and `notifications-service`. The analysis below confirms that a **relational** database covers the five patterns; it is kept relational (PostgreSQL was previously proposed) to avoid introducing a third engine to operate. The practical differences with PostgreSQL are already applied in §7.2–§7.4 (no partial indexes → generated columns; `JSON` instead of `JSONB`; no `RETURNING` → `SELECT ... FOR UPDATE`; `FULLTEXT` instead of `GIN/tsvector`).

| Criterion | MySQL 8.4 (relational, the project's) | MongoDB | Cassandra / ScyllaDB |
|---|---|---|---|
| Message + sequence + outbox transaction | Native (InnoDB) | Multi-document only with *replica set* (also in development); more configuration | No transactions between tables; the outbox as designed is not possible |
| History by conversation and range | Very good with index `(conversation_id, seq)` | Very good | Excellent, its ideal case at massive scale |
| Listing with combined filters and unread | Direct (join + indexes) | Requires denormalizing into per-participant documents | One table per query; combined filters are difficult |
| Uniqueness and idempotency | Unique indexes; "partial" via generated column (§7.2) | Unique and partial indexes | Only with lightweight transactions (LWT), expensive |
| Flexible schema (attachments, system messages) | `JSON` columns | Native | Limited |
| Write scale | Vertical + partitioning; enough for tens to hundreds of millions of messages | Horizontal with *sharding* | Linear horizontal, for billions |
| Consistency | Strong | Configurable | Eventual / adjustable |
| Team knowledge and operation | Already used throughout the project | New technology | New and complex (multi-node cluster recommended) |

**Conclusion: a non-relational database is not necessary, and the MySQL the project already operates is enough.**

- **MongoDB** provides nothing that MySQL with `JSON` columns does not cover, and it complicates the outbox transaction.
- **Cassandra/ScyllaDB** solve a scale problem that this project does not have, at the cost of losing transactions, simple uniqueness and flexible filters, which are exactly what the chat needs.
- **MySQL 8.4** covers all the patterns with strong guarantees (InnoDB) and reuses the engine and the team's knowledge. PostgreSQL would also work, but it would add one more engine to the operation without benefit for this volume.

**Recommendations about MySQL**

- **Chat's own instance** (not a database inside the main backend's server), to scale and back up independently.
- **Partitioning of `messages`** when it exceeds a few tens of millions of rows. Prefer partitioning by `KEY`/`HASH(conversation_id)`: in MySQL partitioned tables **every unique/primary key must include the partition column**, so the PK would be `(conversation_id, id)` or `(conversation_id, seq)` and `(conversation_id, seq)` remains unique. If archiving by age is needed, evaluate date-range partitioning and adjust uniqueness.
- **Connection pool** (ProxySQL, or the SQLAlchemy/`asyncmy` pool) if several chat instances are deployed.
- **Message search** (if requested in the future): `FULLTEXT` index on `body` (`ngram` parser for Spanish/CJK as needed) before thinking about a separate search engine.

**When to reconsider a non-relational one**

- Sustained writes of thousands of messages per second or hundreds of millions of rows where partitioning is no longer enough.
- In that case, the recommended option is **hybrid**: conversations, participants, projections and outbox remain in MySQL, and only the `messages` history moves to Cassandra/ScyllaDB. The `MessageRepository` port of the hexagonal architecture allows that change without touching the domain or the use cases.

---

## 8. Interfaces: REST API and WebSocket protocol

### 8.1 REST API (through the Gateway)

Public prefix: `/api/chat/v1`. All require `Authorization: Bearer <JWT>`.

| Method | Path | Description | Phase |
|---|---|---|---|
| `GET` | `/conversations?status=&request_status=&type=&cursor=&limit=` | Lists my conversations (last message, unread). `status` and `request_status` accept several comma-separated values and are combined with each other; `type` from phase 2 | 1 |
| `GET` | `/conversations/{id}` | Conversation detail | 1 |
| `GET` | `/conversations/by-request/{requestId}` | Conversation associated with a request | 1 |
| `GET` | `/conversations/{id}/messages?before_seq=&after_seq=&limit=` | History paginated by sequence | 1 |
| `POST` | `/conversations/{id}/messages` | Send via REST (fallback if WS is not available) | 1 |
| `POST` | `/conversations/{id}/read` | Mark read up to `seq` | 1 |
| `POST` | `/ws-tickets` | Issues a one-time ticket to open the WebSocket | 1 |
| `POST` | `/conversations` | Open a direct conversation with an offerer | 2 |
| `POST` | `/blocks` / `DELETE /blocks/{userId}` | Block / unblock | 2 |
| `POST` | `/conversations/{id}/attachments` | Request attachment upload (signed URL) | 3 |
| `GET` | `/support/conversations?status=&assigned_to=` | Support inbox (`ADMIN` only) | 4 |
| `GET` | `/admin/conversations/{id}/messages` | Audited read of a reported conversation (`ADMIN` only) | 4 |

Internal endpoints (not exposed by the gateway): `GET /health/live`, `GET /health/ready`, `GET /metrics`.

**Errors:** uniform format aligned with the main backend (recommended: RFC 9457 *Problem Details*):

```json
{
  "type": "https://marketplace/errors/conversation-read-only",
  "title": "The conversation is read-only",
  "status": 409,
  "code": "CHAT_CONVERSATION_READ_ONLY",
  "traceId": "c3f1..."
}
```

**Pagination:** by cursor (sequence or `last_message_at`), not by `offset`, so that new messages arrive without disordering the pages.

### 8.2 WebSocket

- **URL:** `wss://<gateway>/api/chat/v1/ws?ticket=<ticket>`
- **A single connection per client** (device/tab), multiplexing all its conversations.
- **Format:** JSON with a common envelope.

```json
{
  "type": "message.send",
  "id": "b7c1...",          
  "payload": { }
}
```

| Direction | `type` | Payload | Phase |
|---|---|---|---|
| C → S | `message.send` | `conversation_id`, `client_message_id`, `body` | 1 |
| S → C | `message.ack` | `client_message_id`, `message_id`, `seq`, `created_at`, `warnings` (e.g. `CONTACT_INFO`, RF-CHAT-32) | 1 |
| S → C | `message.new` | full message | 1 |
| C → S | `conversation.read` | `conversation_id`, `seq` | 1 |
| S → C | `conversation.read_updated` | `conversation_id`, `user_id`, `seq` | 1 |
| S → C | `conversation.status_changed` | `conversation_id`, `status`, `context_status` | 1 |
| S → C | `conversation.created` | conversation | 1 |
| C → S | `sync` | list of `{conversation_id, last_seq}` after reconnecting | 1 |
| S → C | `error` | `code`, `message`, `ref_id` | 1 |
| C ↔ S | `ping` / `pong` | — | 1 |
| C → S | `typing.start` / `typing.stop` | `conversation_id` | 2 |
| S → C | `presence.changed` | `user_id`, `online`, `last_seen` | 2 |

**Protocol rules**

- The server closes the connection with code `4401` if the ticket is invalid, and `4403` if the user is suspended.
- *Heartbeat* every ~25 s to traverse proxies and detect dead connections.
- The client retries with exponential *backoff* with jitter and, on reconnecting, sends `sync`.
- Incoming messages with a maximum size (e.g. 8 KB per frame) to prevent abuse.

---

## 9. Asynchronous integration (RabbitMQ events)

### 9.1 Conventions

- **Exchange** of type *topic* per emitting domain: `serviya.requests`, `serviya.users`, `serviya.chat` (prefix `serviya.*`, same as the `serviya.notifications` exchange the project already operates).
- **Routing key:** `<domain>.<entity>.<event>` in past tense, e.g. `chat.message.sent`.
- **Common envelope** for all events:

```json
{
  "event_id": "uuid",
  "event_type": "chat.message.sent",
  "event_version": 1,
  "occurred_at": "2026-10-26T12:00:00Z",
  "producer": "chat-service",
  "correlation_id": "uuid",
  "data": { }
}
```

- **At-least-once** delivery: consumers must be idempotent (`processed_events`).
- Each consumption queue has its **DLQ**.

> **Common envelope still to be ratified in ServiYa.** This envelope is a proposal from the chat. Today the only event the project publishes (`notification.requested.v1`, exchange `serviya.notifications`) uses a different format and an **encrypted** payload. The ServiYa team must **establish a standard event envelope** for all services before Phase 1 (it is an open pending item on the monolith side, not something the chat can assume is already done). The `*_id`s of `data` are **`BIGINT`** (ServiYa ids), not UUID.

### 9.2 Events the chat consumes

> **They do not exist yet in the monolith.** Today ServiYa does not publish Requests or Users domain events to the bus (internal cross-domain flows use Spring in-process application events, which do not leave the process). Publishing these events is **planned** work of the monolith extraction and is **blocking for the chat MVP**. See the infrastructure document (§4 and §5).

| Event | Producer | Action in the chat | Phase |
|---|---|---|---|
| `requests.service_request.created` | Backend – Requests | Updates `request_directory`; opens the `REQUEST` conversation (DP-01) | 1 |
| `requests.service_request.status_changed` | Backend – Requests | Updates `context_status` (filters, §7.4) and notifies it over WS; if the new status is terminal, switches the conversation to `READ_ONLY` indefinitely (DP-02) | 1 |
| `users.user.registered` / `updated` | Backend – Auth/Profiles | Updates `user_directory` (name, avatar) | 1 |
| `users.user.suspended` / `reactivated` / `deleted` | Backend – Auth | Blocks or reactivates sending; on `deleted`, anonymizes | 1 |

> **Terminal statuses (DP-11, already resolved by ServiYa's code):** `REJECTED`, `CANCELLED`, `COMPLETED`, `RESCHEDULED` and `NOT_PROVIDED` are terminal (`RequestStatus.isTerminal()`). `PENDING`, `ACCEPTED` and `PRESUMABLY_COMPLETED` are **not**. That is the list that switches the conversation to `READ_ONLY`.

### 9.3 Events the chat publishes

| Event | Expected consumers | Key data | Phase |
|---|---|---|---|
| `chat.conversation.created` | Metrics | `conversation_id`, `type`, `context_id`, participants | 1 |
| `chat.message.sent` | Metrics | `conversation_id`, `message_id`, `sender_id`, `recipient_ids`, `recipient_online`, `flags`. **Without content or preview** (DP-04) | 1 |
| `notification.requested.v1` (command) | **Notifications** (existing `serviya.notifications` contract) | Notification **already composed by the chat**: recipient, channel(s) and generic text (“You have a new message from {name}”). **Without the message body** | 1 |
| `chat.conversation.read_only` | Metrics (optional) | `conversation_id`, reason | 1 |
| `chat.message.reported` | Reports | `message_id`, `reporter_id`, reason | 2 |
| `chat.support.ticket_opened` / `resolved` | Support, Metrics | `conversation_id`, `user_id` | 4 |

> **Important decision (ADR-011, revised for ServiYa):** the Notifications module is a **pure executor** — it only delivers in the modalities needed (push/email/in-app) and **does not decide or interpret** the message. That is why:
> - **The chat decides** whether to notify (it already knows `recipient_online`) and **composes** the generic text with the sender's name it has in `user_directory`.
> - The chat **emits the `notification.requested.v1` command** over the contract ServiYa already uses (exchange `serviya.notifications`), just as the monolith does today. Notifications only delivers it.
> - `chat.message.sent` is no longer consumed by Notifications: **it remains only as a domain event for Metrics** (and it still has no content, for privacy, DP-04).
> - The notification command **does not** carry the message body, only the generic text already composed.

### 9.4 Outbox pattern

1. The use case stores the business change and the event in `outbox_events` in **the same transaction**.
2. A *relay* process (background task of the same service) reads the pending ones, publishes with *publisher confirms* and marks `published_at`.
3. If RabbitMQ fails, the events wait in the table; nothing is lost.

---

## 10. Security

### 10.1 Authentication

- The chat **does not issue** tokens: it validates the JWTs issued by the Auth module.
- **ES256 signature** validation with the **JWKS** public key (DP-03; the issuer publishes `/.well-known/jwks.json`, see the infrastructure document), plus `exp`, `iss` and `aud` (the ES256 token already carries them; they are mandatory to validate). Configure `jws-algorithms: ES256` explicitly (library defaults are usually RS256).
- The gateway can also validate, but the chat **always validates** (defense in depth; never trust only injected headers).

### 10.2 WebSocket authentication with a ticket

Browsers do not allow custom headers in the WebSocket *handshake*, and putting the JWT in the URL exposes it in gateway logs. Therefore:

1. The client calls `POST /api/chat/v1/ws-tickets` with its normal JWT.
2. The chat generates a random ticket, stores it in Redis with a TTL of ~30 s associated with the `user_id`.
3. The client opens `wss://.../ws?ticket=...`; the chat consumes it (atomic delete) and associates the connection with the user.
4. When the original JWT expires, the server can close the connection (`4401`) to force renewal.

### 10.3 Authorization

- Each operation verifies that the user is a participant of the conversation **in the use case**, not only in the adapter.
- The creation of `REQUEST` conversations only occurs through system events, not at the user's request.
- In phase 2, only a client can create `DIRECT` conversations (DP-05); it is validated that the recipient is an active offerer and that there is no block.
- In phase 4, the support inbox and the reading of reported conversations require the `ADMIN` role from the JWT, and each moderation read is recorded in an audit log.

### 10.4 Other measures

- **Rate limiting** of sends per user on the rate-limiting Redis instance (in addition to the gateway's general limit), with controlled *fail-open* according to §5.5.
- **Origin validation** (`Origin`) in the WebSocket handshake against an allowed list.
- **Content:** plain text is stored; escaping against XSS is the frontend's responsibility when rendering. Never render HTML from messages.
- **Logs:** never log the message `body` or tokens.
- **Secrets:** only through environment variables / *Docker secrets*, never in the repository.
- **Attachments (phase 3):** short-lived signed URLs, real MIME validation, maximum size, regenerated file names.

---

## 11. Scalability and reliability

| Topic | Strategy |
|---|---|
| Several instances | Each instance keeps a local map `user_id → connections`. To deliver to a user connected to another instance, it publishes to the chat's own Redis Pub/Sub instance (`chat:conv:{id}` or `chat:user:{id}`). Sticky sessions are not required. |
| Reconnection | The client sends `sync` with its last `seq` per conversation; the server returns what is missing. |
| Idempotency | `client_message_id` unique per sender and conversation. |
| Order | Sequence per conversation assigned in the DB. |
| Durability | ACK only after commit; events through outbox. |
| Main backend down | The chat uses its local projections; there are no synchronous calls on the critical path. |
| Redis Pub/Sub (C) down | Degradation: messages are stored and recovered via `sync`/REST; only the instant delivery between instances is lost. `/health/ready` reports a degraded status. |
| Redis A full (rejects writes) | The chat cannot issue tickets or update counters: it responds `503` on tickets, applies the in-memory limiter and logs an alert. Already-open connections keep working. See §5.5. |
| Cache Redis (B, phase 2) down | Presence and "typing…" are shown as unknown; messages and conversations are not affected. |
| RabbitMQ down | Events wait in the outbox. |
| Graceful shutdown | On receiving SIGTERM: stop accepting connections, send close `1001` to the clients (they reconnect to another instance), finish the relay. |

---

## 12. Deployment

- Multi-stage Docker image, non-root user, `HEALTHCHECK` against `/health/live`.
- Its own `docker-compose.yml` with: `chat-service`, `chat-db` (MySQL 8.4, the project's engine) and `chat-pubsub` (Redis dedicated to Pub/Sub). RabbitMQ, Gateway and the **Redis locks/rate-limiting and cache instances** are **shared** and are reached through a common **external Docker network** (see the infrastructure document).
- Alembic migrations run as a step prior to startup (one-off `migrate` service or entry command).
- Configuration 100% through environment variables; include a documented `.env.example`.

Illustrative example:

```yaml
services:
  chat-service:
    build: .
    env_file: .env
    depends_on:
      chat-db: { condition: service_healthy }
      chat-pubsub: { condition: service_healthy }
    # REDIS_URL        → shared locks/rate-limiting instance (redis://chat:***@redis-coord:6379/0)
    # REDIS_PUBSUB_URL → own instance (redis://chat-pubsub:6379/0)
    # REDIS_CACHE_URL  → shared cache instance, from phase 2
    networks: [chat-internal, marketplace-shared]

  chat-db:
    image: mysql:8.4
    command: --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci
    environment:
      MYSQL_DATABASE: chat_db
      MYSQL_USER: ${CHAT_DB_USER}
      MYSQL_PASSWORD: ${CHAT_DB_PASSWORD}
      MYSQL_ROOT_PASSWORD: ${CHAT_DB_ROOT_PASSWORD}
    volumes: [chat-db-data:/var/lib/mysql]
    healthcheck:
      test: ["CMD", "mysqladmin", "ping", "-h", "localhost"]
    networks: [chat-internal]

  chat-pubsub:
    image: redis:7
    command: >
      redis-server --save "" --appendonly no
      --maxmemory 256mb
      --client-output-buffer-limit pubsub 32mb 8mb 60
    healthcheck:
      test: ["CMD", "redis-cli", "ping"]
    networks: [chat-internal]

volumes:
  chat-db-data:

networks:
  chat-internal:
  marketplace-shared:
    external: true
```

> Only `chat-service` is on the shared network; the database and `chat-pubsub` remain isolated on the chat's internal network. The `chat-pubsub` memory values are a starting point and are adjusted with load tests. Since the shared Redis instances are external to the compose, the service must not fail at startup if they take time to respond: it retries and reports `ready = false` meanwhile.

---

## 13. Decision log (ADR)

Summarized format. Each ADR must also exist as a file in `docs/adr/NNNN-titulo.md` (see the complementary document).

### ADR-001 — Chat as an independent microservice
- **Context:** the chat has a very different load and usage pattern from the rest (persistent connections, real time).
- **Decision:** separate service with its own DB, communication through the gateway and events.
- **Consequences:** + independent scaling and deployment, free technology. − data duplication (projections), eventual consistency, more operations.

### ADR-002 — Python + FastAPI
- **Decision:** Python 3.12+, FastAPI, asyncio.
- **Alternatives:** Node.js (excellent for real time, but the team does not master it equally), Java/Spring (reuses knowledge, but the goal is independence and Spring's reactive stack has a steeper curve), Go (superior performance, high curve).
- **Consequences:** fast development, automatic OpenAPI; a second stack to maintain.

### ADR-003 — Native WebSocket with its own JSON protocol
- **Alternatives:** STOMP (useful in Spring, unnatural in Python), Socket.IO (adds its own protocol and a mandatory client library), SSE + POST (unidirectional, simpler but two channels), *long polling*.
- **Decision:** native WebSocket, over versioned JSON, REST as fallback.
- **Consequences:** maximum control and zero client dependencies; heartbeat and reconnection must be implemented.

### ADR-004 — Own MySQL 8.4 for messages (no non-relational database)
- **Context:** it was evaluated whether the chat needs a non-relational database (full analysis in §7.5). ServiYa operates MySQL in the monolith and in `notifications-service`.
- **Alternatives:** PostgreSQL, MongoDB, Cassandra/ScyllaDB, hybrid model.
- **Decision:** **MySQL 8.4** in the chat's own instance, the project's same engine. It covers the five access patterns with transactions (InnoDB), uniqueness (unique indexes; "partial" via generated column) and JSON, and the expected volume is well below its limits. PostgreSQL was discarded to avoid introducing a third engine without benefit for this volume.
- **Consequences:** + strong guarantees, simple outbox, flexible filters, a single engine to operate across the project. − no native partial indexes (emulated with generated columns), no `RETURNING` (`SELECT ... FOR UPDATE` is used), limited horizontal write scale.
- **Revisit if:** thousands of messages per second are sustained or partitioning is not enough → move only `messages` to Cassandra/ScyllaDB (hybrid model).

### ADR-005 — Redis distribution: shared instances + own Pub/Sub
- **Context:** the project already operates a locks and rate-limiting instance (rejects writes when full) and plans another cache one with eviction.
- **Alternatives:** everything on the locks instance; a single Redis dedicated to the chat; RabbitMQ for real-time fan-out; sticky sessions at the gateway.
- **Decision:** tickets and rate limiting on the existing locks/rate-limiting instance; Pub/Sub on a **chat's own instance** (DP-08); presence on the cache instance (DP-09). Logical isolation by `chat:` prefix and ACL user on the shared ones.
- **Consequences:** + real-time traffic does not affect the system's locks or rate limiting and scales separately; each piece of data is on the instance whose policy suits it. − one more instance to operate (inside the chat's compose) and a dependency on the cache instance for phase 2.

### ADR-006 — Local projections fed by events
- **Alternative:** query the main backend over HTTP on each operation.
- **Decision:** the chat keeps minimal copies of users and requests.
- **Consequences:** autonomy and low latency; eventual consistency (seconds). An initial load mechanism (*backfill*) is required.

### ADR-007 — Generic conversation model (`type` + `context_id`)
- **Decision:** a single table for `REQUEST`, `DIRECT` and `SUPPORT`.
- **Consequence:** phases 2 and 4 do not require a redesign.

### ADR-008 — Sequence per conversation + `client_message_id`
- **Decision:** total order by `seq` assigned in the DB and idempotency by an id generated in the client.
- **Alternatives:** ordering by timestamp (clocks and ties), UUIDv7 only (does not guarantee the absence of gaps to detect missing ones).

### ADR-009 — Transactional outbox
- **Decision:** every event goes out through `outbox_events`.
- **Consequence:** zero losses in exchange for a small delay and one more table.

### ADR-010 — One-time ticket for the WebSocket
- **Decision:** see §10.2.
- **Alternatives:** JWT in the query string (leaks into logs), JWT in the first message (leaves unauthenticated connections open for a moment; acceptable as plan B), cookies (requires same domain and CSRF protection).

### ADR-011 — Notifications as a pure executor; the chat decides and composes
- **Context:** in ServiYa the Notifications module must be limited to the **delivery logic** (push/email/in-app) and not exercise logic over the message. The existing `serviya.notifications` / `notification.requested.v1` contract already works that way: it receives a ready notification and only delivers it.
- **Decision:** **the chat decides** whether to notify (it knows `recipient_online`) and **composes** the generic text (it has the sender's name in `user_directory`), and emits the `notification.requested.v1` command over the existing contract. Notifications only delivers, without deciding or interpreting. The domain event `chat.message.sent` remains **only for Metrics** and still has no content (DP-04).
- **Alternatives:** have Notifications consume `chat.message.sent` and decide/compose (rejected: it would give it the chat's business logic and couple both modules).
- **Consequences:** + Notifications remains generic and reusable; + it reuses the contract that already exists. − the chat takes on the decision and the text template, and needs the sender's name in its projection.

### ADR-012 — Request status denormalized in the conversation
- **Context:** RF-CHAT-31 requires filtering by request status.
- **Alternatives:** call Requests on every listing (synchronous coupling and slowness); join with `request_directory` on each query (valid, but more costly than a column).
- **Decision:** `context_status` column in `conversations`, updated by the `status_changed` event with protection against out-of-order events (`context_status_at`).
- **Consequences:** fast and autonomous filters; eventual consistency of seconds with respect to Requests.

### ADR-013 — Warn, not block, contact data
- **Context:** risk that the parties close the deal outside the platform (DP-06).
- **Decision:** server-side detection (regular expressions for phones, emails and links) inside the `SendMessage` use case; the message is stored and delivered, the ACK includes `warnings` and the message keeps `flags` for metrics.
- **Consequences:** the user is not frustrated with false positives (prices, addresses, codes); detection is easy to evade, so it is dissuasive, not a barrier. The rule lives in the domain and can be hardened later without changing the protocol.

---

## 14. Tests

> **Adapt to the project:** if the project already defines a testing strategy (naming conventions, minimum coverage, CI pipeline, course templates), this section is adjusted to it. The tools are recommendations for Python; what is non-negotiable is that the areas marked as **Mandatory** are covered.

### 14.1 Chat test pyramid

```mermaid
flowchart TB
    E2E["E2E / smoke<br/>few: critical MVP flows"]
    CON["Contract<br/>consumed/published events, REST and WS"]
    INT["Integration<br/>adapters with real MySQL, Redis and RabbitMQ"]
    UNIT["Unit<br/>domain and use cases — the majority"]
    E2E --- CON --- INT --- UNIT
```

The hexagonal architecture is what makes this pyramid cheap: the use cases are tested with in-memory *fakes* of the ports (`ConversationRepository`, `RealtimeNotifier`, `RateLimiter`…), without bringing up infrastructure.

### 14.2 What is mandatory and what is recommended

| Microservice area | Type | Level | What to verify at minimum |
|---|---|---|---|
| Domain (entities and invariants) | Unit | **Mandatory** | The invariants of §7.1; `ACTIVE → READ_ONLY` with no return in `REQUEST`; `ACTIVE ↔ RESOLVED` in support; only the client creates `DIRECT`; immutable messages |
| Use cases | Unit with port fakes | **Mandatory** | A non-participant does not read or write; nothing is written in read-only; a suspended user does not send; idempotency by `client_message_id`; event added to the outbox; contact-data detection flags the message and returns `warnings` without blocking it (include cases that must **not** be detected, such as prices) |
| MySQL repositories | Integration (Testcontainers) | **Mandatory** | Unique indexes (§7.2), `seq` assignment without gaps, cursor pagination, listing with unread; filters by conversation status, by request status and combined; out-of-order status events ignored |
| Send concurrency | Integration | **Mandatory** | N simultaneous sends to the same conversation → `seq` 1..N, without duplicates or gaps |
| Outbox relay | Integration (MySQL + RabbitMQ) | **Mandatory** | Publishes pending ones; with the broker down it does not mark as published or lose events; resumes when it returns |
| Event consumers | Integration | **Mandatory** | Same `event_id` twice → a single effect; invalid payload → DLQ; `service_request.created` opens the conversation; `status_changed` updates `context_status`; terminal status → definitive read-only |
| Authentication | Unit + integration | **Mandatory** | Expired JWT, invalid signature, incorrect `iss`/`aud` → 401 |
| WebSocket ticket | Integration (Redis) | **Mandatory** | A valid ticket connects; reused or expired → close `4401`; the key has a TTL |
| REST API | Integration (`httpx` + FastAPI app) | **Mandatory** | Status codes and error format of §8.1; 403 to non-participants; pagination |
| WebSocket protocol | Integration | **Mandatory** | `message.send` → `message.ack` → `message.new` to the other participant; `sync` after reconnection returns what is missing; heartbeat; `4401/4403` closes; oversized frame rejected |
| Consumed event contracts | Contract | **Mandatory** | Real samples of the Requests and Users events validate against the chat's `asyncapi.yaml` schema |
| Published event contracts | Contract | **Mandatory** | Each generated `chat.*` event validates against its schema and its `event_version` |
| REST contract | Contract | **Mandatory** | The exported `openapi.json` does not change incompatibly without a version bump (diff in CI) |
| Architecture rules | Static (`import-linter`) | **Mandatory** | `domain` does not import `application` or `infrastructure`; no internal layer imports FastAPI, SQLAlchemy, Pydantic, redis or aio-pika |
| Shared Redis usage | Integration | **Mandatory** | Every key written by the chat has the `chat:` prefix and a TTL (test that does `SCAN chat:*` and verifies `TTL > 0`) |
| Degradation with Redis full or down | Integration | **Mandatory** | Simulate a write error (OOM) and failure: tickets → `503`, rate limiting falls back to the in-memory limiter, messages keep being stored (§5.5, §11) |
| Broadcast between instances | Integration (two app instances + `chat-pubsub`) | Recommended | A message sent on instance 1 reaches a client connected on instance 2; with `chat-pubsub` down, the client recovers it via `sync` |
| Rate limiting | Integration | Recommended | Exceeding the threshold produces `error` with a limit code; passing the window allows again |
| MVP E2E (isolated chat) | E2E with *stub* producer | **Mandatory** | Publish a fake `service_request.created` → conversation appears → two WS clients exchange messages → `chat.message.sent` is published |
| Performance | Load (Locust or k6) | Recommended before closing the MVP | RNF-CHAT-01 (p95 < 500 ms) and RNF-CHAT-03 (≥ 1,000 connections per instance) |
| Dependency and image security | Static (`pip-audit`, Trivy) | Recommended | No known critical vulnerabilities; no secrets in the repo |
| Attachments (phase 3) | Integration with MinIO | **Mandatory in phase 3** | Real MIME, maximum size, signed URL only for participants, expiration |
| Support (phase 4) | Unit + integration | **Mandatory in phase 4** | Only `ADMIN` sees the inbox and reads reported conversations; each read is audited; a non-administrator receives 403 |

### 14.3 Organization and tools

```text
tests/
├── unit/            # domain and use cases, no I/O, very fast
│   └── fakes/       # in-memory implementations of the ports
├── integration/     # Testcontainers: MySQL, Redis, RabbitMQ
├── contract/        # validation against openapi.json and asyncapi.yaml
│   └── samples/     # sample payloads agreed with other teams
└── e2e/             # MVP flow with stub producer
```

| Need | Recommended tool |
|---|---|
| Runner | `pytest` + `pytest-asyncio` |
| Test HTTP / WS client | `httpx`, FastAPI/Starlette test client, `websockets` |
| Real infrastructure in tests | `testcontainers` (MySQL, Redis, RabbitMQ) |
| Test data | Own *Builders* or `factory-boy` |
| Contract validation | `jsonschema` against the AsyncAPI/OpenAPI schemas |
| Coverage | `pytest-cov` |
| Architecture | `import-linter` |
| Load | Locust or k6 |

### 14.4 Guidelines

- **Coverage:** ≥ 80% in `domain` and `application` (RNF-CHAT-19). In `infrastructure`, what matters is that the integration tests of the table exist, not the percentage.
- **Names that describe behavior:** `test_no_participante_no_puede_enviar_mensaje`, `test_evento_duplicado_no_crea_segunda_conversacion`.
- **An integration test never depends on another**; each one creates its data and cleans up (or uses a reverted transaction).
- **No fixed `sleep`s** in asynchronous tests; wait for conditions with a *timeout*.
- **CI:** on each PR, lint, types (`mypy`), `import-linter`, unit and contract run; integration and E2E on each PR if time allows, or at minimum before merging to the main branch.
- **Shared contract samples:** the payloads in `tests/contract/samples/` are agreed with the producer teams; when their events change, they must update the sample in the same PR as the version change.

---

## 15. Documentation

> **Adapt to the project:** if the project already uses a documentation structure (wiki, backend `docs/` folder, course templates, ADR format), it is reused and linked from here instead of duplicating it. What is essential is that each artifact marked as **Mandatory** exists, in the format the project uses.

### 15.1 What to document in the microservice

| Artifact | Level | Format / how it is produced | Location |
|---|---|---|---|
| This guide | **Mandatory** | Markdown, updated with each decision | `docs/guia-microservicio-chat.md` |
| ADRs | **Mandatory** | Markdown with the §15.3 template; one per decision | `docs/adr/NNNN-titulo.md` |
| REST API | **Mandatory** | OpenAPI generated by FastAPI, exported in CI and versioned | `docs/openapi.json` |
| Events and WebSocket protocol | **Mandatory** | AsyncAPI written by hand (or generated if FastStream is used); includes RabbitMQ channels and WS messages | `docs/asyncapi.yaml` |
| README | **Mandatory** | Markdown, minimum content in §15.2 | Repository root |
| Environment variables | **Mandatory** | `.env.example` with a comment per variable | Repository root |
| Redis usage | **Mandatory** | Table of keys, channels, TTL and budget (keep §5.5 up to date) | This guide |
| Runbook | Recommended (mandatory if there is a real deployment) | Markdown, minimum content in §15.4 | `docs/runbook.md` |
| Diagrams (context, components, critical sequences) | Recommended | Mermaid inside Markdown | This guide / `docs/` |
| Docstrings | Recommended | In ports and use cases: what they do, errors they throw | Code |
| Changelog | Recommended | `CHANGELOG.md` following *Keep a Changelog* | Repository root |

### 15.2 Minimum README content

1. What the service is, what it does and what it **does not** do (link to this guide).
2. Prerequisites: Docker, `marketplace-shared` network, access to the shared RabbitMQ and Redis.
3. How to bring it up, run migrations and execute each type of test.
4. Environment variables (link to `.env.example`).
5. Links to `openapi.json`, `asyncapi.yaml` and the ADRs folder.
6. How to test the WebSocket manually (obtain a ticket and connect with a simple client).

### 15.3 ADR template

```markdown
# ADR-NNNN: Short title

- **Status:** Proposed | Accepted | Superseded by ADR-XXXX | Obsolete
- **Date:** YYYY-MM-DD
- **Deciders:** names

## Context
What problem or constraint forces a decision.

## Decision
What was decided, in one or two sentences.

## Alternatives considered
- Option A — why not.
- Option B — why not.

## Consequences
Positive, negative and what will need to be watched.
```

The ADR-001 to 013 of §13 are the starting point: they are moved to individual files when accepted.

### 15.4 Minimum runbook content

- How to verify that the service is healthy (`/health/live`, `/health/ready`, logs, key metrics).
- Messages in the DLQ: how to inspect them, fix and requeue.
- Outbox that grows without being published: what to review (RabbitMQ connection, credentials, relay stopped).
- Redis full or down: symptoms in the chat, impact on the rest of the system and who to notify.
- How to relaunch the initial load of projections (`user_directory`, `request_directory`).
- How to scale or restart instances and what users will see (automatic reconnection).

### 15.5 Guidelines

- **Documentation lives next to the code** and is updated in the same PR as the change that affects it; the PR is not approved if a contract changes without updating OpenAPI/AsyncAPI.
- **Contracts are the source of truth:** if the code and the contract differ, it is a bug.
- **Contract versioning:** an incompatible change in an event bumps `event_version` and both versions coexist during the transition; in REST `/v2` is created.
- **Diagrams as code** (Mermaid) so they are visible on GitHub/GitLab and kept up to date.
- **Document the why**, not just the what: that is what the ADRs are for.

---

## 16. Considerations and recommendations

**Design**

- **Start with the contract.** Write `asyncapi.yaml` and the REST schemas first, agree on them with frontend and backend, and then implement.
- **The domain in pure Python.** Use `dataclasses` in domain and application; Pydantic only in adapters. Enforce the rule with `import-linter` in CI.
- **Do not implement message editing.** If requested, prefer "delete and resend".
- **System messages** (`kind = SYSTEM`) for milestones: "The request was accepted", "The conversation was closed". They provide context and avoid confusing screens.
- **Dates in UTC** always on the server; the frontend converts to the user's zone.

**Product and business**

- **Disintermediation (DP-06: warn).** The chat is the channel through which the parties could exchange phone numbers and close outside. Phones, emails and links are detected and the sender is warned without blocking (ADR-013). Refine the regular expressions with real examples to avoid false positives with prices and addresses, and use the `flags` to measure whether the phenomenon grows. Note: the profile already exposes `whatsapp_number`, so it is worth deciding what role each channel has.
- **Notifications without content (DP-04).** More private and simple; in exchange, the notification gives no context. If reconsidered, the change is to add a field to the event and bump `event_version`.
- **Retention:** define how long closed conversations are kept and what happens when an account is deleted (recommended: anonymize the sender, do not delete the other participant's messages).

**Implementation**

- **Testcontainers** for integration tests with real MySQL, Redis and RabbitMQ.
- **WebSocket test client** (script or minimal HTML page) from Phase 0 to debug without depending on the frontend.
- **Light load tests** before closing the MVP (e.g., Locust or k6) to validate RNF-CHAT-01 and 03.
- **A single Uvicorn process per container**; scale with more containers, not with more *workers* inside the same one (it simplifies the connection map).
- **Initial load of projections:** agree on an internal endpoint or a *dump* to populate `user_directory` and `request_directory` the first time, since the events only bring future changes.

**Risks**

| Risk | Impact | Mitigation |
|---|---|---|
| The main backend does not publish the events on time | Blocks the MVP | Agree on contracts in Phase 0; producer *mock* for development |
| Gateway without adequate WebSocket support | Blocks real time | Test the *upgrade* in Phase 0 |
| Projection desynchronization | Users see old data or authorizations fail | Idempotency, DLQ, *backfill* and reprocessing |
| Team unfamiliar with asyncio | Concurrency bugs, event loop blockages | Forbid synchronous libraries on the async path; PR review |
| Filling the shared Redis | Affects locks and rate limiting for the whole system | Mandatory TTL, prefix and ACL, memory budget (DP-10), specific test (§14) |

---

## 17. Pending and resolved decisions

### 17.1 Resolved

| ID | Question | Decision | Date | Where it impacts |
|---|---|---|---|---|
| DP-01 | At what point of the request is the chat enabled? | **When the request is created** | 2026-10-26 | RF-CHAT-01, §9.2 |
| DP-02 | What happens to the chat when the request is closed? | **Indefinite read-only** | 2026-10-26 | RF-CHAT-05, §7.1 |
| DP-04 | Does the event carry content/preview, and who decides and composes the notification? | It does **not** carry content. **The chat decides and composes**; it emits `notification.requested.v1` over the existing contract and Notifications only delivers. `chat.message.sent` remains only for Metrics (revised 2026-11-06, ADR-011) | 2026-10-26 / 2026-11-06 | RF-CHAT-15, §9.3, ADR-011 |
| DP-05 | Who starts a direct chat (without a request)? | **Only the client** | 2026-10-26 | RF-CHAT-06, §7.1, §10.3 |
| DP-06 | Contact data detection? | **Warn** without blocking | 2026-10-26 | RF-CHAT-32, ADR-013 |
| DP-08 | Where does the Pub/Sub live? | **Chat's own instance**, separate from locks and rate limiting | 2026-10-26 | §5.5, ADR-005, §12 |
| DP-09 | Where does presence live? | **Project's cache instance** | 2026-10-26 | §5.5, ADR-005 |
| — | Who handles support? | The **administrators** (role `ADMIN`), not a separate support role | 2026-10-26 | RF-CHAT-25 to 28, §7.1 |

### 17.2 Pending

| ID | Question | Options | Owner | Status |
|---|---|---|---|---|
| DP-03 | JWT signing algorithm? | HS256 (shared secret) / **ES256 with JWKS** | Auth team | **Resolved (2026-11-08): ES256 + JWKS.** The auth team centralizes authentication (`guia-implementacion-auth.md`): monolith, notif and chat become *resource servers* that verify ES256 by public key. The chat must point to ES256/JWKS from the start (do not build against HS256). `iss`/`aud`/`kid`/`typ` are now present |
| DP-07 | Message retention policy | — | PO + legal | Open |
| DP-10 | Chat memory budget on the locks/rate-limiting instance | Value in MB + alert threshold | Infra | Open |
| DP-11 | Which request statuses are terminal (switch the chat to read-only)? | List according to the Requests state machine | Requests team | **Resolved by the code:** `REJECTED`, `CANCELLED`, `COMPLETED`, `RESCHEDULED`, `NOT_PROVIDED` (`RequestStatus.isTerminal()`); `PENDING`/`ACCEPTED`/`PRESUMABLY_COMPLETED` are not |

---

## 18. Glossary

| Term | Definition |
|---|---|
| ACK | Server confirmation that a message was stored. |
| ADR | *Architecture Decision Record*, a brief record of an architecture decision. |
| AsyncAPI | Specification for documenting event- and WebSocket-based APIs, analogous to OpenAPI. |
| Backfill | Initial load of historical data into a projection. |
| DLQ | *Dead Letter Queue*, the queue where messages that could not be processed go. |
| Denormalize | Storing a copy of a piece of data in another table to query it without joins or calls to another service. |
| Fan-out | Broadcasting the same message to several recipients or instances. |
| Idempotency | Property by which repeating an operation produces the same result as doing it once. |
| JWKS | Set of public keys published by the JWT issuer to verify signatures. |
| Outbox | Pattern that stores events in the DB within the same transaction and publishes them afterwards. |
| Projection | Local and simplified copy of data from another service, maintained by events. |
| Seq | Sequence number of a message within its conversation. |
