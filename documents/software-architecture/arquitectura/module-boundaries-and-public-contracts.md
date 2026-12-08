# Session 2026-11-08 — Module boundaries, public contracts and consumer migration

> **Purpose:** explicit record of everything done in this session: diagnosis, decisions,
> implementation, commits, verification, remaining debt and next steps.
>
> **Branch:** `main`
> **Final state:** clean tree, 5 local migration commits ahead of `origin/main` (plus
> the documentation commit), without push.
> **Related:** `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` §7.2.1 and §10;
> `documents/software-architecture/arquitectura/apis-modulos.md`.

---

## 1. Starting point

The session began by checking why the local branch was "a little behind" the remote:

```text
## main...origin/main [ahead 2, behind 1]
```

- 2 unpublished local commits:
  - `0622157` — README for the notifications extraction.
  - `130d1ae` — merge of `feature/notifications-microservice`.
- 1 remote commit not pulled:
  - `ccc0937` — chat microservice guide (`documents/chat/*`).

It was verified that:

- The tree was clean.
- The merge with `origin/main` was clean (no conflicts).
- The local merge was redundant in content (its tree was identical to the tip of the
  notifications branch).
- There were no stashes, rebases, resets or force-pushes; the reflog only showed clone + merge.

**Action:** `git pull --no-rebase --no-edit origin main` and `git push origin main` were run.
Result: merge `471fad4`, branch synced with `origin/main`.

---

## 2. Architecture discussion

From there, we discussed which microservice to extract and how to prepare the monolith:

1. **First recommendation:** extract `metrics-service` (leaf, event consumer, roadmap §7.4).
2. **Alternative proposed by the user:** an orchestrator between modules that later becomes the
   controller of a service mesh.
3. **Conclusion:** a central orchestrator does not solve the real problem (data coupling and
   cross-cutting transactions) and can become a "god object"/distributed monolith. The service
   mesh is infrastructure, not business orchestration.
4. **Chosen path:** define **public APIs between modules** and **enforce them with ArchUnit**,
   starting by moving the boundaries, not by extracting a service.

The current coupling was measured:

- **43 files** with cross-cutting dependencies outside a public API.
- **14 files** with access to foreign `infrastructure` or `application.ports.output`.
- **30 cycles** between modules.
- `profiles ↔ services` is a hard cluster; `admin` is the apex/orchestrator; `reports` is a read-hub.

---

## 3. Step 1 — ArchUnit and frozen baseline

### 3.1 Dependency

Added to `backend/serviya/pom.xml`:

```xml
<dependency>
  <groupId>com.tngtech.archunit</groupId>
  <artifactId>archunit-junit5</artifactId>
  <version>1.4.1</version>
  <scope>test</scope>
</dependency>
```

**Technical decision:** ArchUnit **1.4.1**, not 1.5.1. The 1.5.1 version requires JUnit Platform
1.14.x, while Spring Boot 3.5.5 manages 1.12.2; with 1.5.1 the ArchUnit engine discovered 0 tests.

### 3.2 Boundary test

File: `backend/serviya/src/test/java/com/parosurvivors/serviya/architecture/ModuleBoundaryTest.java`

7 rules:

1. No module imports another's `infrastructure`.
2. No module imports another's `application.ports.output`.
3. No module imports another's `domain`.
4. `shared` does not depend on business modules.
5. The `.api` packages only depend on the JDK/Spring, their own `.api` and `shared.contract`.
6. `domain` does not depend on `application`/`infrastructure`.
7. `application` does not depend on `infrastructure`.

The rules with existing debt use `FreezingArchRule` and a baseline in:

```text
backend/serviya/src/test/resources/archunit.properties
backend/serviya/src/test/resources/archunit_store/
```

`allowStoreCreation=false` and `allowStoreUpdate=false` by default. To update intentionally:

```bash
cd backend/serviya
./mvnw test -Darchunit.freeze.store.default.allowStoreUpdate=true
```

### 3.3 Enforcement verification

`admin/BoundaryProbe.java` was temporarily added with a dependency on
`users.infrastructure.security.JwtService`. The test failed as expected:

```text
modulesMustNotDependOnForeignInfrastructure <<< FAILURE!
Field admin.BoundaryProbe.jwtService has type users.infrastructure.security.JwtService
```

The probe was removed and the suite went green again.

### 3.4 Note on cycles

The rule `slices().should().beFreeOfCycles()` was discarded **temporarily** because ArchUnit
generates cycle violations with a non-deterministic order/set; `FreezingArchRule` cannot
stabilize it (36, 49 and 69 cycles were observed between identical runs). It was replaced by a
deterministic dependency matrix (Tarjan) and resolved in §8.17.

---

## 4. Increment 1 — first public contracts

### 4.1 `shared.contract`

New types:

- `shared/contract/PageResult.java` — neutral pagination (`content`, `page`, `size`,
  `totalElements`, `totalPages`).
- `shared/contract/Roles.java` — `CLIENT`, `OFFERER`, `ADMIN` constants.

### 4.2 Event contracts

They were made serializable/decoupled from the domain:

- `RequestStatusChangedEvent`:
  - Before: `RequestStatus previousStatus`, `RequestStatus newStatus`.
  - Now: `String previousStatus`, `String newStatus`.
- `TagRef`:
  - Before: `(Long tagId, TagSentiment sentiment)`.
  - Now: `(Long tagId, boolean positive)`.

Derived changes:

- `requests` publishes `previous.name()` / `status.name()`.
- `metrics` consumes strings and no longer imports `requests.domain.RequestStatus`:
  - `ClientMetricsServicePort.applyRequestStatusChanged(Long, String)`.
  - `OffererMetricsServicePort.applyRequestStatusChanged(Long, String)`.
  - `ClientMetricsService` and `OffererMetricsService` `switch` on the string.
- `feedback` builds `TagRef` with a `boolean`.
- `profiles/RoleAssignedProfileEventListener` uses `Roles.OFFERER` instead of
  `users.domain.RoleName`.

### 4.3 `notifications.api`

- `Channel` (`INTERNAL`, `EMAIL`).
- `NotificationCommand` (immutable record).
- `NotificationCommandApi.notify(NotificationCommand)`.
- `NotificationCommandApiFacade` translates `Channel` to `ChannelName` and delegates to
  `NotificationServicePort`.

### 4.4 `users.api`

Interfaces:

- `UserQueryApi`
- `UserCommandApi`
- `UserContactApi` (isolated email/PII)

DTOs:

- `UserSnapshot`
- `UserSummary`
- `RoleSnapshot`
- `UserRoleAssignmentSnapshot`
- `UserSearchCriteria`
- `CreateUserAccountCommand`

Implementation: `UserApiFacade` translates the role `String` to `RoleName` at the boundary.
`UserSummary` does not include the profile name/photo (the consumer/BFF composes them with
`profiles.api`).

### 4.5 Tests and baseline

- `UserApiFacadeTest`: 7/7.
- `NotificationCommandApiFacadeTest`: 1/1.
- `ModuleBoundaryTest`: 7/7.
- Broad suite: **390 tests, 0 failures, 14 skipped**.
- ArchUnit baseline: **451 → 414**.
  - `shared` 24 → 15.
  - `domain` 326 → 298.
  - persistence 64 (unchanged).
  - `infrastructure` 37 (unchanged).

**Commit:** `604545f` — `feat(architecture): enforce module boundaries and add first public APIs`.

---

## 5. Increment 2A — catalog contracts

### 5.1 `profiles.api`

Interfaces:

- `ProfileQueryApi`:
  - `findProfile`
  - `findProfiles` (batch)
  - `findOffererProfile`
  - `getOffererSummary`
  - `findAddress`
  - `getAddresses`
  - `getAvailabilities`
- `ProfileCommandApi`:
  - `createProfile`
  - `createOffererProfile`
  - `createAddress`
  - `updateMainAddress`

DTOs:

- `ProfileSnapshot`
- `OffererProfileSnapshot`
- `OffererProfileSummarySnapshot` (**without `averageRating`**)
- `AddressSnapshot`
- `OffererAvailabilitySnapshot` (`weekDay` 0–6)
- `CreateProfileCommand`
- `CreateAddressCommand`

Implementation: `ProfileApiFacade` uses profiles' persistence ports for pure reads (without
going through `OffererPublicProfileService`, which composes metrics/services) and the input
ports for commands.

### 5.2 `services.api`

Interfaces:

- `ServiceQueryApi`:
  - `findById`
  - `findByIds` (batch)
  - `findByOffererId`
  - `findCategory`
  - `getCategories`
  - `getAvailabilities`
- `ServiceCommandApi`:
  - `deactivateAllByOfferer`
  - `deleteServiceAsAdmin`

DTOs:

- `ServiceSnapshot`
- `CategorySnapshot`
- `ServiceAvailabilitySnapshot` (`weekDay` 1–7)

Implementation: `ServiceApiFacade` uses `ServicePersistencePort`, `CategoryPersistencePort`,
`ServiceAvailabilityPersistencePort` for reads and `MarketplaceServicePort` for commands. It
does not expose `ServiceDetail` or composite views.

### 5.3 Internal support changes

- `UserProfilePersistencePort.findByUserIdIn(Collection<Long>)` +
  `UserProfileRepository.findByUserIdIn` + adapter.
- `ServicePersistencePort.findByIds(Collection<Long>)` + adapter with `findAllById`.

### 5.4 Tests

- `ProfileApiFacadeTest`: 11/11.
- `ServiceApiFacadeTest`: 8/8.
- `ModuleBoundaryTest`: 7/7.
- Broad suite: **409 tests, 0 failures, 14 skipped**.
- ArchUnit baseline: **414 (unchanged)**.

**Commit:** `e023246` — `feat(architecture): add catalog module APIs for profiles and services`.

---

## 6. Increment 2B — `requests` migration to the catalog

Goal: remove `requests`' foreign persistence ports and use the public APIs.

### 6.1 Services half

Files:

- `ServiceRequestCommandService`
- `ServiceRequestQueryService`
- `RescheduleProposalService`

Changes:

- `ServicePersistencePort` → `ServiceQueryApi`.
- `ServiceAvailabilityPersistencePort` → `ServiceQueryApi.getAvailabilities`.
- `CategoryPersistencePort` → `ServiceQueryApi.findCategory`.
- Domain `Service`/`ServiceAvailability`/`Category` → `ServiceSnapshot` /
  `ServiceAvailabilitySnapshot` / `CategorySnapshot`.

Adapted tests:

- `ServiceRequestCommandServiceTest` (33)
- `ServiceRequestQueryServiceTest` (14)
- `RescheduleProposalServiceTest` (21)

Baseline after this half: **372** (domain 275, persistence 45, shared 15, infrastructure 37).

**Commit:** `7f17f3c` — `refactor(requests): use services.api instead of foreign service ports`.

### 6.2 Profiles half

Changes:

- `UserProfilePersistencePort` → `ProfileQueryApi.findProfile`.
- `AddressPersistencePort` → `ProfileQueryApi.findAddress`.
- Domain `UserProfile`/`Address` → `ProfileSnapshot` / `AddressSnapshot`.
- The Haversine formula from `Address.distanceKmTo` was moved to a private helper
  `distanceKmBetween(AddressSnapshot, AddressSnapshot)` in `ServiceRequestCommandService`,
  preserving the same calculation and the error for missing coordinates.

Result:

- `requests` no longer imports:
  - `profiles.domain.*`
  - `profiles.application.ports.output.*`
  - `services.domain.*`
  - `services.application.ports.output.*`
- It only uses the catalog's public APIs.

Tests:

- `ServiceRequestCommandServiceTest`: 33/33.
- `ServiceRequestQueryServiceTest`: 14/14.
- `RescheduleProposalServiceTest`: 21/21.
- `ModuleBoundaryTest`: 7/7.
- Broad suite: **409 tests, 0 failures, 14 skipped**.

Final baseline: **316**.
- `domain` 249.
- persistence 15.
- `infrastructure` 37.
- `shared` 15.

**Commit:** `f9f6bd1` — `refactor(requests): use profiles.api instead of foreign profile ports`.

---

## 7. Increment 3 — workflow contracts

Goal: define the missing contracts to migrate `feedback`, `services`, `users` and `admin`.

### 7.1 `requests.api`

- `RequestQueryApi`: `findById`, `findDetail`, `countActiveClientRequests`, `searchForClient`,
  `searchForOfferer`.
- `RequestCommandApi`: `cancelActiveRequestsForUser`, `cancelActiveRequestsForRole`,
  `markAsNotProvided`.
- DTOs: `RequestSnapshot`, `RequestDetailSnapshot`, `RequestSummary`, `RequestSearchCriteria`.
- `RequestSnapshot` offers `isCompleted`, `isPresumablyCompleted`, `isTerminal`.
- The API exposes only the request's own data; the views with names/service/category are
  composed in the BFF.
- Facade: `requests/application/api/RequestApiFacade`.
- Test: `RequestApiFacadeTest` (8).

### 7.2 `feedback.api`

- `FeedbackQueryApi`: service/client feedback searches, recent per service,
  existence per request and tag catalogs.
- `FeedbackCommandApi`: revert service/client feedback.
- DTOs: `ServiceFeedbackSnapshot`, `ClientFeedbackSnapshot`, `TagCatalogEntry`.
- The snapshots carry `tagIds`; the names/sentiment live in the catalog.
- Facade: `feedback/application/api/FeedbackApiFacade`.
- Test: `FeedbackApiFacadeTest` (7).

### 7.3 `metrics.api`

- `MetricsQueryApi`: service metrics (single and batch), offerer, client and tag metrics.
- DTOs: `ServiceMetricsSnapshot`, `OffererMetricsSnapshot`, `ClientMetricsSnapshot`,
  `TagMetricSnapshot`.
- The tag metrics only carry `tagId` + `count`; the BFF enriches with `feedback.api`.
- Facade: `metrics/application/api/MetricsApiFacade`.
- Test: `MetricsApiFacadeTest` (5).

### 7.4 Result

- ArchUnit baseline: **316 (unchanged)**.
- Broad suite: **429 tests, 0 failures, 14 skipped**.
- Commits:
  - `d04ef12` — `feat(architecture): add requests.api contract`
  - `6f9d90d` — `feat(architecture): add feedback.api contract`
  - `2d91949` — `feat(architecture): add metrics.api contract`

## 8. Consumer migrations and the `statistics` module

After the contracts, the lowest-risk violations were tackled:

### 8.1 `feedback` → `requests.api`

- `ServiceFeedbackService` and `ClientFeedbackService` moved from
  `ServiceRequestReadPort`/`ServiceRequest` to `RequestQueryApi`/`RequestSnapshot`.
- New tests: `ServiceFeedbackServiceTest` (5) and `ClientFeedbackServiceTest` (3).
- Baseline: **316 → 294** (persistence 15 → 8, domain 249 → 234).

**Commit:** `6100302` — `refactor(feedback): use requests.api instead of foreign request port`.

### 8.2 `users` → `profiles.api`

- `AccountController` dropped `UserProfileRepository` and uses `ProfileQueryApi.findProfile`.
- `AccountControllerIntegrationTest` now mocks `ProfileQueryApi`.
- Baseline: **294 → 287** (infrastructure 37 → 30).

**Commit:** `25b2544` — `refactor(users): use profiles.api in AccountController`.

### 8.3 `statistics` module

- `PlatformStatsRepository`, `StatisticsController` and `PlatformStatsResponse` left `shared`.
- New `statistics` module that composes with `users.api`, `requests.api`, `feedback.api` and
  `services.api`.
- Added:
  - `RequestQueryApi.countByStatus`
  - `FeedbackQueryApi.averageServiceFeedbackRating`
  - `PlatformStatsServiceTest` (3)
- The `shared` purity rule became **absolute** (no `FreezingArchRule`, 0 violations).
- Baseline: **287 → 272** (domain 234, persistence 8, infrastructure 30, shared 0).

**Commit:** `0db13ab` — `refactor(statistics): extract platform stats from the shared kernel`.

### 8.4 Increment 4 — `reports.api`

- `ReportQueryApi` / `ReportCommandApi` contracts.
- DTOs `ReportSnapshot`, `ReportSummarySnapshot`, `ReportActionSnapshot`.
- Facade `ReportApiFacade`.
- Test `ReportApiFacadeTest` (8).
- Baseline unchanged: **272**.

**Commit:** `e253b5a` — `feat(architecture): add reports.api contract`.

### 8.5 `RequestLookupApi` + full gate

- `RequestLookupApi` / `RequestLookupFacade` were added (only `ServiceRequestReadPort`) so that
  feedback does not drag in the chain `requests query → services.api → marketplace → feedback`.
- H2 as a test dependency and `ENCRYPTION_KEY` in `PiiAttributeConverterTest`.
- The full suite runs without exclusions: **454 tests, 0 failures, 14 skipped**.

**Commit:** `c2ec693` — `fix(architecture): add narrow request lookup and enable full test suite`.

### 8.6 `reports` → public APIs

- `ReportService`, `RequestReportService`, `ClientFeedbackReportService` and
  `ServiceFeedbackReportService` moved from internal ports to `ProfileQueryApi`,
  `RequestQueryApi`, `ServiceQueryApi`, `FeedbackQueryApi`, `UserQueryApi` and
  `NotificationCommandApi`.
- The enriched detail is composed in reports from snapshots: name/photo, service title,
  city and tag names (mapping `tagIds` against the feedback catalog).
- Adapted tests: `ReportServiceTest` and `RequestReportServiceTest`.
- Baseline: **272 → 263** (domain 234 → 225).

**Commit:** `fefd78a` — `refactor(reports): use published module APIs`.

### 8.7 `services` → `metrics.api`/`profiles.api`/`feedback.api`

- `MarketplaceService`, `ServiceAvailabilityService`, `ServiceController`, `ServiceWebMapper` and
  `ServiceDetail`/`FeedbackUser` use public snapshots instead of foreign ports and domain.
- The rating filter is resolved with `MetricsQueryApi.findServiceIdsByAverageRating`;
  `ServiceMetricsEntity` was removed from `ServiceSpecificationRepository` (the
  `services → profiles.infrastructure` debt was left at ~6 lines; it is removed in §8.11).
- New `RequestCountApi`/`RequestCountFacade` to break the cycle
  `metrics → requests query → services → marketplace`.
- The `FeedbackWebMapper` was removed from `services`, leaving it unused.
- Adapted tests: `MarketplaceServiceTest` and `ServiceAvailabilityServiceTest`.
- Baseline: **263 → 183** (domain 225 → 147).

**Commit:** `e9b0e54` — `refactor(services): use metrics, profiles and feedback APIs`.

### 8.8 `metrics`/`notifications` → `feedback.api`/`UserContactApi`

- `MetricsController` enriches the tags with `FeedbackQueryApi` and `TagCatalogEntry`.
- `UserContactApi` was split from `UserApiFacade` into a minimal `UserContactFacade`, consumed by
  `UserRecipientEmailAdapter`; it breaks the cycle
  `notifications → user API → user service → notifications`.
- Tests: new `UserContactFacadeTest` (2); `UserApiFacadeTest` adjusted.
- Baseline: **183 → 176** (domain 147 → 140).

**Commit:** `8f9e56e` — `refactor(metrics,notifications): use feedback and user contact APIs`.

### 8.9 `users` → `notifications.api`/`requests.api`/`profiles.api`

- `UserAuthenticationService`, `UserService`, `UserDeletionService` and `UserCreationService` use
  `NotificationCommandApi`/`Channel`, `RequestCommandApi`/`RequestSnapshot` and
  `ProfileCommandApi`/`AddressSnapshot`.
- Adapted tests: `UserAuthenticationServiceTest` and `UserCreationServiceTest`.
- Baseline: **176 → 160** (domain 140 → 124).

**Commit:** `9cb35b4` — `refactor(users): use notifications, requests and profiles APIs`.

### 8.10 `profiles` → `metrics.api`/`services.api`

- `OffererProfileService` and `OffererPublicProfileService` use `MetricsQueryApi` and
  `ServiceQueryApi`; the public showcase composes categories with `CategorySnapshot`.
- Baseline: **160 → 136** (domain 124 → 100).

**Commit:** `9e8722a` — `refactor(profiles): use metrics and services APIs`.

### 8.11 `services` search via `profiles.api`

- `ProfileQueryApi` exposes `findUserIdsByFullName` and `findUserIdsWithinDistance`
  (`UserProfileRepository` with a `LIKE` pattern and `AddressRepository` with Haversine in HQL).
- `MarketplaceService` resolves name and geolocation to offerer ids before building the
  specification; `ServiceSpecificationRepository` stops importing `UserProfileEntity` and
  `AddressEntity`.
- New tests in `MarketplaceServiceTest` (empty rating, geolocation) and
  `ProfileApiFacadeTest` (2 delegations).
- Baseline: **136 → 130** (infrastructure 28 → 22).
- Suite: **459 tests** (2 more).

**Commit:** `a250185` — `refactor(services): resolve profile search filters through profiles.api`.

### 8.12 `admin` → public APIs and end of the baseline

- **Contracts extended** (commit `c8e190a`):
  - `UserQueryApi.getAllRoles`.
  - `ProfileCommandApi.patchProfile` + `UpdateProfileCommand`.
  - `FeedbackQueryApi.searchServiceFeedback` / `searchClientFeedback` paginated.
  - `ReportCommandApi.createServiceFeedbackReport` / `createClientFeedbackReport`.
  - `shared.contract.ReportTypes` and `ReportActions`.
  - `MetricsWebMapper` maps public snapshots to the web responses.
- **AdminService**: uses `UserQueryApi`/`UserCommandApi`, `ProfileQueryApi`/`ProfileCommandApi`,
  `MetricsQueryApi`, `ReportQueryApi`, `RequestQueryApi`/`RequestCommandApi`,
  `ServiceQueryApi`/`ServiceCommandApi`, `FeedbackQueryApi` and `NotificationCommandApi`. The user
  listing and detail and the admin request detail are composed in the admin BFF.
- **ModerationService**: `ReportQueryApi.findSummary` + `ReportCommandApi.resolveReport/closeReport`
  with `String` actions, `FeedbackCommandApi`, `RequestCommandApi`, `UserCommandApi` and
  `NotificationCommandApi`.
- **AdminActionGuard**: `UserQueryApi.hasRole/findUserIdsByRole/findById`; activity is derived from
  the snapshot's `banned`/`deleted`.
- **Mapper/controller**: `AdminWebMapper` and `AdminController` consume admin's own snapshots and
  DTOs; the web responses for users/requests/metrics imported from other modules were removed.
- **Baseline**: **130 → 0**. `FreezingArchRule`, `archunit_store` and the freeze configuration
  were removed; the seven ArchUnit rules become absolute.
- **Suite**: **465 tests** (6 more), 0 failures, 14 skipped.

**Commit:** `993de9e` — `refactor(admin): consume public module APIs and unfreeze ArchUnit`.

### 8.13 BFF: public offerer showcase and summary

- New `bff` module with `PublicOffererQueryService` and `PublicOffererController`.
- It keeps the URLs and JSON of `/offerers/{id}/public-profile` and `/offerers/{id}/summary`.
- It composes `profiles.api` + `metrics.api` + `services.api`.
- `profiles` removes `OffererPublicProfileService`, the summary with rating and its DTOs; it stops
  depending on services and metrics.

**Commit:** `31aff3e` — `refactor(profiles): move public offerer reads to the BFF`.

### 8.14 BFF: composite reads of the service catalog

- `ServiceQueryApi.search(ServiceSearchCriteria, page, size)` receives the ids already resolved by
  rating/name/geolocation.
- The BFF exposes `/services/search`, `/services/{id}/detail`, `/offerers/{offererId}/services` and
  `POST /service-availabilities/service/{id}/apply-template`.
- `MarketplaceService` is limited to its own data; `ServiceDetail`/`FeedbackUser` and the composite
  DTOs leave services.
- `UserDeletionService` uses `ServiceCommandApi`.
- `services` stops depending on profiles/metrics/feedback.

**Commit:** `c28ade0` — `refactor(services): move composite catalog reads to the BFF`.

### 8.15 BFF: composite metrics

- The BFF exposes offerer/client tag-metrics, full client metrics and `/users/me/metrics`.
- It enriches tags with `feedback.api` and computes `activeRequests` with `requests.api`.
- `metrics` removes those dependencies and `activeRequests` from the domain/API; admin composes its
  own detail with `requests.api`.
- `metrics` becomes a leaf module.

**Commit:** `cd4a831` — `refactor(metrics): move tag and active-request composition to the BFF`.

### 8.16 Notifications: mail adapter in the composition root

- `UserRecipientEmailAdapter` moves to `config.integration`.
- `notifications` only knows its `RecipientEmailPort`; it stops depending on `users.api`.

**Commit:** `0143949` — `refactor(notifications): move the email adapter to the composition root`.

### 8.17 Deterministic cycle test and leaf modules

- `ModuleBoundaryTest` incorporates:
  - Deterministic matrix of dependencies between modules (Tarjan).
  - Leaf rule: `metrics`, `notifications`, `profiles` and `services` do not depend on another module.
  - `bff` is added to the list of modules.
- The graph becomes acyclic:

```text
admin      -> feedback, metrics, notifications, profiles, reports, requests, services, users
bff        -> feedback, metrics, profiles, requests, services
feedback   -> requests
reports    -> feedback, notifications, profiles, requests, services, users
requests   -> notifications, profiles, services
statistics -> feedback, requests, services, users
users      -> notifications, profiles, requests, services
metrics, notifications, profiles, services -> (only shared)
```

- Full suite: **470 tests**.

**Commit:** `0abdfaf` — `test(architecture): enforce an acyclic module graph and leaf modules`.

## 9. ArchUnit baseline evolution

| Milestone | shared | domain | persistence | infra | Total |
|---|---:|---:|---:|---:|---:|
| Initial measurement (frozen) | 24 | 326 | 64 | 37 | **451** |
| Increment 1 | 15 | 298 | 64 | 37 | **414** |
| Increment 2A | 15 | 298 | 64 | 37 | **414** |
| 2B — services half | 15 | 275 | 45 | 37 | **372** |
| 2B — profiles half | 15 | 249 | 15 | 37 | **316** |
| Increment 3 | 15 | 249 | 15 | 37 | **316** |
| feedback migration | 15 | 234 | 8 | 37 | **294** |
| users migration | 15 | 234 | 8 | 30 | **287** |
| statistics module | 0 | 234 | 8 | 30 | **272** |
| Increment 4 + gate | 0 | 234 | 8 | 30 | **272** |
| reports migration | 0 | 225 | 8 | 30 | **263** |
| services migration | 0 | 147 | 8 | 28 | **183** |
| metrics/notifications migration | 0 | 140 | 8 | 28 | **176** |
| users migration | 0 | 124 | 8 | 28 | **160** |
| profiles migration | 0 | 100 | 8 | 28 | **136** |
| search via profiles.api | 0 | 100 | 8 | 22 | **130** |
| admin migration | 0 | 0 | 0 | 0 | **0** |

Total reduction of the session: **451 → 0** (451 lines of violation less).

The frozen baseline **was removed**: upon reaching 0 violations, the ArchUnit rules became
absolute. There is no longer `archunit_store` or `FreezingArchRule`; any new cross-cutting
dependency breaks the build.

---

## 10. Documentation updated

- **New:** `documents/software-architecture/arquitectura/apis-modulos.md`
  - `<module>.api` convention.
  - Contracts implemented.
  - ArchUnit rules.
  - Baseline and update commands.
  - Verification, scope/limits and next increments.
- **Updated:** `ESTADO-ACTUAL-Y-PLAN-FUTURO.md`
  - New subsection §7.2.1 "Contracts between modules (M8)".
  - Session entries in §10 for Increment 1, 2A, 2B, 3 and later migrations.
  - Baseline status and next steps.

---

## 11. Final verification

### Commands run

```bash
cd backend/serviya

# Contracts + architecture
./mvnw -Dtest='UserApiFacadeTest,NotificationCommandApiFacadeTest,ProfileApiFacadeTest,ServiceApiFacadeTest,RequestApiFacadeTest,FeedbackApiFacadeTest,MetricsApiFacadeTest,ReportApiFacadeTest,ModuleBoundaryTest' test

# Full gate (without exclusions)
./mvnw test
```

### Results

- Full suite: **470 tests, 0 failures, 0 errors, 14 skipped** (without exclusions).
- The 14 skipped are `RedisDistributedLockTest` and `RedisRateLimiterTest`
  (`@Testcontainers(disabledWithoutDocker = true)`).
- `ServiyaApplicationTests` and `PiiAttributeConverterTest` now run: H2 and
  `ENCRYPTION_KEY` were added to the gate.

---

## 12. Decisions and justifications

1. **ArchUnit 1.4.1**, not 1.5.1, for compatibility with Spring Boot's JUnit Platform 1.12.2.
2. **FreezingArchRule only during the migration**: it was used to adopt the rules without a big-bang
   refactor and was removed upon reaching 0 violations; today the rules are absolute.
3. **APIs as `<module>.api` + facade in `<module>.application.api`**, without moving the
   internal ports yet.
4. **Strings for enums that cross boundaries** (status, role, profile type, report type) and
   **boolean for tags**; JSON-friendly contracts for a future extraction.
5. **APIs with only the module's own data.** The composite views (`ServiceDetail`,
   public profile with rating) stay out and are composed in the consumer/BFF.
6. **`OffererProfileSummarySnapshot` without `averageRating`**; it is provided by `metrics.api`.
7. **Batch lookups** (`findProfiles`, `findByIds`) to avoid N+1.
8. **`config` is the composition root**; it can wire any module.
9. **`admin` does not publish an API**: it is a consumer/orchestrator.
10. **Module cycles**: `slices().beFreeOfCycles()` is discarded due to its non-deterministic order
    and a dependency matrix with Tarjan is used in `ModuleBoundaryTest`. The graph is acyclic.
11. **The workflow contracts do not expose composite views.** `requests.api` returns only the
    request's data; `metrics.api` returns only tagId+count. The BFF composes names, service,
    category and tag names with `profiles.api`, `services.api` and `feedback.api`.

---

## 13. Repository state

```text
## main...origin/main [ahead 5]

0abdfaf test(architecture): enforce an acyclic module graph and leaf modules
0143949 refactor(notifications): move the email adapter to the composition root
cd4a831 refactor(metrics): move tag and active-request composition to the BFF
c28ade0 refactor(services): move composite catalog reads to the BFF
31aff3e refactor(profiles): move public offerer reads to the BFF
```

- Clean working tree.
- The 5 BFF/cycle commits **are not pushed**; `980ccc1` and earlier ones are.

---

## 14. Remaining debt and next steps

### Immediate

1. **Push** the pending commits when the user indicates it.
2. Decide the extraction of the next microservice; the boundaries and the graph are already clean.

### Not done in this session

- No new microservice was extracted.
