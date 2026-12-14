# Services Marketplace — REST API Specification

Reference document with the complete endpoint structure. Organized by module according to the backend service layer (hexagonal architecture, Spring Boot). Each endpoint references the service method that implements it and, where applicable, the functional requirement (RF) or non-functional requirement (RNF) from the backlog.

---

## General conventions

> **Sources**: the conventions in this section are based on (a) the official IETF RFCs for HTTP — RFC 9110 (HTTP Semantics, 2022), RFC 5789 (PATCH, 2010), RFC 9457 (Problem Details, 2023) — and (b) the most widely referenced API style guides in the industry — Microsoft REST API Guidelines, Google API Design Guide, and Zalando RESTful API Guidelines. Details and URLs in the **References and standards** section at the end of the document.

### URL style

- **Plural nouns in kebab-case**: `/users`, `/services`, `/service-requests`, `/reschedule-proposals`. Never verbs in the URL. *(Microsoft Guidelines §7.3; Zalando §136, §129.)*
- **Versioned prefix**: all routes live under `/api/v1`. When a change breaks the contract, `/api/v2` is created and clients migrate at their own pace. *(Microsoft Guidelines §12.1; Zalando §115. There is debate about whether to version in the URL or in a header — this guide chooses URL for pragmatism.)*
- **Resource identifier in the path**: `/users/{id}`, never `/users?id=5`. Entity identifiers are numeric: `BIGINT` in MySQL / `Long` in Java. *(REST: every resource has a unique URI — Fielding, 2000.)*
- **Nested resources when there is ownership**: `/users/{userId}/addresses` for a user's addresses. *(Google API Design Guide — Resource Naming.)*
- **Action sub-resources for non-CRUD operations**: `POST /service-requests/{id}/accept` instead of a generic PATCH. Suitable for well-defined state transitions (accept, cancel, complete). *(Google API Design Guide — Custom Methods.)*
- **`/me` for the authenticated user**: the backend extracts the id from the JWT. It avoids repeating your own id in the path and reinforces security. *(De facto convention: GitHub API, Slack API, Spotify Web API, Twitter/X API all use it.)*

### HTTP methods

The semantics of each HTTP method are defined by the IETF in RFC 9110 (HTTP Semantics, June 2022). PATCH specifically is defined in RFC 5789 (March 2010).

| Method | Use | Body | Idempotent | Source |
|---|---|---|---|---|
| `GET` | Read resources | No | Yes | RFC 9110 §9.3.1 |
| `POST` | Create resource or execute action | Yes | No | RFC 9110 §9.3.3 |
| `PUT` | Replace a complete resource | Yes | Yes | RFC 9110 §9.3.4 |
| `PATCH` | Partial update (only the fields sent) | Yes | Generally yes | RFC 5789 |
| `DELETE` | Delete | Optional | Yes | RFC 9110 §9.3.5 |

The project convention (section B.2 of the methods document) is to use **PATCH for edit forms**: the client sends only the modified fields (dirty fields) and the backend updates only the non-null ones. This aligns with the explicit purpose of PATCH defined in RFC 5789 (applying a partial set of changes to the resource).

### Expected response codes

HTTP status codes and their semantics are defined in RFC 9110 §15.

- `200 OK` — successful read or update with a response body. *(RFC 9110 §15.3.1)*
- `201 Created` — successful creation. Includes a `Location` header pointing to the created resource. *(RFC 9110 §15.3.2)*
- `204 No Content` — successful operation with no body (deletion, an action that returns no data). *(RFC 9110 §15.3.5)*
- `400 Bad Request` — format validation failed (Bean Validation, malformed JSON). *(RFC 9110 §15.5.1)*
- `401 Unauthorized` — not authenticated (missing, invalid, or expired JWT). *(RFC 9110 §15.5.2)*
- `403 Forbidden` — authenticated but without permission (insufficient role, or not the resource owner). This is where the `UnauthorizedException`s from the ownership check land (section C.1). *(RFC 9110 §15.5.4)*
- `404 Not Found` — the resource does not exist. *(RFC 9110 §15.5.5)*
- `409 Conflict` — invalid state transition (`InvalidStateException`), uniqueness violation (duplicate email, double rating). *(RFC 9110 §15.5.10)*
- `422 Unprocessable Content` — business validation failed (alternative to 400 when the format is correct but the business logic rejects the data). *(RFC 9110 §15.5.21)*
- `500 Internal Server Error` — uncontrolled error. The safety net of `@RestControllerAdvice` emits it when an unexpected exception escapes. *(RFC 9110 §15.6.1)*

### Filtering, search, and pagination

- **Filters and search**: query params (`?status=PENDING&category=plumbing`). *(Microsoft Guidelines §9.)*
- **Pagination**: `?page=0&size=20`. Reasonable default: `size=20`, maximum `size=100`. *(Spring Data Web convention via `Pageable`; see `org.springframework.data.web.PageableHandlerMethodArgumentResolver`.)*
- **Sorting**: `?sort=fieldName,direction` (e.g. `?sort=createdAt,desc`). It goes inside Spring Data's `Pageable`; it is not a separate parameter.
- **Value lists**: passed repeated (`?status=PENDING&status=ACCEPTED`) or comma-separated (`?status=PENDING,ACCEPTED`). The backend accepts both forms; we use commas for simplicity.

### Authentication and authorization

- All endpoints except `/api/v1/auth/**` require a JWT in the `Authorization: Bearer <token>` header. *(The Bearer scheme is defined in RFC 6750; the JWT format in RFC 7519.)*
- The system roles are `CLIENT`, `OFFERER`, `ADMIN`. The same user can have several roles (RF-010, RF-011).
- Role-based authorization is handled by Spring Security with `@PreAuthorize` in the controllers.
- The ownership check (the resource belongs to the requester) lives in the services, using the `requesterId` extracted from the JWT (section C.1). An id coming in the body is **never** trusted.
- A user with `isBanned = true` cannot access any function (RNF-007); the Spring Security filter rejects it before it reaches the controllers.

### Error response format

All error responses follow the same JSON format:

```json
{
  "timestamp": "2026-06-01T14:32:11Z",
  "status": 400,
  "error": "Bad Request",
  "message": "Validation failed",
  "fieldErrors": {
    "email": "is not a valid email",
    "password": "must be at least 8 characters"
  },
  "path": "/api/v1/auth/register"
}
```

The `fieldErrors` field only appears in validation errors.

> **Future recommendation — align with RFC 9457 (Problem Details)**: there is a formal IETF standard for error responses in HTTP APIs, **RFC 9457 — Problem Details for HTTP APIs** (July 2023, replaces RFC 7807). It defines the `application/problem+json` media type with the fields `type`, `title`, `status`, `detail`, `instance`. Spring Boot 3 includes native support through the `ProblemDetail` class and `ProblemDetailsExceptionHandler`. The current format of this document is compatible in spirit but not identical to the standard.
>
> The team's current decision is to keep the generic format above. Adopting RFC 9457 later would provide interoperability with clients and libraries that understand it out-of-the-box; it remains a future improvement to discuss with the team. If adopted, the format would be:
>
> ```json
> {
>   "type": "https://api.marketplace.example/problems/validation-error",
>   "title": "Validation failed",
>   "status": 400,
>   "detail": "One or more fields failed validation",
>   "instance": "/api/v1/auth/register",
>   "errors": {
>     "email": "is not a valid email",
>     "password": "must be at least 8 characters"
>   }
> }
> ```

---

## 1. Authentication

`UserAuthenticationService` · `PasswordResetTokenService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `POST` | `/api/v1/auth/register` | `register(RegisterDTO, roleName)` | Public | RF-002, RF-004 |
| `POST` | `/api/v1/auth/login` | `login(email, rawPassword)` | Public | RF-001 |
| `POST` | `/api/v1/auth/password-reset` | `requestPasswordReset(email)` | Public | RF-003 |
| `POST` | `/api/v1/auth/password-reset/confirm` | `confirmPasswordReset(rawToken, newPassword)` | Public (with token) | RF-003 |

**Notes**:
- `register` receives the desired role (`CLIENT` or `OFFERER` — never `ADMIN`) in the body. It validates the input and delegates the common creation (credentials + profile + roles + consent) to `UserCreationService.createUserAccount`. Returns the JWT.
- `password-reset/confirm` receives the token in the body, not in the query, because it is sensitive (it must not end up in URL logs).

---

## 2. Account management

`UserService` · `UserDeletionService` · `UserRoleService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `PATCH` | `/api/v1/users/me/password` | `changePassword(userId, currentRaw, newRaw)` | Logged | RF-007 |
| `PATCH` | `/api/v1/users/me/email` | `changeEmail(userId, newEmail)` | Logged | RF-007 |
| `DELETE` | `/api/v1/users/me` | `UserDeletionService.deleteUser(userId)` | Logged | RF-008 |
| `POST` | `/api/v1/users/me/roles/offerer` | `acquireRole(userId, OFFERER)` | Logged (CLIENT) | RF-010 |
| `POST` | `/api/v1/users/me/roles/client` | `acquireRole(userId, CLIENT)` | Logged (OFFERER) | RF-011 |
| `GET` | `/api/v1/users/me/roles` | `getUserRoles(userId)` | Logged | — |

**Notes**:
- Self-assignment of a role uses `acquireRole`, which validates that the role is `CLIENT` or `OFFERER` (never `ADMIN`) and that the user is assigning it to themselves; internally it delegates to the low-level mechanism `assignRole`.

---

## 3. Personal profile

`UserProfileService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/users/me/profile` | `getProfileInfo(userId)` | Logged | RF-005 |
| `PATCH` | `/api/v1/users/me/profile` | `patchProfile(userId, PatchProfileDTO)` | Logged | RF-006 |
| `PATCH` | `/api/v1/users/me/main-address` | `updateMainAddress(userId, addressId)` | Logged | — |

**Notes**:
- `patchProfile` updates only the non-null fields sent (semantic PATCH). Editable fields: `fullName`, `phone`, `photoUrl`, `description`. `documentType` and `documentNumber` are NOT editable.
- `phone` is encrypted with AES-256-GCM before persisting (RNF-005).

---

## 4. Addresses

`AddressService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/users/me/addresses` | `getUserAddresses(userId)` | Logged | RF-009 |
| `POST` | `/api/v1/users/me/addresses` | `createAddress(userId, CreateAddressDTO)` | Logged | RF-009 |
| `PATCH` | `/api/v1/addresses/{id}` | `updateAddress(addressId, PatchAddressDTO)` | Owner | RF-009 |
| `DELETE` | `/api/v1/addresses/{id}` | `deleteAddress(userId, addressId)` | Owner | RF-009 |
| `POST` | `/api/v1/addresses/verify` | `verifyAddress + getCoordinates` | Logged | RNF-019 |

**Notes**:
- `POST /addresses/verify` receives `{ addressLine, city }` and returns `{ valid, latitude, longitude }`. Used by the frontend to validate addresses in forms before creating them. (RF-009 + RNF-019)
- The address line is encrypted with AES-256-GCM before persisting (RNF-005).
- Deleting the active main address is not allowed.

---

## 5. Offerer profile

`OffererProfileService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/offerers/{id}` | `getPublicProfile(userId)` | Public | RF-015, RF-027 |
| `GET` | `/api/v1/offerers/{id}/summary` | `getProfileSummary(userId)` | Public | — |
| `PATCH` | `/api/v1/offerers/me` | `patchOffererProfile(userId, PatchOffererProfileDTO)` | OFFERER | RF-015, RF-012 |

**Notes**:
- Editable fields: `whatsappNumber`, `publicDescription`, `specialty`. The frontend builds the WhatsApp link from the number (RF-026).

---

## 6. Categories

`CategoryService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/categories` | `getCategories()` | Public | — |

---

## 7. Services — management and query

`ServiceManagementService` · `ServiceQueryService` · `ServiceSearchService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/services` | `searchServices(filters, pageable)` | Public | RF-024, RF-025 |
| `GET` | `/api/v1/services/{id}` | `getServiceDetail(serviceId)` | Public | RF-028 |
| `GET` | `/api/v1/services/{id}/summary` | `getServiceSummary(serviceId)` | Public | — |
| `POST` | `/api/v1/services` | `createService(offererId, CreateServiceDTO)` | OFFERER | RF-013 |
| `PATCH` | `/api/v1/services/{id}` | `patchService(serviceId, PatchServiceDTO)` | Owner (OFFERER) | RF-013 |
| `DELETE` | `/api/v1/services/{id}` | `deleteService(serviceId)` | Owner (OFFERER) | RF-013 |
| `POST` | `/api/v1/services/{id}/activate` | `activateService(serviceId)` | Owner (OFFERER) | RF-076 |
| `POST` | `/api/v1/services/{id}/deactivate` | `deactivateService(serviceId)` | Owner (OFFERER) | RF-076 |
| `GET` | `/api/v1/offerers/{id}/services` | `getServicesByOfferer(offererId)` | Public | — |

**Search filters** (`GET /api/v1/services`, query params):
`name`, `categoryId`, `offererId`, `offererType` (NATURAL/COMPANY), `minPrice`, `maxPrice`, `maxDuration`, `lat`, `lon`, `maxDistanceKm`, `minRating`, `dayOfWeek`, `timeFrom`, `timeTo`, `active`. Paginated and sortable.

---

## 8. Service schedule

`ServiceAvailabilityService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/services/{id}/schedule` | `getServiceSchedule(serviceId)` | Public | — |
| `PUT` | `/api/v1/services/{id}/schedule` | `setServiceSchedule(serviceId, slots)` | Owner | RF-021 |
| `DELETE` | `/api/v1/services/{id}/schedule/slots/{slotId}` | `deleteSlot(slotId)` | Owner | RF-021 |
| `POST` | `/api/v1/services/{id}/schedule/slots/{slotId}/activate` | `activateSlot(slotId)` | Owner | RF-021 |
| `POST` | `/api/v1/services/{id}/schedule/slots/{slotId}/deactivate` | `deactivateSlot(slotId)` | Owner | RF-021 |
| `POST` | `/api/v1/services/{id}/schedule/apply-offerer-template` | `applyOffererTemplate(serviceId, offererId)` | Owner (OFFERER) | RF-021 |

**Note**: `PUT` replaces the entire schedule (atomic delete + insert); the creation and editing of time slots is done through that bulk replacement. On individual slots only delete and activate/deactivate remain (`createSlot`/`updateSlot` were removed). `apply-offerer-template` initializes the service schedule from the offerer's general template.

---

## 9. Offerer general availability

`OffererAvailabilityService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/offerers/me/availability` | `getSchedule(offererId)` | OFFERER | — |
| `PUT` | `/api/v1/offerers/me/availability` | `setSchedule(offererId, slots)` | OFFERER | RF-072 |
| `DELETE` | `/api/v1/offerers/me/availability/slots/{id}` | `deleteSlot(slotId)` | Owner | RF-072 |
| `POST` | `/api/v1/offerers/me/availability/slots/{id}/activate` | `activateSlot(slotId)` | Owner | RF-072 |
| `POST` | `/api/v1/offerers/me/availability/slots/{id}/deactivate` | `deactivateSlot(slotId)` | Owner | RF-072 |

**Note**: the creation and editing of time slots is done with `PUT` (bulk replacement); `createSlot`/`updateSlot` were removed. On individual slots only delete and activate/deactivate remain.

---

## 10. Service requests

`ServiceRequestQueryService` · `ServiceRequestCommandService`

### Queries

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/users/me/client-requests` | `getClientRequests(clientId, statuses, pageable)` | CLIENT | RF-030, RF-032, RF-038 |
| `GET` | `/api/v1/users/me/offerer-requests` | `getOffererRequests(offererId, statuses, pageable)` | OFFERER | RF-016, RF-020, RF-039 |
| `GET` | `/api/v1/service-requests/{id}` | `getRequestDetailForParty(requestId, requesterId)` | Involved party | RF-030 |
| `GET` | `/api/v1/service-requests/{id}/history` | `getRequestHistory(requestId)` | Involved party | — |

**List filters** (query params): `status` (comma-separated list of states, e.g. `?status=PENDING,ACCEPTED`). For "active" pass `PENDING,ACCEPTED`; for "history" pass `COMPLETED,NOT_PROVIDED,REJECTED,CANCELLED`.

### Commands (state transitions)

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `POST` | `/api/v1/service-requests` | `createRequest(clientId, serviceId, addressId, scheduledDate)` | CLIENT | RF-029 |
| `POST` | `/api/v1/service-requests/{id}/accept` | `acceptRequest(requestId, offererId)` | Owner (OFFERER) | RF-017 |
| `POST` | `/api/v1/service-requests/{id}/reject` | `rejectRequest(requestId, offererId)` | Owner (OFFERER) | RF-018 |
| `POST` | `/api/v1/service-requests/{id}/cancel` | `cancelRequest(requestId, userId)` | Involved party | RF-022, RF-031 |
| `POST` | `/api/v1/service-requests/{id}/mark-completed` | `markAsPresumablyCompleted(requestId, offererId)` | Owner (OFFERER) | RF-019 |
| `POST` | `/api/v1/service-requests/{id}/confirm-completion` | `confirmCompletion(requestId, clientId)` | Owner (CLIENT) | RF-037 |
| `POST` | `/api/v1/service-requests/{id}/mark-not-provided` | `markAsNotProvided(requestId, userId)` | Involved party | RF-073 |
| `POST` | `/api/v1/service-requests/{id}/reschedule` | `rescheduleRequest(requestId, newDate)` | Owner (CLIENT) | RF-033 |

**Notes**:
- Rescheduling creates a NEW request linked via `previousRequestId`. The previous one is left in a closing state.
- Each transition validates the current state (state machine in the domain). If the transition is not valid from the current state, it throws an exception → `409 Conflict`.

---

## 11. Reschedule proposals

`RescheduleProposalService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `POST` | `/api/v1/reschedule-proposals` | `createProposal(requestId, offererId, reason, proposedDate)` | OFFERER (request owner) | RF-023 |
| `GET` | `/api/v1/users/me/proposals/received` | `getProposalsForClient(clientId, statuses)` | CLIENT | RF-034 |
| `GET` | `/api/v1/users/me/proposals/sent` | `getProposalsByOfferer(offererId, statuses)` | OFFERER | — |
| `GET` | `/api/v1/service-requests/{id}/proposals` | `getProposalsByRequest(requestId)` | Involved party | — |
| `POST` | `/api/v1/reschedule-proposals/{id}/accept` | `acceptProposal(proposalId, clientId, confirmedDate)` | Owner (CLIENT) | RF-035 |
| `POST` | `/api/v1/reschedule-proposals/{id}/reject` | `rejectProposal(proposalId, clientId)` | Owner (CLIENT) | RF-036 |
| `POST` | `/api/v1/reschedule-proposals/{id}/cancel` | `cancelProposal(proposalId, offererId)` | Owner (OFFERER) | — |

---

## 12. Service ratings and reviews

`ServiceFeedbackService` · `ServiceFeedbackTagCatalogService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `POST` | `/api/v1/service-requests/{id}/feedback` | `submitServiceFeedback(clientId, requestId, rating, review)` | CLIENT | RF-041, RF-045 |
| `GET` | `/api/v1/service-requests/{id}/feedback` | `getServiceFeedback(requestId)` | Involved party | — |
| `GET` | `/api/v1/services/{id}/feedback` | `getServiceFeedbackList(serviceId, pageable)` | Public | RF-040, RF-046 |
| `GET` | `/api/v1/clients/{id}/service-feedback` | `getServiceFeedbackByClient(clientId, pageable)` | Owner (self) / ADMIN | — |
| `GET` | `/api/v1/service-feedback-tags` | `getCatalog()` | Public | — |

**Notes**:
- A single POST groups rating + review (either can be null; if both are null, it does nothing).
- Rating is only allowed from the "presumably completed" state onward.
- `GET /clients/{id}/service-feedback` lists all the feedback a client has **left** about services (their history as a reviewer), unlike `/services/{id}/feedback`, which is the feedback **received** by a service.

---

## 13. Client ratings and reviews

`ClientFeedbackService` · `ClientFeedbackTagCatalogService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `POST` | `/api/v1/service-requests/{id}/client-feedback` | `submitClientFeedback(offererId, requestId, clientId, rating, review)` | OFFERER | RF-043, RF-044 |
| `GET` | `/api/v1/service-requests/{id}/client-feedback` | `getClientFeedback(requestId)` | Involved party | — |
| `GET` | `/api/v1/users/{id}/client-feedback` | `getClientFeedbackList(clientId, pageable)` | OFFERER (with shared request) / ADMIN | RF-047 |
| `GET` | `/api/v1/offerers/{id}/client-feedback` | `getClientFeedbackByOfferer(offererId, pageable)` | Owner (self) / ADMIN | — |
| `GET` | `/api/v1/client-feedback-tags` | `getCatalog()` | Public | — |

**Note**: `GET /offerers/{id}/client-feedback` lists all the feedback an offerer has **left** about clients (their history as a reviewer), unlike `/users/{id}/client-feedback`, which is the feedback **received** by a client.

---

## 14. Metrics

`ServiceMetricsService` · `OffererMetricsService` · `ClientMetricsService` · `*TagMetricsService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/services/{id}/metrics` | `getMetrics(serviceId)` | Public | RF-040 |
| `GET` | `/api/v1/services/{id}/tag-metrics` | `ServiceTagMetricsService.getTagMetrics(serviceId)` | Public | — |
| `GET` | `/api/v1/offerers/{id}/metrics` | `OffererMetricsService.getAllMetrics(offererId)` | Logged | RF-042, RF-053 |
| `GET` | `/api/v1/offerers/{id}/metrics/main` | `getMainMetrics(offererId)` | Public | RF-042, RF-053 |
| `GET` | `/api/v1/offerers/{id}/tag-metrics` | `OffererTagMetricsService.getTagMetrics(offererId)` | Public | — |
| `GET` | `/api/v1/clients/{id}/metrics` | `ClientMetricsService.getAllMetrics(clientId)` | OFFERER (with shared request) / ADMIN | RF-054 |
| `GET` | `/api/v1/clients/{id}/metrics/main` | `getMainMetrics(clientId)` | OFFERER (with shared request) / ADMIN | RF-054 |
| `GET` | `/api/v1/clients/{id}/tag-metrics` | `ClientTagMetricsService.getTagMetrics(clientId)` | OFFERER (with shared request) / ADMIN | — |
| `GET` | `/api/v1/users/me/metrics` | (delegates according to the user's roles) | Logged | RF-051, RF-052 |

**Note**: `/users/me/metrics` returns an object with `offererMetrics` and/or `clientMetrics` according to the roles of the authenticated user.

---

## 15. Reports

`ReportService` · `RequestReportService` · `ServiceFeedbackReportService` · `ClientFeedbackReportService` · `ReportActionService`

### Creation

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `POST` | `/api/v1/reports/requests` | `RequestReportService.createReport(...)` | Involved party | RF-055, RF-057, RF-073 |
| `POST` | `/api/v1/reports/service-feedback` | `ServiceFeedbackReportService.createReport(...)` | Logged | RF-056 |
| `POST` | `/api/v1/reports/client-feedback` | `ClientFeedbackReportService.createReport(...)` | Logged | RF-056 |

### Query

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/reports` | `ReportService.getReports(type, category, status, pageable)` | ADMIN | RF-058 |
| `GET` | `/api/v1/reports/{id}` | (dispatch by type, returns the subtype detail) | ADMIN | RF-058 |
| `GET` | `/api/v1/reports/{id}/actions` | `ReportActionService.getActionsByReport(reportId)` | ADMIN | RF-071 |
| `GET` | `/api/v1/users/{id}/reports/received` | `ReportService.getReportsByReportedUser(userId)` | ADMIN | RF-081 |
| `GET` | `/api/v1/users/{id}/reports/sent` | `ReportService.getReportsByReporter(userId)` | ADMIN | RF-081 |

---

## 16. Moderation (admin actions on reports)

`ModerationService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `POST` | `/api/v1/reports/{id}/actions/warn` | `warnUser(reportId, adminId)` | ADMIN | RF-060, RF-071 |
| `POST` | `/api/v1/reports/{id}/actions/ban` | `banUserFromReport(reportId, adminId)` | ADMIN | RF-069, RF-063 |
| `POST` | `/api/v1/reports/{id}/actions/revert-feedback` | `revertFeedbackFromReport(reportId, adminId)` | ADMIN | RF-049 |
| `POST` | `/api/v1/reports/{id}/actions/close` | `closeReport(reportId, adminId)` | ADMIN | RF-059 |
| `POST` | `/api/v1/reports/{id}/actions/mark-not-provided` | `markRequestAsNotProvided(reportId, adminId)` | ADMIN | RF-074 |

**Notes**:
- All actions receive the `reportId` and, after executing, close the report (common step `finalizeReport`).
- `revert-feedback` (`revertFeedbackFromReport`) delegates to the feedback facade (`FeedbackFlow.remove`), which deletes the rating/review and publishes the deletion events. `mark-not-provided` delegates the state change to `ServiceRequestCommandService.markAsNotProvided`.

---

## 17. Administration

`AdminService` · `UserRoleService` · `RoleService`

### Users

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/admin/users` | `searchUsers(filters, pageable)` | ADMIN | RF-068 |
| `GET` | `/api/v1/admin/users/{id}` | `getUserAdminDetail(userId)` | ADMIN | RF-081 |
| `POST` | `/api/v1/admin/users` | `createUserByAdmin(adminId, CreateUserDTO, roleName)` | ADMIN | — |
| `POST` | `/api/v1/admin/users/{id}/ban` | `banUser(adminId, userId)` | ADMIN | RF-069, RF-063 |
| `POST` | `/api/v1/admin/users/{id}/unban` | `unbanUser(adminId, userId)` | ADMIN | RF-070, RF-075 |
| `DELETE` | `/api/v1/admin/users/{id}` | `deleteUser(adminId, userId)` | ADMIN | RF-068 |

### Roles

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/admin/roles` | `RoleService.getRoles()` | ADMIN | — |
| `GET` | `/api/v1/admin/users/{id}/roles` | `getUserRoles(userId)` | ADMIN | RF-067 |
| `POST` | `/api/v1/admin/users/{id}/roles` | `assignRole(userId, roleId)` | ADMIN | RF-065 |
| `POST` | `/api/v1/admin/users/{id}/roles/admin` | `grantAdminRole(adminId, userId)` | ADMIN | — |
| `DELETE` | `/api/v1/admin/users/{id}/roles/{roleId}` | `removeRole(userId, roleId)` | ADMIN | RF-066 |

**Note**: the admin's generic role assignment covers `CLIENT`/`OFFERER`. **Promoting** an existing user to `ADMIN` goes through the dedicated `grantAdminRole` method (`POST .../roles/admin`), which performs checks and delegates to `assignRole`; together with `createUserByAdmin` (new account) they are the two paths to ADMIN. User self-assignment (section 2) is limited to `CLIENT`/`OFFERER`.

### Services and reviews (direct actions)

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `DELETE` | `/api/v1/admin/services/{id}` | `ServiceManagementService.deleteService(serviceId)` | ADMIN | RF-064 |
| `GET` | `/api/v1/admin/feedback` | (combined search; reuses the feedback listings from sections 12–13) | ADMIN | RF-048 |
| `POST` | `/api/v1/admin/feedback/remove` | `removeFeedbackDirectly(adminId, CreateReportDTO)` | ADMIN | RF-049 |

**Note**: the removal of an inappropriate review (RF-049) has two paths, both of which go through the feedback flow (`FeedbackFlow.remove`) and leave an audit trail (report + `ReportAction`): (a) if the review was reported, the moderation action `POST /reports/{id}/actions/revert-feedback` (section 16); (b) if it was not reported, `POST /admin/feedback/remove` → `removeFeedbackDirectly`, which internally creates a report (admin as reporter) and resolves it with `revertFeedbackFromReport`. The direct `DELETE /admin/feedback/...` endpoints were removed.

---

## 18. Notifications

`NotificationDeliveryService` · `NotificationChannelService`

| Method | Route | Service | Access | Requirement |
|---|---|---|---|---|
| `GET` | `/api/v1/notifications` | `getDeliveries(userId, read, channelId, status, pageable)` | Logged | RF-061, RF-062, RF-082–RF-089 |
| `POST` | `/api/v1/notifications/{id}/read` | `markAsRead(deliveryId)` | Owner | — |
| `GET` | `/api/v1/notification-channels` | `getChannels()` | Logged | — |

**Notes**:
- `NotificationService.notify` and `NotificationDeliveryService.deliver` are **internal**; they are not exposed as endpoints. They are triggered by the services when a business event occurs.
- List filters: `read` (true/false), `channelId`, `status` (PENDING/SENT/FAILED).
- The updated backlog broke the notifications down by event. To the **offerer**: `RF-061` (new request), `RF-082` (client reschedules), `RF-083` (client cancels), and `RF-084` (report against them). To the **client**: `RF-062` (request accepted), `RF-085` (rejected), `RF-086` (the offerer cancels), `RF-087` (reschedule proposal), `RF-088` (report against them), and `RF-089` (service completed). Since delivery is internal, `GET /notifications` is the only endpoint that exposes them and therefore covers that entire set (`RF-061, RF-062, RF-082–RF-089`).

---

## 19. Health endpoint (Actuator)

| Method | Route | Access | Notes |
|---|---|---|---|
| `GET` | `/actuator/health` | Public | Health check for load balancers and Kubernetes. Returns `{ "status": "UP" }` when everything is healthy. |
| `GET` | `/actuator/info` | Public | Basic information (version, build). |

The remaining Actuator endpoints (metrics, env, loggers) are disabled by default. They are enabled selectively according to observability needs.

---

## Summary — HTTP methods by operation type

This table helps decide which method to use when adding new endpoints:

| Operation | Method | Example |
|---|---|---|
| List/search with filters | `GET` | `GET /services?category=...` |
| View a resource | `GET` | `GET /services/{id}` |
| Create a resource | `POST` | `POST /services` |
| Partial update (form) | `PATCH` | `PATCH /services/{id}` |
| Full replacement (rare case, e.g. complete schedule) | `PUT` | `PUT /services/{id}/schedule` |
| Delete | `DELETE` | `DELETE /services/{id}` |
| State transition | `POST` on an action sub-resource | `POST /service-requests/{id}/accept` |
| Activate/deactivate (toggle) | `POST` on a sub-resource | `POST /services/{id}/activate` |
| One-off non-CRUD action | `POST` on a sub-resource | `POST /addresses/verify` |

---

## References and standards

The conventions applied in this document come from three levels of sources: the foundational REST document, the official HTTP standards published by the IETF, and the style guides of recognized industry organizations. Below, ordered by category.

### Architectural foundation

REST is not a protocol or a technical standard, but an **architectural style** proposed by Roy Fielding (co-author of the early HTTP specifications) in his 2000 doctoral dissertation:

- **Fielding, R. T. (2000).** *Architectural Styles and the Design of Network-based Software Architectures*. PhD Dissertation, University of California, Irvine. Chapter 5 ("Representational State Transfer"). [https://ics.uci.edu/~fielding/pubs/dissertation/top.htm](https://ics.uci.edu/~fielding/pubs/dissertation/top.htm)

### Official standards — IETF (Internet Engineering Task Force)

The following documents are **RFCs** (Request for Comments), the official technical standards that govern Internet protocols. They are the only items in this list with real normative authority:

- **RFC 9110 — HTTP Semantics** (June 2022). Defines HTTP semantics independent of the protocol version: methods, status codes, headers, idempotency, safety. **Replaces the RFC 7230–7235 series (2014)**. [https://www.rfc-editor.org/rfc/rfc9110.html](https://www.rfc-editor.org/rfc/rfc9110.html)
- **RFC 9111 — HTTP Caching** (June 2022). HTTP response caching. [https://www.rfc-editor.org/rfc/rfc9111.html](https://www.rfc-editor.org/rfc/rfc9111.html)
- **RFC 5789 — PATCH Method for HTTP** (March 2010). Defines the PATCH method and its use for partial updates. [https://www.rfc-editor.org/rfc/rfc5789.html](https://www.rfc-editor.org/rfc/rfc5789.html)
- **RFC 9457 — Problem Details for HTTP APIs** (July 2023). Standard format for error responses with the `application/problem+json` media type. **Replaces RFC 7807 (2016)**. [https://www.rfc-editor.org/rfc/rfc9457.html](https://www.rfc-editor.org/rfc/rfc9457.html)
- **RFC 6750 — OAuth 2.0 Bearer Token Usage** (October 2012). Defines the `Authorization: Bearer <token>` scheme. [https://www.rfc-editor.org/rfc/rfc6750.html](https://www.rfc-editor.org/rfc/rfc6750.html)
- **RFC 7519 — JSON Web Token (JWT)** (May 2015). Format of the token used for authentication. [https://www.rfc-editor.org/rfc/rfc7519.html](https://www.rfc-editor.org/rfc/rfc7519.html)
- **RFC 3986 — Uniform Resource Identifier (URI): Generic Syntax** (January 2005). General syntax of URIs/URLs. [https://www.rfc-editor.org/rfc/rfc3986.html](https://www.rfc-editor.org/rfc/rfc3986.html)

### Industry style guides

There is no IETF standard governing endpoint design (resource naming, nesting, versioning). The following guides are the most cited and influential references in the industry. When two or more agree, we consider it de facto practice:

- **Microsoft REST API Guidelines**. Microsoft's internal guidelines, published openly as a reference for the community. They cover naming, methods, versioning, pagination, filtering, error handling. [https://github.com/microsoft/api-guidelines](https://github.com/microsoft/api-guidelines)
- **Google Cloud API Design Guide**. Google's guide for API design (REST and gRPC). It is especially strong in resource modeling and custom methods. [https://cloud.google.com/apis/design](https://cloud.google.com/apis/design)
- **Zalando RESTful API Guidelines**. One of the most complete and respected guides; published by Zalando (Europe's largest online fashion store). Structured into rules with MUST/SHOULD/COULD according to RFC 2119. [https://opensource.zalando.com/restful-api-guidelines/](https://opensource.zalando.com/restful-api-guidelines/)
- **PayPal API Style Guide**. PayPal's public guide, with emphasis on consistency and version support. [https://github.com/paypal/api-standards](https://github.com/paypal/api-standards)
- **JSON:API Specification**. Community specification for the structure of JSON payloads, including pagination, relationship, and filter conventions. More opinionated than the previous ones; we do not follow it to the letter in this project. [https://jsonapi.org/](https://jsonapi.org/)

### API documentation specification

- **OpenAPI Specification (OAS) 3.1**. Standard of the OpenAPI Initiative (under the Linux Foundation) for describing HTTP APIs. It is the format we will use to document the API; Spring Boot integrates it through `springdoc-openapi`. [https://spec.openapis.org/oas/latest.html](https://spec.openapis.org/oas/latest.html)

### Reference books

Although they are not standards, they are classic readings that synthesize the previous practices:

- **Masse, M. (2011).** *REST API Design Rulebook*. O'Reilly. Concrete rules for naming, methods, and versioning.
- **Richardson, L., Amundsen, M., & Ruby, S. (2013).** *RESTful Web APIs*. O'Reilly. One of the most complete references on REST design and hypermedia.

### Additional conventions mentioned in the document

- The use of the `/me` path for the authenticated user is a de facto convention adopted by the most widely used public APIs: GitHub (`/user`), Spotify (`/me`), Slack (`auth.test`), Twitter/X (`/users/me`). It is not in an RFC or an official guide, but it is widely recognized and simplifies both the URL and the authorship check.
- The **action sub-resources** pattern (`POST /resource/{id}/action`) follows the "Custom Methods" section of the Google API Design Guide. It is the idiomatic way to model operations that do not fit pure CRUD and that the project uses for all state transitions of service requests.

---

## Suggested next steps

1. **Define the input and output DTOs** associated with each endpoint (records with their fields and Bean Validation constraints).
2. **Define the JWT format** and the claims it will carry (userId, roles, expiration).
3. **Configure Spring Security** with the JWT filter and the per-endpoint authorization rules.
4. **Create the global `@RestControllerAdvice`** with the handlers for the domain exceptions (`UnauthorizedException`, `InvalidStateException`, `NotFoundException`, `ConflictException`, `MethodArgumentNotValidException`).
5. **Document the API with OpenAPI/Swagger** (springdoc-openapi) so the frontend has an interactive reference.
