# notifications-service — extraction of the notifications module

> First microservice extracted from the monolith (Strangler Fig, `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` §7.4 step 1).
> Branch: `feature/notifications-microservice`. Code: `backend/notifications-service/` (service),
> `backend/api-gateway/` (gateway) and `backend/serviya/.../notifications/` (client that remains in the monolith).

---

## 1. Summary

| Before | After |
|---|---|
| `notifications` module inside the monolith (40 files). | Independent Spring Boot service with its **own DB** (`serviya_notifications`). |
| The other modules called `notify(...)` **in memory**, within their transaction. | They call the **same** `notify(...)`, which now leaves a command in a transactional **outbox**; a relay publishes it to **RabbitMQ** and the service consumes it. |
| The recipient's email was read from `users` at send time. | The monolith resolves it and it travels **sealed** (AES-GCM) in the message. |
| `GET /api/v1/notifications`, `POST /{id}/read`, `GET /notification-channels` were served by the monolith. | The service serves them; the **API gateway** routes them. The frontend does not change. |

No caller in the monolith changed code: `NotificationServicePort.notify(...)` keeps its signature.

---

## 2. Dependency analysis (state prior to extraction)

### 2.1 What `notifications` used from other modules (outgoing)

| Dependency | Where | How it was resolved |
|---|---|---|
| `users.UserQueryServicePort` + `users.domain.User` (recipient email) | `EmailApiAdapter` | The email travels in the message. The service no longer knows about `users`. |
| `shared.security.CurrentUser` (JWT id) | `NotificationController` | The service validates the JWT on its own (same `JWT_SECRET`, verification only). |
| `shared.lock.DistributedLock` (lock in `redis-coord` for the retry) | `NotificationRetryScheduler` | `SELECT … FOR UPDATE SKIP LOCKED` on its own DB. No external lock. |
| `shared.coordination.CoordinationAvailability` (degraded mode D-07/1a) | `NotificationDeliveryService` | Own port + `PING` polling with an ACL user that **can only** do `PING`. Removed from the monolith (it was its only consumer). |
| `shared.events.DomainEventPublisherPort` | `NotificationDeliveryService` | Own adapter (internal service events). |
| `shared.exceptions.ResourceNotFoundException` | `NotificationDeliveryService` | Own exception. |

Conclusion: it was a **leaf** of the graph, with a single business dependency (`users`, for the email).

### 2.2 Who used `notifications` (incoming)

Only through `NotificationServicePort.notify(...)` and the `ChannelName` enum:

| Module | Classes | Calls |
|---|---|---|
| users | `UserAuthenticationService`, `UserService`, `UserDeletionService` | welcome, role acquired, password reset and change, notice for deleted account |
| requests | `ServiceRequestCommandService`, `RescheduleProposalService`, `RequestMaintenanceService` | lifecycle of requests and proposals, expirations |
| reports | `ReportService`, `RequestReportService`, `ServiceFeedbackReportService`, `ClientFeedbackReportService` | reports and their resolution |
| admin | `AdminService`, `ModerationService` | ban, role revocation, moderation |

All the calls happened **inside the caller's business transaction**. That is why synchronous HTTP was not used:
a service outage would have brought down or desynchronized those operations.

### 2.3 Database

- `notifications.user_id` → **FK to `users`** (`ON DELETE CASCADE`). It is removed: `users` lives in another DB. Users
  are deleted logically (soft delete), so the cascade was not used in practice.
- `notification_deliveries` → FK to `notifications` and to `notification_channels`: both tables travel together and are kept.
- No query from another module read these tables (verified: neither JPQL nor native SQL outside the module).

### 2.4 Frontend

`frontend/serviya/src/shared/api.js` → `notificationApi` (3 endpoints). Same routes and same JSON behind the gateway,
so **there are no changes in the frontend**. Only `nginx.conf` changes, which now points to the gateway.

---

## 3. Resulting architecture

```
 Browser ──▶ nginx (frontend :8081) ──▶ API GATEWAY (:8080) ──┬──▶ monolith (backend:8080)
                                                              │        │  @Transactional business
                                                              │        │  + INSERT notification_outbox
                                                              │        ▼
                                                              │   relay (every 1 s, SKIP LOCKED)
                                                              │        │ publisher confirms
                                                              │        ▼
                                                              │   RabbitMQ  exchange serviya.notifications
                                                              │        │ routing key notification.requested.v1
                                                              │        ▼
                                                              └──▶ notifications-service (:8082)
                                                                       ├─ idempotent consumer (eventId)
                                                                       ├─ DB serviya_notifications (Flyway)
                                                                       ├─ REST inbox /api/v1/notifications/**
                                                                       ├─ email AFTER_COMMIT ─▶ Brevo
                                                                       └─ scheduled retry (SKIP LOCKED)
```

### 3.1 Decisions and discarded alternatives

| Decision | Discarded alternative | Reason |
|---|---|---|
| **RabbitMQ + Transactional Outbox** (M3) | Synchronous HTTP; Redis Streams | The notification must be confirmed or reverted with the business, and a service outage must not affect it. Redis (`redis-coord`) is for coordination only. |
| **Email in the message** | Internal users API on each send | Eliminates the synchronous coupling with identity. Cost: the email travels over the bus (mitigated with sealing, §5). |
| **Own DB + Flyway** with `ddl-auto: validate` (M25) | Sharing the monolith's MySQL | Data per service (§7.1.3). The schema is reproducible and versioned. |
| **`FOR UPDATE SKIP LOCKED`** for the retry and the relay | Distributed lock in `redis-coord` | The service owns its DB; with ≥2 replicas each row is processed by only one, without additional infrastructure. |
| **API gateway** (Spring Cloud Gateway) from now on | Extra rule in nginx | It is the delivery requirement (§7.0) and the facade of the strangling: each future extraction will be one more route. |

---

## 4. `notification.requested` v1 contract

Producer: `NotificationOutboxPersistenceAdapter` (monolith). Consumer: `NotificationRequestedListener` (service).
Canonical example: `backend/notifications-service/src/test/resources/contracts/notification-requested.v1.json`.

| Field | Type | Required | Description |
|---|---|---|---|
| `schemaVersion` | int | yes | `1`. Any other version is rejected and goes to the DLQ. |
| `eventId` | UUID | yes | Unique per request. **Idempotency key** (`notifications.source_event_id` UNIQUE). |
| `occurredAt` | ISO-8601 | no | Time of the request. |
| `userId` | long | yes | Recipient (identity id). |
| `type`, `title`, `message` | string | yes | Same as before (`welcome`, `password_reset`, …). |
| `entityType`, `entityId` | string, long | no | Referenced entity (e.g. `SERVICE_REQUEST`, 9). |
| `channels` | [string] | no | `INTERNAL`, `EMAIL`. Empty = `INTERNAL`. Unknown ones are ignored. |
| `sealed` | base64 | no | AES-256-GCM of `{recipientEmail, protectedData}`. `null` if there is nothing sensitive. |

**Topology**: exchange `serviya.notifications` (topic) → queue `notifications-service.notification-requested`
(durable, with dead-letter) → DLX `serviya.notifications.dlx` → `notifications-service.notification-requested.dlq`.
The queue is declared by **both** sides with the same arguments: if the monolith publishes before the service's first
startup, the message waits in the queue instead of being discarded.

**Evolution**: adding optional fields is compatible, because the consumer ignores unknown ones. Changing or removing
a field requires `schemaVersion` 2 and routing key `notification.requested.v2` (both coexisting during deployment).

---

## 5. Guarantees and failure modes

| Situation | What happens |
|---|---|
| The business operation rolls back | The outbox row as well: **the notification does not go out** (same as before). |
| RabbitMQ down | Business keeps working. Rows accumulate in `notification_outbox` (with `attempts`/`last_error`) and go out when it returns. |
| notifications-service down | Messages wait in the durable queue. The frontend inbox returns an error until it returns. |
| Duplicate message (≥1 delivery) | Discarded by `eventId` (prior check + UNIQUE for the race between consumers). |
| Invalid message or sealed with another key | Straight to the **DLQ**, no retries (`AmqpRejectAndDontRequeueException`). |
| Transient failure while consuming (DB) | 4 attempts with backoff (1 s → 10 s) and then to the DLQ. |
| Brevo fails | The delivery stays `FAILED` and the scheduler retries it (max. 3 attempts). `password_reset` is not retried (without the link it is useless). |
| `redis-coord` down (with polling active) | Emails are deferred (D-07/1a) and the retry **does not** spend attempts until Redis returns. |

**Consistency**: the notification appears in the inbox ~1 s after the commit (relay interval). Before it was
immediate. It is an accepted consequence of the decoupling (eventual consistency).

---

## 6. Security

- **Payload sealing**: the email and `protectedData` (the reset link carries a token) remain at rest in the
  outbox and in the queue. They are encrypted with AES-256-GCM and the shared key `NOTIFICATIONS_PAYLOAD_KEY`, with an AAD bound
  to the v1 contract. Thus the original rule is preserved: *the token never touches a table in plaintext*. A common test vector
  (`PayloadSealerTest` in both projects) locks in the compatibility.
- **Email at rest** in the service: `recipient_email` column encrypted (VARBINARY, the service's own key `ENCRYPTION_KEY`),
  necessary so that the retry can resend without asking identity.
- **JWT**: the service only **verifies** (HS256, same SHA-256 derivation as `JwtService`). **Difference from the
  monolith**: it does not revalidate against `users` whether the account is still active, so a banned user keeps access to *their*
  inbox until the token expires (`JWT_EXPIRATION_MS`, 1 h). See pending items (§9).
- **Authorization denied by default** (`anyRequest().denyAll()`), the opposite of the monolith's `permitAll` (§3.1).
  `markAsRead` still validates ownership (`findByIdAndUserId`): no IDOR (B14).
- **Fail-fast** if `JWT_SECRET`, `ENCRYPTION_KEY` or `NOTIFICATIONS_PAYLOAD_KEY` are missing, or if they are weak.
- **Redis**: ACL user `svc-notifications-coord` with `resetkeys resetchannels +@connection +ping`, no access to keys.

---

## 7. Operation

### 7.1 New environment variables (`.env`)

| Variable | Who | Note |
|---|---|---|
| `RABBITMQ_USER`, `RABBITMQ_PASSWORD` | monolith, service, rabbitmq | |
| `NOTIFICATIONS_PAYLOAD_KEY` | monolith **and** service | **The same** in both. ≥ 32 random characters. |
| `NOTIFICATIONS_ENCRYPTION_KEY` | service | Different from the monolith's `ENCRYPTION_KEY`. |
| `NOTIFICATIONS_DB_USER/PASSWORD`, `NOTIFICATIONS_MYSQL_ROOT_PASSWORD` | service, notifications-mysql | |
| `REDIS_SVC_NOTIFICATIONS_COORD_PASSWORD` | service, Redis ACL | The ACL must be **regenerated** (`render-acl.sh`). |
| `GATEWAY_CORS_ALLOWED_ORIGINS` | gateway | Optional; by default, the same origins the monolith had. |
| `EMAIL_*` | service | Moved from the monolith to the service. |

### 7.2 Startup

```bash
docker compose up -d --build                                                          # without Redis
docker compose -f docker-compose.yml -f infra/redis/docker-compose.redis.yml up -d --build   # with Redis (enables D-07/1a polling)
```

Local run without Docker: the gateway listens on `:8080` and waits for the monolith at `MONOLITH_URI`
(by default `http://localhost:8079`; start the monolith with `SERVER_PORT=8079`) and for the service at `:8082`.

### 7.3 Dead-letter queue

RabbitMQ console: http://localhost:15672, queue `notifications-service.notification-requested.dlq`. A message in
the DLQ is a contract or key error, not a transient failure. To reprocess it after fixing the cause, use the
*Move messages* option of the console towards the exchange `serviya.notifications` with the routing key `notification.requested.v1`.

### 7.4 Migrate the existing notifications (only once)

The old tables remain in the monolith's DB (`ddl-auto: update` does not drop tables). To preserve the history
(run in **Git Bash**; PowerShell 5.1 corrupts the pipe encoding):

```bash
source .env
docker compose exec -T mysql mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" \
    --no-create-info --complete-insert --skip-triggers "$DB_NAME" notifications notification_deliveries \
  | docker compose exec -T notifications-mysql mysql -u"$NOTIFICATIONS_DB_USER" -p"$NOTIFICATIONS_DB_PASSWORD" serviya_notifications
```

- The channel ids (1 = INTERNAL, 2 = EMAIL) match because Flyway seeds them with those ids.
- Migrated rows do not have `source_event_id` or `recipient_email`: they are visible in the inbox, but an old EMAIL delivery
  in `FAILED` is no longer resent (it stays `FAILED`).
- Once the above is verified, the old monolith tables can be dropped (`DROP TABLE notification_deliveries,
  notifications, notification_channels;`). In a new DB they are no longer created (`mysql/01_create_database.sql`).

---

## 8. Tests

| Project | Tests |
|---|---|
| notifications-service | 30 unit tests (delivery/retry, idempotency, consumer and DLQ policy, sealing with shared vector, JWT compatible with the monolith, Brevo never throws) + **4 integration** with real MySQL 8.4 and RabbitMQ 4.1 (Testcontainers): bus → DB → REST inbox, duplicates, isolation between users, `markAsRead`, `SKIP LOCKED`, encryption at rest and DLQ. |
| monolith | Client (`NotificationServiceTest`), JSON contract and sealing (`NotificationOutboxPersistenceAdapterTest`, `PayloadSealerTest`), relay (`NotificationOutboxPublisherTest`). Full suite: same results as `main` (3 prior environmental errors: `contextLoads` without H2 and `PiiAttributeConverterTest`). |
| api-gateway | 4 real routing tests against two test HTTP backends (destination per route, CORS resolved at the edge without forwarding `Origin`). |

> **Docker Engine 29 + Testcontainers 1.21.3** (version of the Boot 3.5.5 BOM): Docker detection fails with an
> HTTP 400 and the integration tests are **silently skipped** (also the monolith's Redis ones). To run them:
> `./mvnw test "-DargLine=-Dapi.version=1.44"`.

---

## 9. Pending items and known debt

1. **Account revalidation in the service** (immediate ban): today it waits for the JWT to expire. Options: shorter
   token TTL, or a `user.banned` event that the service consumes (local block list).
2. **Inbox rate limiting**: the monolith's global `api-default` ceiling no longer covers `/api/v1/notifications/**`.
   It can be applied at the gateway with `RequestRateLimiter` over Redis.
3. **JWT validation at the gateway** (§7.7): today each service validates; centralizing it is optional.
4. **Generic outbox**: the outbox is specific to notifications. When `metrics` is extracted (step 2), generalize it
   for domain events (`RequestStatusChangedEvent`, …).
5. **Systemic bug CONFIRMED in `main` (outside the scope of this extraction, not fixed in the monolith)**: after
   B10, **31 entities** have `@Version` but **no** domain carries the version, and all the `update`s do
   `repository.save(mapper.toEntity(domain))`. The entity comes out with `version = null` and Hibernate rejects it.
   Reproduced in Docker: `PATCH /api/v1/users/me/profile` → **500** with
   `DataIntegrityViolationException: Detached entity with generated id '21' has an uninitialized version value 'null':
   UserProfileEntity.version`. It predictably affects any update (profiles, requests, proposals,
   metrics, reports, users…). Proposed fix: carry `version` into the domain and map it in both directions (as
   `NotificationDeliveryPersistenceMapper` does in the service), or update by loading the managed entity. The
   `GlobalExceptionHandler` also does not log generic exceptions, which hid the problem.
