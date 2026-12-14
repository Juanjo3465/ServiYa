# APIs between monolith modules

> Status: **Contracts, consumer migration, BFF and acyclic graph completed**
> (2026-11-08). Defines the public contracts and the mechanism for modules to stop depending
> on foreign `domain`, `infrastructure` and persistence ports. `metrics`, `notifications`,
> `profiles` and `services` are leaves; the BFF composes the cross-cutting reads. The ArchUnit rules are
> absolute and the module graph is acyclic.
> See `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` §7 and `ModuleBoundaryTest`.

## Change log

| Date | Change | Status |
|---|---|---|
| 2026-11-08 | ArchUnit module-boundary rules with a frozen baseline (`ModuleBoundaryTest`). | Completed |
| 2026-11-08 | Contracts increment 1: `shared.contract`, `notifications.api`, `users.api`; event contracts with `String`/`boolean`. | Completed |
| 2026-11-08 | Increment 2A: catalog cluster contracts (`profiles.api` + `services.api`), batch reads and facades. | Completed |
| 2026-11-08 | Increment 2B: `requests` migrated to `profiles.api`/`services.api`; baseline reduced. | Completed |
| 2026-11-08 | Increment 3: `requests.api`, `feedback.api` and `metrics.api` contracts with facades and tests. | Completed |
| 2026-11-08 | `feedback` migration → `requests.api`; new feedback tests. | Completed |
| 2026-11-08 | `users` migration → `profiles.api` in `AccountController`. | Completed |
| 2026-11-08 | New `statistics` module; `shared` remains a pure kernel (absolute rule). | Completed |
| 2026-11-08 | Increment 4: `reports.api` contract + facade and tests. | Completed |
| 2026-11-08 | `RequestLookupApi` to break the bean cycle; full test gate enabled (H2 + ENCRYPTION_KEY). | Completed |
| 2026-11-08 | `reports` migration → `profiles.api`, `requests.api`, `services.api`, `feedback.api`, `users.api` and `notifications.api`; baseline **272 → 263**. | Completed |
| 2026-11-08 | `services` migration → `metrics.api`, `profiles.api` and `feedback.api`; `RequestCountApi` breaks the bean cycle; baseline **263 → 183**. | Completed |
| 2026-11-08 | `metrics`/`notifications` migration → `feedback.api` and `UserContactApi`; baseline **183 → 176**. | Completed |
| 2026-11-08 | `users` migration → `notifications.api`, `requests.api` and `profiles.api`; baseline **176 → 160**. | Completed |
| 2026-11-08 | `profiles` migration → `metrics.api` and `services.api`; baseline **160 → 136**. | Completed |
| 2026-11-08 | `services` search filters resolved via `profiles.api` (name and geolocation); baseline **136 → 130**. | Completed |
| 2026-11-08 | Contracts extended for `admin`: `getAllRoles`, `patchProfile`, feedback search, subtype reports and shared constants. | Completed |
| 2026-11-08 | `admin` migration to the public APIs; baseline **130 → 0** and absolute ArchUnit rules (no freeze). | Completed |
| 2026-11-08 | New `bff` module: public showcase and offerer summary moved from `profiles`. | Completed |
| 2026-11-08 | `bff`: service search/detail/listing moved from `services`; `services` becomes a leaf. | Completed |
| 2026-11-08 | `bff`: tag-metrics, client metrics and own metrics; `metrics` becomes a leaf. | Completed |
| 2026-11-08 | Mail adapter moved to `config.integration`; `notifications` becomes a leaf. | Completed |
| 2026-11-08 | Deterministic cycle test + leaf-module rule; acyclic graph. | Completed |

## 1. Convention

Each module publishes a single package:

```
com.parosurvivors.serviya.<modulo>.api
    <Modulo>QueryApi.java
    <Modulo>CommandApi.java
    dto/*.java
```

- The implementation lives in `<modulo>.application.api` (a `@Component` facade) and delegates
  to the existing use cases. The internal ports are not moved yet.
- The DTOs are `record`s with primitives, IDs, `java.time`, `java.math` and
  `shared.contract` types. They never expose JPA entities, `domain` or `infrastructure`.
- Enums that cross boundaries travel as `String` (status, role, profile type, report type).
  A tag's sentiment travels as `boolean positive`.
- Paginated searches use `shared.contract.PageResult<T>`; Spring's `Page`/`Pageable` are not
  exposed.
- Single lookups return `Optional`; commands throw JDK or `shared.contract` exceptions. The API
  does not import another module's internal exceptions.

## 2. Contracts implemented (Increment 1)

### `shared.contract`

| Type | Use |
|---|---|
| `PageResult<T>` | Neutral pagination for the APIs. |
| `Roles` | `CLIENT`, `OFFERER`, `ADMIN` constants for roles that cross modules. |

Event contract changes in `shared.events.domain`:

- `RequestStatusChangedEvent`: `previousStatus`/`newStatus` are now `String`.
- `TagRef`: it is now `(Long tagId, boolean positive)`.

This removes `shared`'s dependencies on `requests.domain` and `feedback.domain`. The frozen
ArchUnit baseline dropped from 24 to 15 violations for the kernel.

### `notifications.api`

| Type | Content |
|---|---|
| `Channel` | `INTERNAL`, `EMAIL`. |
| `NotificationCommand` | Recipient, type, title, message, entity, channels and protected data. |
| `NotificationCommandApi` | `void notify(NotificationCommand command)`. |

The `NotificationCommandApiFacade` facade translates `Channel` into the internal `ChannelName`
enum and delegates to `NotificationServicePort` (transactional outbox untouched).

### `users.api`

| Interface | Operations |
|---|---|
| `UserQueryApi` | `findById`, `search`, `getRoles`, `getRoleAssignments`, `findUserIdsByRole`, `hasRole`. |
| `UserCommandApi` | `createUserAccount`, `changeEmail`, `changePassword`, `banUser`, `unbanUser`, `assignRole`, `revokeRole`, `removeRole`, `deleteUser`. |
| `UserContactApi` | `emailOf` (scoped access to email/PII). |

DTOs: `UserSnapshot`, `UserSummary`, `RoleSnapshot`, `UserRoleAssignmentSnapshot`,
`UserSearchCriteria`, `CreateUserAccountCommand`.

`UserApiFacade` implements the three interfaces and translates the role `String` into `RoleName`
at the boundary. `UserSummary` only contains identity's own data; the profile name/photo is
composed by the consumer/BFF with `profiles.api`.

### `profiles.api` (Increment 2A)

| Interface | Operations |
|---|---|
| `ProfileQueryApi` | `findProfile`, `findProfiles` (batch), `findOffererProfile`, `getOffererSummary`, `findAddress`, `getAddresses`, `getAvailabilities`. |
| `ProfileCommandApi` | `createProfile`, `createOffererProfile`, `createAddress`, `updateMainAddress`. |

DTOs: `ProfileSnapshot`, `OffererProfileSnapshot`, `OffererProfileSummarySnapshot`,
`AddressSnapshot`, `OffererAvailabilitySnapshot`, `CreateProfileCommand`, `CreateAddressCommand`.

Decisions:

- Reads use profiles' persistence ports directly; `OffererPublicProfileService` (which composes
  metrics/services) is not used.
- `OffererProfileSummarySnapshot` **does not include `averageRating`**; that data is composed by
  the consumer with `metrics.api`.
- `OffererAvailabilitySnapshot.weekDay` preserves the profiles convention: **0 = Monday … 6 = Sunday**.
- `ProfileSnapshot` includes document and phone (profiles' own PII); public exposure must go
  through a BFF with a privacy policy.
- `UserProfilePersistencePort.findByUserIdIn(...)` was added to implement `findProfiles` without N+1.

### `services.api` (Increment 2A)

| Interface | Operations |
|---|---|
| `ServiceQueryApi` | `findById`, `findByIds` (batch), `findByOffererId`, `findCategory`, `getCategories`, `getAvailabilities`. |
| `ServiceCommandApi` | `deactivateAllByOfferer`, `deleteServiceAsAdmin`. |

DTOs: `ServiceSnapshot`, `CategorySnapshot`, `ServiceAvailabilitySnapshot`.

Decisions:

- Neither `ServiceDetail` nor any other composite view is exposed; the detail is assembled
  outside the module.
- `ServiceAvailabilitySnapshot.weekDay` preserves the services convention: **1 = Monday … 7 = Sunday**.
- `findByOffererId` returns all the offerer's services, including inactive/soft-deleted ones; the
  consumer filters by `active`/`deletedAt`.
- Reads use services' persistence ports; writes delegate to `MarketplaceServicePort`.
- `ServicePersistencePort.findByIds(...)` was added to implement the batch query without N+1.

### `requests.api` (Increment 3)

| Interface | Operations |
|---|---|
| `RequestQueryApi` | `findById`, `findDetail`, `countActiveClientRequests`, `searchForClient`, `searchForOfferer`. |
| `RequestCommandApi` | `cancelActiveRequestsForUser`, `cancelActiveRequestsForRole`, `markAsNotProvided`. |

DTOs: `RequestSnapshot`, `RequestDetailSnapshot`, `RequestSummary`, `RequestSearchCriteria`.

Decisions:

- The API exposes only the request's own data (ids, status, dates, price).
- `findDetail` **does not** compose names, service title, category or address; the consumer/BFF
  does that with `profiles.api` and `services.api`.
- States travel as `String`; `RequestSnapshot` offers the helpers `isCompleted`,
  `isPresumablyCompleted`, `isTerminal`.

### `feedback.api` (Increment 3)

| Interface | Operations |
|---|---|
| `FeedbackQueryApi` | `findServiceFeedback`, `findClientFeedback`, `getRecentServiceFeedback`, `existsServiceFeedbackForRequest`, `existsClientFeedbackForRequest`, `getServiceTags`, `getClientTags`. |
| `FeedbackCommandApi` | `revertServiceFeedback`, `revertClientFeedback`. |

DTOs: `ServiceFeedbackSnapshot`, `ClientFeedbackSnapshot`, `TagCatalogEntry`.

Decisions:

- The feedback snapshots carry `tagIds`; the names/sentiment live in `TagCatalogEntry`.
- `metrics.api` does not depend on `feedback.api`: the enrichment of tag names stays in the BFF.

### `metrics.api` (Increment 3)

| Interface | Operations |
|---|---|
| `MetricsQueryApi` | `getServiceMetrics` (single and batch), `getOffererMetrics`, `getOffererMainMetrics`, `getClientMetrics`, `getClientMainMetrics`, `getServiceTagMetrics`, `getOffererTagMetrics`, `getClientTagMetrics`. |

DTOs: `ServiceMetricsSnapshot`, `OffererMetricsSnapshot`, `ClientMetricsSnapshot`, `TagMetricSnapshot`.

Decisions:

- `TagMetricSnapshot` only carries `tagId` + `count`; the name/sentiment is enriched with
  `feedback.api`.
- The snapshots reflect the current counters of the metrics read-model.

### `reports.api` (Increment 4)

| Interface | Operations |
|---|---|
| `ReportQueryApi` | `findById`, `findSummary`, `search`, `getActions`, `countByReportedUser`, `countByReporter`. |
| `ReportCommandApi` | `createBaseReport`, `resolveReport`, `closeReport`, `createAction`. |

DTOs: `ReportSnapshot`, `ReportSummarySnapshot`, `ReportActionSnapshot`.

Decisions:

- `ReportSnapshot`/`ReportSummarySnapshot` expose the report's own data and the target id;
  `ReportDetailResult` (with names and payloads) is composed in the consumer/BFF.
- Action types travel as `String` and are validated against `ReportActionType` at the boundary.

## 3. ArchUnit rules

`backend/serviya/src/test/java/com/parosurvivors/serviya/architecture/ModuleBoundaryTest.java`:

- No module imports another module's `infrastructure`, `application.ports.output` or `domain`.
- `shared` does not import business modules.
- The `.api` packages only depend on the JDK/Spring, their own `.api` package and
  `shared.contract`; they cannot touch `domain` or `infrastructure`, not even their own module's.
- `domain` does not depend on `application`/`infrastructure`; `application` does not depend on
  `infrastructure`.
- `metrics`, `notifications`, `profiles` and `services` are **leaf modules**: they cannot depend on
  any other business module (only on `shared`).
- The **module dependency graph is acyclic**. It is verified with a deterministic matrix
  (Tarjan over ArchUnit's direct dependencies), without `FreezingArchRule`.

The rules are **absolute**: they no longer use `FreezingArchRule` and there is no frozen baseline.
Any new cross-cutting dependency or new cycle breaks the build.

| Rule | Violations |
|---|---:|
| foreign `domain` | 0 |
| foreign persistence ports | 0 |
| foreign `infrastructure` | 0 |
| `shared` toward modules | 0 |
| **Total** | **0** |

Before Increment 1 there were 451 (24 shared + 326 domain + 64 persistence + 37 infrastructure).
Increment 2A did not change the baseline (**414**). Increment 2B reduced it to **316**:
`requests` no longer imports `profiles`/`services` `domain` or `application.ports.output`.
Increment 3 did not change the baseline. Later migrations reduced it to **272**:

- `feedback` → `requests.api`: **316 → 294**.
- `users` → `profiles.api` (`AccountController`): **294 → 287**.
- `statistics` extracted from `shared`: **287 → 272**.

The consumer migration reduced it from **272 to 0**:

- `reports` → public APIs (`profiles`, `requests`, `services`, `feedback`, `users`,
  `notifications`): **272 → 263**.
- `services` → `metrics.api`/`profiles.api`/`feedback.api` + `RequestCountApi`: **263 → 183**.
- `metrics`/`notifications` → `feedback.api`/`UserContactApi`: **183 → 176**.
- `users` → `notifications.api`/`requests.api`/`profiles.api`: **176 → 160**.
- `profiles` → `metrics.api`/`services.api`: **160 → 136**.
- `services` search filters resolved via `profiles.api` (name and geolocation):
  **136 → 130**.
- `admin` → public APIs of users/profiles/metrics/reports/requests/services/feedback/notifications:
  **130 → 0**.

The `shared` rule is also absolute (0 violations). `src/test/resources/archunit_store` no longer
exists: if a rule fails, it is a real violation that must be fixed.

## 4. Next increments

| Increment | Contracts |
|---|---|
| 2A | `profiles.api` + `services.api` (catalog) — **completed**. |
| 2B | Migrate `requests` to the catalog APIs — **completed**. |
| 3 | `requests.api` + `feedback.api` + `metrics.api` — **completed**. |
| 4 | `reports.api` — **completed**. |
| — | Migrate consumers: `reports`, `services`, `metrics`, `notifications`, `users`, `profiles` and `admin` — **completed**. |
| — | BFF for composite reads and leaf modules — **completed**. |
| — | Deterministic test for cycles between modules — **completed**. |

`admin` and `bff` do not publish an API: they are read consumers/orchestrators. `config` is the
composition root and can wire implementations from any module.

## 5. Verification

Commands run on 2026-11-08:

```bash
cd backend/serviya

# Contracts + architecture rules
./mvnw -Dtest='UserApiFacadeTest,NotificationCommandApiFacadeTest,ProfileApiFacadeTest,ServiceApiFacadeTest,RequestApiFacadeTest,FeedbackApiFacadeTest,MetricsApiFacadeTest,ReportApiFacadeTest,ModuleBoundaryTest' test

# Full gate (without exclusions)
./mvnw test
```

Results:

- Contract facades: `UserApiFacadeTest` 8/8, `ProfileApiFacadeTest` 13/13,
  `ServiceApiFacadeTest` 8/8, `RequestApiFacadeTest` 9/9, `FeedbackApiFacadeTest` 10/10,
  `MetricsApiFacadeTest` 5/5, `ReportApiFacadeTest` 9/9 and
  `NotificationCommandApiFacadeTest` 1/1.
- Admin migrated: `AdminServiceTest` 6/6, `ModerationServiceTest` 13/13 and
  `AdminActionGuardTest` 7/7.
- BFF: `PublicOffererQueryServiceTest` 4/4, `ServiceCatalogQueryServiceTest` 6/6 and
  `MetricsReadQueryServiceTest` 3/3.
- `ModuleBoundaryTest`: 9/9 (7 boundaries + leaves + cycles).
- **Full suite**: **470 tests, 0 failures, 0 errors, 14 skipped** (`BUILD SUCCESS`).
  `ServiyaApplicationTests` and `PiiAttributeConverterTest` are no longer excluded: H2 was added and
  `ENCRYPTION_KEY` is configured in the PII test.
- The 14 skipped are `RedisDistributedLockTest` and `RedisRateLimiterTest`
  (`@Testcontainers(disabledWithoutDocker = true)`).
- The API purity rule is not vacuous: it found 9 classes in `users.api`, 3 in
  `notifications.api`, 4 in `shared.contract`, 9 in `profiles.api`, 5 in `services.api`,
  6 in `requests.api`, 5 in `feedback.api`, 5 in `metrics.api` and 5 in `reports.api`.

## 6. Scope and limits

- **Migrated:** `requests` → catalog, `feedback` → `requests.api`, `users` →
  `profiles.api`/`notifications.api`/`requests.api`, `statistics` as a read module,
  `reports` → public APIs, `admin` → all public APIs.
- **BFF:** the composite reads live in `bff`: offerer showcase/summary, service search/detail/
  listing, availability template, tag-metrics, client metrics and own metrics.
- **Leaf modules:** `metrics`, `notifications`, `profiles` and `services` only depend on themselves
  and on `shared`.
- **Pending:** none regarding coupling or cycles between modules. The eventual extraction
  of microservices remains.
- **`RequestLookupApi`** is a minimal requests read (only `ServiceRequestReadPort`) for
  consumers such as feedback. It avoids the bean cycle
  `feedback → RequestApiFacade → requests query → services.api → marketplace → feedback`.
- **`RequestCountApi`** is a minimal count read for metrics; it avoids the cycle
  `metrics → RequestApiFacade → requests query → services.api → marketplace`.
- **`UserContactApi`/`UserContactFacade`** were split from `UserApiFacade` so that notifications
  does not drag in `UserService → NotificationService`; it avoids the cycle
  `notifications → user API → user service → notifications`.
- **`UserSummary` does not include name or photo.** They are `profiles` data; admin composes the
  listing and detail with `profiles.api` (`findProfiles`, `findProfile`).
- **`shared` is a pure kernel:** `PlatformStatsRepository` was moved to the `statistics` module;
  the `shared` purity rule no longer needs a baseline and is absolute.
- **The events changed type, not transport.** `RequestStatusChangedEvent` and `TagRef` are still
  in-process events (`ApplicationEventPublisher`); there is no broker for them yet. When
  they are published via RabbitMQ/Kafka, the contract is already JSON-serializable, but it will
  have to be versioned.
- **`metrics` no longer imports `requests.domain`.** States travel as `String` and the internal
  switch ignores unknown states. This prepares the extraction of metrics without dragging along
  the requests enum.
- **The boundary architecture is clean.** The ArchUnit rules are absolute, the frozen baseline
  was removed upon reaching **0** violations and the module graph is **acyclic**.

## 7. Main files

```text
backend/serviya/src/main/java/com/parosurvivors/serviya/
  shared/contract/PageResult.java
  shared/contract/Roles.java
  shared/contract/ReportTypes.java
  shared/contract/ReportActions.java
  shared/events/domain/RequestStatusChangedEvent.java
  shared/events/domain/TagRef.java
  notifications/api/Channel.java
  notifications/api/NotificationCommand.java
  notifications/api/NotificationCommandApi.java
  notifications/application/api/NotificationCommandApiFacade.java
  users/api/UserQueryApi.java
  users/api/UserCommandApi.java
  users/api/UserContactApi.java
  users/api/dto/*.java
  users/application/api/UserApiFacade.java
  users/application/api/UserContactFacade.java
  profiles/api/ProfileQueryApi.java
  profiles/api/ProfileCommandApi.java
  profiles/api/dto/*.java
  profiles/application/api/ProfileApiFacade.java
  services/api/ServiceQueryApi.java
  services/api/ServiceCommandApi.java
  services/api/dto/*.java
  services/application/api/ServiceApiFacade.java
  requests/application/services/ServiceRequestCommandService.java
  requests/application/services/ServiceRequestQueryService.java
  requests/application/services/RescheduleProposalService.java
  requests/api/RequestQueryApi.java
  requests/api/RequestCommandApi.java
  requests/api/RequestCountApi.java
  requests/api/dto/*.java
  requests/application/api/RequestApiFacade.java
  requests/application/api/RequestCountFacade.java
  feedback/api/FeedbackQueryApi.java
  feedback/api/FeedbackCommandApi.java
  feedback/api/dto/*.java
  feedback/application/api/FeedbackApiFacade.java
  metrics/api/MetricsQueryApi.java
  metrics/api/dto/*.java
  metrics/application/api/MetricsApiFacade.java
  feedback/application/services/ServiceFeedbackService.java
  feedback/application/services/ClientFeedbackService.java
  users/infrastructure/adapters/input/AccountController.java
  statistics/application/services/PlatformStatsService.java
  statistics/application/dto/response/PlatformStatsResponse.java
  statistics/infrastructure/adapters/input/StatisticsController.java
  reports/api/ReportQueryApi.java
  reports/api/ReportCommandApi.java
  reports/api/dto/*.java
  reports/application/api/ReportApiFacade.java
  requests/api/RequestLookupApi.java
  requests/application/api/RequestLookupFacade.java
  requests/application/api/RequestSnapshots.java
  admin/application/dto/result/AdminUserSummaryResult.java
  admin/application/dto/result/AdminRequestDetailResult.java
  admin/infrastructure/dto/response/AdminRequestDetailResponse.java
  bff/application/services/PublicOffererQueryService.java
  bff/application/services/ServiceCatalogQueryService.java
  bff/application/services/MetricsReadQueryService.java
  bff/infrastructure/adapters/input/PublicOffererController.java
  bff/infrastructure/adapters/input/ServiceCatalogController.java
  bff/infrastructure/adapters/input/MetricsReadController.java
  bff/infrastructure/adapters/input/ServiceAvailabilityTemplateController.java
  config/integration/UserRecipientEmailAdapter.java

backend/serviya/src/test/java/com/parosurvivors/serviya/
  architecture/ModuleBoundaryTest.java
  notifications/application/api/NotificationCommandApiFacadeTest.java
  users/application/api/UserApiFacadeTest.java
  users/application/api/UserContactFacadeTest.java
  profiles/application/api/ProfileApiFacadeTest.java
  services/application/api/ServiceApiFacadeTest.java
  requests/application/api/RequestApiFacadeTest.java
  feedback/application/api/FeedbackApiFacadeTest.java
  metrics/application/api/MetricsApiFacadeTest.java
  feedback/application/services/ServiceFeedbackServiceTest.java
  feedback/application/services/ClientFeedbackServiceTest.java
  statistics/application/services/PlatformStatsServiceTest.java
  reports/application/api/ReportApiFacadeTest.java

backend/serviya/src/test/resources/
  archunit.properties
```
