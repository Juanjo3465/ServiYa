# Fix B1 — IDOR in service writes

**Bug:** B1 (CRITICAL) — *Unauthenticated IDOR writes (update/delete/activate/deactivate/soft-delete)*
**Source:** `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` §4 (Bug catalog), *Bug* column.
**Commit:** `28cb9c5` (branch `main`).
**Status:** fixed and verified (325 unit tests green).

---

## What the bug was

Anyone (even **without being authenticated**) could perform these operations on a service
that did not belong to them and mutate it, simply by knowing/guessing its `id`:

- `PATCH /api/v1/services/{id}` — edit
- `DELETE /api/v1/services/{id}` — delete
- `PATCH /api/v1/services/{id}/soft-delete`
- `POST /api/v1/services/{id}/activate`
- `POST /api/v1/services/{id}/deactivate`

It is an **IDOR** (Insecure Direct Object Reference): the app trusted the `{id}` sent by the client
without verifying that the resource belonged to the requester.

## Why it happened (root cause)

There was no owner check anywhere in the write path. Three causes that added up:

1. **`SecurityConfig`** ended with `.anyRequest().permitAll()` and no rule covered those endpoints:
   the writes were left **open even without login**.
2. **`ServiceController`** took the `{id}` from the path and sent it straight to the service; `CurrentUser.id()`
   was only used in `create`, never in the write-by-id methods.
3. **`MarketplaceService`** loaded the entity by `id`, mutated it and saved it, never comparing the
   service's `offererId` with the authenticated user.

**Root cause:** the app blindly trusted the request's `{id}` — the *owner check* did not exist.

## What was changed

### 1. `SecurityConfig.java` — require login for writes (defense in depth)

These rules were added before `.anyRequest().permitAll()`:

- `POST /api/v1/services` → `authenticated()`
- `PATCH /api/v1/services/*/soft-delete` → `authenticated()`
- `PATCH /api/v1/services/*` → `authenticated()`
- `DELETE /api/v1/services/*` → `authenticated()`
- `POST /api/v1/services/*/activate` and `.../deactivate` → `authenticated()`

With this, an anonymous request receives **401** at the filter, before touching the business logic.

### 2. `MarketplaceService.java` — the owner check (the real fix)

The write methods now receive `requesterId` + `isAdmin` and validate ownership before mutating:

```java
private void requireOwnership(Service service, Long requesterId, boolean isAdmin) {
    if (isAdmin) {
        return;
    }
    if (requesterId == null || !requesterId.equals(service.getOffererId())) {
        throw new UnauthorizedException("El usuario no es el propietario del servicio");
    }
}
```

It was applied in `update`, `delete`, `softDelete`, `activate` and `deactivate`.
**"actorId + isAdmin"** pattern, the same one already used by `ServiceRequestQueryService.getRequestHistory`.

### 3. `ServiceController.java` — identity from the JWT

All write calls now pass `CurrentUser.id(), CurrentUser.isAdmin()`.
Identity ALWAYS comes from the JWT token, never from the body or the path.

### 4. Admin path preserved (not broken)

The admin can still delete any service (moderation) via `DELETE /api/v1/admin/services/{id}`.
To avoid breaking it with the new owner check, the admin identity is propagated:

- `AdminController.deleteService` → `adminService.deleteService(id, CurrentUser.id(), CurrentUser.isAdmin())`
- `AdminService.deleteService(serviceId, adminId, isAdmin)` → `marketplaceServicePort.delete(...)`
- `AdminServicePort.deleteService` same signature.

### 5. `MarketplaceServiceTest.java` — tests for the fix

The test signatures were updated and new tests were added:

- `updateThrowsWhenNotOwner` / `deleteThrowsWhenNotOwner` / `softDeleteThrowsWhenNotOwner` /
  `activateThrowsWhenNotOwner` / `deactivateThrowsWhenNotOwner` → a non-owner user receives
  `UnauthorizedException` and persistence is **never** touched.
- `deleteAllowsAdmin` → an admin can delete another user's service.

## Modified files (8)

- `backend/.../config/SecurityConfig.java`
- `backend/.../services/application/ports/input/MarketplaceServicePort.java`
- `backend/.../services/application/services/MarketplaceService.java`
- `backend/.../services/infrastructure/adapters/input/ServiceController.java`
- `backend/.../admin/application/ports/input/AdminServicePort.java`
- `backend/.../admin/application/services/AdminService.java`
- `backend/.../admin/infrastructure/adapters/input/AdminController.java`
- `backend/.../test/.../services/application/services/MarketplaceServiceTest.java`

## Verification

```bash
cd backend/serviya
./mvnw test
```

Result: **325 tests, 0 failures, 0 errors** (except `ServiyaApplicationTests.contextLoads`, which
fails due to the environment: it needs MySQL running via `${DB_URL}`/`${DB_USER}`/`${DB_PASSWORD}` — unrelated
to this fix).

## Note on the pattern used

- Non-owner exception: `UnauthorizedException` (→ 401). This is the convention already used by
  `ReportController.assertSelfOrAdmin` and the request commands. Semantically an authenticated
  non-owner would be 403, but the code convention was kept to avoid introducing a new
  error without migrating the rest.
- The 5 write methods changed their signature to `(…, Long requesterId, boolean isAdmin)` following
  the pattern already present in the code (`getRequestHistory(id, CurrentUser.id(), CurrentUser.isAdmin())`).
