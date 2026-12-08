# Service Class Diagram — Services Marketplace

Diagram of the **services layer** (application layer), organized by the system's 8 modules.
Each block is an independent Mermaid diagram that can be rendered separately.

> How to view it rendered: paste each block into [mermaid.live](https://mermaid.live), or open this file in GitHub / VS Code (with the Mermaid extension).

**Conventions:**
- `<<orchestrator>>` — class that coordinates several services in one transaction.
- `<<scheduled>>` — automatic tasks (`@Scheduled`).
- `..>` (dotted line) — dependency relationship ("uses / depends on").
- Event listeners are indicated with a note; they are not direct calls but a reaction to published events.

---

## Module 1 — Auth & Users

```mermaid
classDiagram
    class UserAuthenticationService {
        <<orchestrator>>
        +login(email, rawPassword) AuthResponseDTO
        +register(dto, roleName) AuthResponseDTO
        +requestPasswordReset(email) void
        +confirmPasswordReset(rawToken, newPassword) void
    }
    class UserService {
        +createUser(email, rawPassword) User
        +changePassword(userId, currentRaw, newRaw) void
        +changeEmail(userId, newEmail) void
        +banUser(userId) void
        +unbanUser(userId) void
    }
    class UserDeletionService {
        <<orchestrator>>
        +deleteUser(userId) void
    }
    class AdminService {
        +createAdmin(requestingAdminId, dto) User
        +searchUsers(filters, pageable) Page~UserSummaryDTO~
        +getUserAdminDetail(userId) UserAdminDetailDTO
        +banUser(adminId, userId) void
        +unbanUser(adminId, userId) void
        +deleteUser(adminId, userId) void
    }
    class RoleService {
        +getRoles() List~Role~
    }
    class UserRoleService {
        +getUserRoles(userId) List~Role~
        +hasRole(userId, roleName) boolean
        +assignRole(userId, roleId) void
        +removeRole(userId, roleId) void
    }
    class ConsentService {
        +createConsent(userId, accepted) Consent
        +hasConsented(userId) boolean
    }
    class PasswordResetTokenService {
        +createToken(userId) PasswordResetToken
        +validateToken(userId, rawToken) TokenValidationResult
        +markTokenAsUsed(tokenId) void
    }

    UserAuthenticationService ..> UserService : uses
    UserAuthenticationService ..> ConsentService : uses
    UserAuthenticationService ..> UserRoleService : uses
    UserAuthenticationService ..> PasswordResetTokenService : uses
    UserAuthenticationService ..> NotificationService : uses
    UserDeletionService ..> UserService : uses
    UserDeletionService ..> ServiceManagementService : uses
    UserDeletionService ..> ServiceRequestCommandService : uses
    AdminService ..> UserService : uses
    AdminService ..> UserDeletionService : uses
    AdminService ..> NotificationService : uses
```

---

## Module 2 — Profiles

```mermaid
classDiagram
    class UserProfileService {
        +getProfileInfo(userId) UserProfileDTO
        +patchProfile(userId, dto) void
        +updateMainAddress(userId, addressId) void
    }
    class AddressService {
        +getUserAddresses(userId) List~Address~
        +createAddress(userId, dto) Address
        +updateAddress(addressId, dto) Address
        +deleteAddress(addressId) void
    }
    class OffererProfileService {
        +getPublicProfile(userId) OffererProfilePublicDTO
        +getProfileSummary(userId) OffererProfileSummaryDTO
        +patchOffererProfile(userId, dto) void
    }
    class OffererAvailabilityService {
        +getSchedule(offererId) List~OffererAvailability~
        +setSchedule(offererId, slots) void
        +createSlot(offererId, dayOfWeek, start, end) OffererAvailability
        +deleteSlot(slotId) void
        +updateSlot(slotId, dayOfWeek, start, end) OffererAvailability
        +activateSlot(slotId) void
        +deactivateSlot(slotId) void
    }

    UserProfileService ..> AddressService : uses (main address)
    AddressService ..> GeocodingPort : uses (coordinates)
    note for AddressService "patchProfile and createAddress encrypt PII (AES-256-GCM)"
```

---

## Module 3 — Services

```mermaid
classDiagram
    class CategoryService {
        +getCategories() List~Category~
    }
    class ServiceQueryService {
        +getServiceSummary(serviceId) ServiceSummaryDTO
        +getServiceDetail(serviceId) ServiceDetailDTO
        +getServicesByOfferer(offererId) List~ServiceSummaryDTO~
        +countServicesByOfferer(offererId) int
    }
    class ServiceManagementService {
        +createService(offererId, dto) Service
        +deleteService(serviceId) void
        +deactivateAllByOfferer(offererId) void
        +activateService(serviceId) void
        +deactivateService(serviceId) void
        +patchService(serviceId, dto) void
    }
    class ServiceSearchService {
        +searchServices(filters, pageable) Page~ServiceSummaryDTO~
    }
    class ServiceAvailabilityService {
        +getServiceSchedule(serviceId) List~ServiceAvailability~
        +setServiceSchedule(serviceId, slots) void
        +createSlot(serviceId, dayOfWeek, start, end) ServiceAvailability
        +deleteSlot(slotId) void
        +updateSlot(slotId, dayOfWeek, start, end) ServiceAvailability
        +activateSlot(slotId) void
        +deactivateSlot(slotId) void
    }

    ServiceManagementService ..> ServiceMetricsService : creates metrics (init)
    ServiceManagementService ..> ServiceAvailabilityService : creates slots
    ServiceQueryService ..> ServiceReviewService : reviews in detail
    ServiceQueryService ..> OffererProfileService : offerer summary
    note for ServiceManagementService "createService is @Transactional: Service + ServiceMetrics + slots"
```

---

## Module 4 — Service Requests

```mermaid
classDiagram
    class ServiceRequestQueryService {
        +getClientRequests(clientId, statuses, pageable) Page~ServiceRequestDTO~
        +getOffererRequests(offererId, statuses, pageable) Page~ServiceRequestDTO~
        +getRequestDetailForParty(requestId, requesterId) ServiceRequestDetailDTO
        +getRequestDetailForAdmin(requestId) AdminRequestDetailDTO
        +getRequestHistory(requestId) List~RequestHistoryDTO~
        +countClientRequests(clientId) int
        +countOffererRequests(offererId) int
    }
    class ServiceRequestCommandService {
        +createRequest(clientId, serviceId, addressId, scheduledDate) ServiceRequest
        +checkServiceAvailability(serviceId, scheduledDate) boolean
        +checkWithinRadius(serviceId, clientAddressId) boolean
        +acceptRequest(requestId, offererId) void
        +rejectRequest(requestId, offererId) void
        +markAsPresumablyCompleted(requestId, offererId) void
        +confirmCompletion(requestId, clientId) void
        +markAsNotProvided(requestId, userId) void
        +cancelRequest(requestId, userId) void
        +rescheduleRequest(requestId, newDate) ServiceRequest
    }
    class RescheduleProposalService {
        +createProposal(requestId, offererId, reason, proposedDate) RescheduleProposal
        +acceptProposal(proposalId, clientId, confirmedDate) ServiceRequest
        +rejectProposal(proposalId, clientId) void
        +cancelProposal(proposalId, offererId) void
        +getProposalsForClient(clientId, statuses) List~RescheduleProposalDTO~
        +getProposalsByOfferer(offererId, statuses) List~RescheduleProposalDTO~
        +getProposalsByRequest(requestId) List~RescheduleProposalDTO~
    }
    class ScheduledTasksService {
        <<scheduled>>
        +rejectExpiredPendingRequests() void
        +markStaleAcceptedAsNotProvided() void
        +rejectExpiredProposals() void
        +finalizeUnconfirmedCompletions() void
    }

    ServiceRequestCommandService ..> ServiceQueryService : validates active service
    ServiceRequestCommandService ..> GeocodingPort : distance/radius
    RescheduleProposalService ..> ServiceRequestCommandService : acceptProposal → reschedule
    ScheduledTasksService ..> ServiceRequestCommandService : automatic transitions
    ScheduledTasksService ..> RescheduleProposalService : rejects expired proposals
    ScheduledTasksService ..> NotificationService : notifies the parties
    note for ServiceRequestCommandService "Rescheduling creates a new request with previousRequestId (chain). Transitions publish RequestStatusChangedEvent."
```

---

## Module 5 — Reviews & Ratings

```mermaid
classDiagram
    class ServiceFeedbackService {
        <<orchestrator>>
        +submitServiceFeedback(clientId, requestId, rating, review) void
        +getServiceFeedback(requestId) ServiceFeedbackDTO
        +getServiceFeedbackList(serviceId, pageable) Page~ServiceFeedbackDTO~
        +revertFeedback(requestId) boolean
    }
    class ServiceRatingService {
        +addRating(clientId, requestId, rating) ServiceRating
        +deleteRating(requestId, clientId) void
    }
    class ServiceReviewService {
        +createReview(clientId, requestId, comment, tagIds) ServiceReview
        +deleteReview(requestId, clientId) void
    }
    class ServiceReviewTagCatalogService {
        +getCatalog() List~ServiceReviewTagCatalog~
    }
    class ClientFeedbackService {
        <<orchestrator>>
        +submitClientFeedback(offererId, requestId, clientId, rating, review) void
        +getClientFeedback(requestId) ClientFeedbackDTO
        +getClientFeedbackList(clientId, pageable) Page~ClientFeedbackDTO~
        +revertFeedback(requestId) boolean
    }
    class ClientRatingService {
        +addRating(offererId, requestId, clientId, rating) ClientRating
        +deleteRating(requestId, offererId) void
    }
    class ClientReviewService {
        +createReview(offererId, requestId, comment, tagIds) ClientReview
        +deleteReview(requestId, offererId) void
    }
    class ClientReviewTagCatalogService {
        +getCatalog() List~ClientReviewTagCatalog~
    }

    ServiceFeedbackService ..> ServiceRatingService : creates/queries rating
    ServiceFeedbackService ..> ServiceReviewService : creates/queries review
    ClientFeedbackService ..> ClientRatingService : creates/queries rating
    ClientFeedbackService ..> ClientReviewService : creates/queries review
    note for ServiceFeedbackService "Validates status and uniqueness. addRating publishes ServiceRatedEvent; createReview publishes ReviewCreatedEvent / ReviewDeletedEvent (with tags + sentiment)."
```

---

## Module 6 — Metrics

```mermaid
classDiagram
    class ServiceMetricsService {
        +getMetrics(serviceId) ServiceMetrics
        +updateMetrics(ServiceRatedEvent) void
        +updateReviewCount(ReviewCreatedEvent) void
        +decrementReviewCount(ReviewDeletedEvent) void
    }
    class ServiceTagMetricsService {
        +getTagMetrics(serviceId) List~ServiceTagMetrics~
        +updateTagMetrics(ReviewCreatedEvent) void
        +decrementTagMetrics(ReviewDeletedEvent) void
    }
    class OffererMetricsService {
        +getAllMetrics(offererId) OffererMetrics
        +getMainMetrics(offererId) OffererMetricsSummaryDTO
        +updateMetrics(ServiceRatedEvent) void
        +updateReviewMetrics(ReviewCreatedEvent) void
        +decrementReviewMetrics(ReviewDeletedEvent) void
        +updateRequestMetrics(RequestStatusChangedEvent) void
    }
    class ClientMetricsService {
        +getAllMetrics(clientId) ClientMetrics
        +getMainMetrics(clientId) ClientMetricsSummaryDTO
        +updateMetrics(ClientRatedEvent) void
        +updateReviewMetrics(ReviewCreatedEvent) void
        +decrementReviewMetrics(ReviewDeletedEvent) void
        +updateRequestMetrics(RequestStatusChangedEvent) void
    }
    class OffererTagMetricsService {
        +getTagMetrics(offererId) List~OffererTagMetrics~
        +updateTagMetrics(ReviewCreatedEvent) void
        +decrementTagMetrics(ReviewDeletedEvent) void
    }
    class ClientTagMetricsService {
        +getTagMetrics(clientId) List~ClientTagMetrics~
        +updateTagMetrics(ReviewCreatedEvent) void
        +decrementTagMetrics(ReviewDeletedEvent) void
    }

    note for ServiceMetricsService "All update* are @EventListener: they react to events, they are not called directly. UPSERT pattern in the tag metrics."
```

---

## Module 7 — Reports

```mermaid
classDiagram
    class ReportService {
        +createBaseReport(reporterId, reportedUserId, type, category, reason) Report
        +getReportDetail(reportId) ReportDetailDTO
        +getReports(type, category, status, pageable) Page~ReportDTO~
        +getReportsByReporter(reporterId) List~ReportDTO~
        +getReportsByReportedUser(reportedUserId) List~ReportDTO~
        +countReportsByReportedUser(reportedUserId) int
        +countReportsByReporter(reporterId) int
    }
    class RequestReportService {
        +createRequestReport(reporterId, reportedUserId, category, reason, requestId) RequestReport
        +getRequestReportDetail(reportId) RequestReportDetailDTO
    }
    class ServiceReviewReportService {
        +createReport(reporterId, reportedUserId, category, reason, serviceReviewId) ServiceReviewReport
        +getReportDetail(reportId) ServiceReviewReportDetailDTO
    }
    class ClientReviewReportService {
        +createReport(reporterId, reportedUserId, category, reason, clientReviewId) ClientReviewReport
        +getReportDetail(reportId) ClientReviewReportDetailDTO
    }
    class ReportActionService {
        +createAction(reportId, adminId, actionTaken) ReportAction
        +getActionsByReport(reportId) List~ReportAction~
    }
    class ModerationService {
        <<orchestrator>>
        +warnUser(reportId, adminId) void
        +banUserFromReport(reportId, adminId) void
        +revertFeedback(reportId, adminId) void
        +closeReport(reportId, adminId) void
        -finalizeReport(reportId, adminId, actionText) void
    }

    RequestReportService ..> ReportService : createBaseReport
    ServiceReviewReportService ..> ReportService : createBaseReport
    ClientReviewReportService ..> ReportService : createBaseReport
    ModerationService ..> ReportActionService : records action
    ModerationService ..> UserService : banUser
    ModerationService ..> ServiceFeedbackService : revertFeedback (delegates)
    ModerationService ..> ClientFeedbackService : revertFeedback (delegates)
    ModerationService ..> NotificationService : notifies parties
    note for ModerationService "revertFeedback delegates to the corresponding FeedbackService (service or client) according to the report type; it receives a confirmation boolean and notifies the reported user. Each action closes the report via finalizeReport (private): it records ReportAction + closes + notifies the reporter."
```

---

## Module 8 — Notifications

```mermaid
classDiagram
    class NotificationService {
        <<orchestrator>>
        +notify(userId, type, title, message, entityType, entityId, channelIds, protectedData) void
        +createNotification(userId, type, title, message, entityType, entityId) Notification
    }
    class NotificationDeliveryService {
        +deliver(notificationId, channelId, protectedData) NotificationDelivery
        +getDeliveries(userId, read, channelId, status, pageable) Page~NotificationDeliveryDTO~
        +getDeliveryStatus(notificationId, channelId) String
        +isRead(notificationId, channelId) boolean
        +markAsRead(deliveryId) void
    }
    class NotificationChannelService {
        +getChannels() List~NotificationChannel~
    }

    NotificationService ..> NotificationDeliveryService : dispatches per channel
    NotificationDeliveryService ..> EmailPort : EMAIL channel (output port)
    NotificationDeliveryService ..> PushNotificationPort : PUSH channel (output port)
    note for NotificationDeliveryService "The channel adapter builds the final message with template + protectedData. protectedData is NOT persisted."
```

---

## Dependencies between modules (high-level view)

```mermaid
flowchart TD
    Auth["1 · Auth & Users"]
    Perfiles["2 · Profiles"]
    Servicios["3 · Services"]
    Solicitudes["4 · Requests"]
    Resenas["5 · Reviews"]
    Metricas["6 · Metrics"]
    Reportes["7 · Reports"]
    Notif["8 · Notifications"]
    Externos["External APIs"]

    Auth -->|delete user| Servicios
    Auth -->|delete user| Solicitudes
    Auth -->|emails, notices| Notif
    Servicios -->|init + detail| Metricas
    Servicios -->|reviews in detail| Resenas
    Solicitudes -->|distance/active| Servicios
    Solicitudes -->|notifies| Notif
    Resenas -.->|events| Metricas
    Solicitudes -.->|events| Metricas
    Reportes -->|ban, revert| Auth
    Reportes -->|revert feedback| Resenas
    Reportes -->|notifies| Notif
    Notif -->|EmailPort, PushPort| Externos

    classDef mod fill:#E6F1FB,stroke:#378ADD,color:#1A3D6E
    classDef ext fill:#F1EFE8,stroke:#888780,color:#5F5E5A
    class Auth,Perfiles,Servicios,Solicitudes,Resenas,Metricas,Reportes,Notif mod
    class Externos ext
```

> Note: the dotted arrows (`-.->`) are communication via **events** (decoupled); the solid ones are direct calls between services.
