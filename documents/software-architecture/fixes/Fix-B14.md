# Fix B14: Minor IDOR in the notifications `markAsRead` endpoint

## Bug Summary

**Severity:** LOW
**Module:** notifications
**Affected endpoint:** `POST /api/v1/notifications/{id}/read`

## Root Cause

The `markAsRead` endpoint in `NotificationController` was not explicitly protected in the security configuration (`SecurityConfig`). Although the controller uses `CurrentUser.id()`, which throws `UnauthorizedException` for unauthenticated users, the default security rule `.anyRequest().permitAll()` allowed unauthenticated requests to reach the controller, resulting in a 401 error instead of an appropriate access denial (401/403) at the security filter level.

Additionally, the `GET /api/v1/notifications` endpoint (list notifications) and `GET /api/v1/notification-channels` also lacked explicit protection.

## Related Files

1. **`backend/serviya/src/main/java/com/parosurvivors/serviya/config/SecurityConfig.java`** - Security configuration where the protection had to be added
2. **`backend/serviya/src/main/java/com/parosurvivors/serviya/notifications/infrastructure/adapters/input/NotificationController.java`** - Affected controller
3. **`backend/serviya/src/main/java/com/parosurvivors/serviya/notifications/application/services/NotificationDeliveryService.java`** - Service that already validated ownership via `findByIdAndUserId`

## Implemented Solution

Explicit rules were added in `SecurityConfig.java` to require authentication on the notification endpoints:

```java
// User notifications (module 8): listing and marking as read require authentication.
// Channels may be public, but the API declares bearerAuth.
.requestMatchers("/api/v1/notifications/**").authenticated()
.requestMatchers("/api/v1/notification-channels").authenticated()
```

These rules are placed **before** the `.anyRequest().permitAll()` rule to ensure they take precedence.

## Verification

1. **Successful compilation**: `./mvnw compile` passes without errors
2. **Unit tests**: `NotificationDeliveryServiceTest` passes correctly
3. **Consistency**: The `NotificationApi` interface already declared `@SecurityRequirement(name = "bearerAuth")`, confirming the design intent

## Impact

- The notification endpoints now reject unauthenticated requests at the security filter level (401) before reaching the controller
- The behavior is consistent with other similar endpoints such as `/api/v1/users/me/**` and `/api/v1/offerers/me/**`
- The low-level IDOR bug class in notifications is eliminated

## Additional Notes

This fix is part of the cross-cutting improvement **M1 — Centralized authorization layer** documented in `ESTADO-ACTUAL-Y-PLAN-FUTURO.md`, which aims to eliminate the IDOR bug class (B1–B4, B14) at the root through `@EnableMethodSecurity` + `@PreAuthorize` and uniform ownership verification.
