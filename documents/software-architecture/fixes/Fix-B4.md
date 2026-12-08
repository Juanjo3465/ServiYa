# Fix B4 — Authenticated IDOR in availability slots (delete/activate/deactivate)

**Bug:** B4 (HIGH) — *Authenticated IDOR in availability slots (delete/activate/deactivate)*  
**Source:** `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` §4 (Bug catalog), *Bug* column; details in §3.1.  
**Branch:** `fix/b4-availability-idor` (created from `origin/main`).  
**Status:** fixed and verified (compilation green + 21 new tests green + full suite without regressions).

---

## What the bug was

Any **authenticated** user (client, another offerer, admin) could delete, activate or deactivate
availability slots **belonging to another offerer** simply by knowing/guessing their `id`, without the system
verifying that the slot belonged to them.

Affected endpoints (RF-072, module 2 — `profiles`):

- `DELETE /api/v1/offerers/me/availability/slots/{id}` — delete slot
- `POST   /api/v1/offerers/me/availability/slots/{id}/activate` — activate slot
- `POST   /api/v1/offerers/me/availability/slots/{id}/deactivate` — deactivate slot

It is an *authenticated*-type **IDOR** (Insecure Direct Object Reference): the app trusts the `{id}`
from the path without checking that the slot belongs to the requester. Unlike B1–B3, it **does** require
login (so it is not anonymous), which is why in the catalog it is severity **HIGH** and not CRITICAL.

## Why it happened (root cause)

1. **`OffererAvailabilityController.java`** — `deleteSlot`, `activateSlot` and `deactivateSlot`
   received only the `{id}` from the path and passed it as-is to the service. `currentUserId()` and
   `CurrentUser.isAdmin()` were **never** used (methods that the *same* controller does use in
   `getSchedule`/`setSchedule`). The caller's identity never reached the application layer.
2. **`OffererAvailabilityServicePort.java`** — the signatures `deleteSlot/activateSlot/deactivateSlot(Long slotId)`
   did not carry the actor's identity: the service had no **way** to check ownership.
3. **`OffererAvailabilityService.java`** — the core of the bug:
   - `deleteSlot` executed `deleteById(slotId)` **blindly** (it did not even load the row → it was
     impossible to know the owner).
   - `activateSlot`/`deactivateSlot` loaded the slot and mutated it **without comparing**
     `slot.getOffererId()` with the requester.
   - The `OffererAvailability` entity **already had** the necessary data (`offererId`); it was simply never
     used to authorize.
4. **`SecurityConfig.java`** — `/api/v1/offerers/me/**` already requires `authenticated()`
   (`.requestMatchers("/api/v1/offerers/me/**").authenticated()`), so **no change was needed
   here**: the deficiency was 100% fine-grained authorization at the application layer.

**Root cause:** absence of an *owner check* in the service and of propagation of the JWT identity from
the controller. It is exactly the IDOR class pattern that the document recommends closing with **M1**
(centralized authorization layer / `OwnershipChecker`).

## What was changed

### 1. `OffererAvailabilityServicePort.java` — identity travels in the signature

```java
void deleteSlot(Long slotId, Long requesterId, boolean isAdmin);
void activateSlot(Long slotId, Long requesterId, boolean isAdmin);
void deactivateSlot(Long slotId, Long requesterId, boolean isAdmin);
```

### 2. `OffererAvailabilityService.java` — owner check

- **`deleteSlot`** now **loads** the slot first, verifies ownership and only then deletes.
- **`activateSlot`/`deactivateSlot`** verify ownership before mutating.
- Helper + lookup helper, following the *"owner OR admin"* pattern already used in
  `AddressService.requireOwnership` (fix B2) and `MarketplaceService.requireOwnership`:

```java
private OffererAvailability requireSlot(Long slotId) {
    return offererAvailabilityPersistencePort.findById(slotId)
            .orElseThrow(() -> new ResourceNotFoundException(
                    "Franja de disponibilidad no encontrada con id: " + slotId));
}

/**
 * The actor must be the owner of the slot, or an admin (IDOR: B4).
 * Same "owner OR admin" pattern as {@code AddressService.requireOwnership}.
 */
private void requireOwnership(OffererAvailability slot, Long requesterId, boolean isAdmin) {
    if (isAdmin) {
        return;
    }
    if (requesterId == null || !requesterId.equals(slot.getOffererId())) {
        throw new UnauthorizedException("El usuario no es el propietario de la franja horaria");
    }
}
```

Non-owner special case → `UnauthorizedException` → **HTTP 401** (project convention, same as
B2/B5). `isAdmin` allows future administrative management without weakening the principle of least
privilege by default.

### 3. `OffererAvailabilityController.java` — identity from the JWT

```java
offererAvailabilityService.deleteSlot(id, currentUserId(), CurrentUser.isAdmin());
offererAvailabilityService.activateSlot(id, currentUserId(), CurrentUser.isAdmin());
offererAvailabilityService.deactivateSlot(id, currentUserId(), CurrentUser.isAdmin());
```

Identity ALWAYS comes from the JWT token (`CurrentUser.id()` / `CurrentUser.isAdmin()`), never from the body
or the path.

### 4. `SecurityConfig.java` — no changes

The endpoints already fell under `/api/v1/offerers/me/**` → `authenticated()`, before
`.anyRequest().permitAll()`. The IDOR was not an authentication problem but an absence of ownership
checking; it is corrected in full at the application layer.

### 5. Positive side effect: consistent not-found

Previously, a non-existent slot in `activate/deactivate` threw `IllegalArgumentException` → **500**. Now
`requireSlot` throws `ResourceNotFoundException` → **404** (consistent with fix B2 and with the guide
**M10** in the document). `deleteSlot` also returns 404 (previously `deleteById` blindly). The frontend is not
affected: these operations were not exposed in `api.js` (§5 of the document).

## Modified / created files (6)

- `backend/serviya/src/main/java/com/parosurvivors/serviya/profiles/application/ports/input/OffererAvailabilityServicePort.java`
- `backend/serviya/src/main/java/com/parosurvivors/serviya/profiles/application/services/OffererAvailabilityService.java`
- `backend/serviya/src/main/java/com/parosurvivors/serviya/profiles/infrastructure/adapters/input/OffererAvailabilityController.java`
- `backend/serviya/src/test/java/com/parosurvivors/serviya/profiles/application/services/OffererAvailabilityServiceTest.java` **(new)**
- `backend/serviya/src/test/java/com/parosurvivors/serviya/profiles/infrastructure/adapters/input/OffererAvailabilityControllerIntegrationTest.java` **(new)**
- `documents/software-architecture/fixes/Fix-B4.md` **(this document)**

## Verification

```bash
cd backend/serviya
./mvnw -o test -Dtest='OffererAvailabilityServiceTest,OffererAvailabilityControllerIntegrationTest'
```

Result (new tests):

```
Tests run: 21, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

- **`OffererAvailabilityServiceTest` (14):** owner can delete/activate/deactivate; non-owner → 401 and
  persistence is **not** invoked; admin can operate on another user's slots; null `requesterId` → 401;
  non-existent slot → 404; the `active` flag is toggled correctly.
- **`OffererAvailabilityControllerIntegrationTest` (7, `@WebMvcTest`):** the controller passes
  `currentUserId()` and `CurrentUser.isAdmin()` from the JWT to the service (the wiring that was the bug); admin
  propagates `isAdmin = true`; a non-owner (simulated by throwing `UnauthorizedException`) actually receives **401**
  over HTTP for all three endpoints.

About the **full suite**: `./mvnw -o test` → **346 tests green, 0 failures**, and a single
pre-existing exception: `ServiyaApplicationTests.contextLoads` fails due to the lack of MySQL in the environment
(`Unable to determine Dialect without JDBC metadata`). It was verified that **it is pre-existing and unrelated to this
change**: running it with the fix changes in `stash`, `main` fails with exactly the same error.
(The identical note already appears in `Fix-B5.md`.)

## Note on the pattern

- **Defense in depth:** `SecurityConfig` requires login for the `/offerers/me/**` area; the ownership
  check (fine-grained) lives in the application layer, just like in B2 (`AddressService`).
- **Convention:** `UnauthorizedException` → 401 for "non-owner"; `ResourceNotFoundException` →
  404 for "does not exist"; same language and Spanish messages as the rest of the module.
- Pending as future hardening (backlog **M1**): enable `@EnableMethodSecurity` +
  centralized `@PreAuthorize`/`OwnershipChecker` to close the entire class of IDOR bugs (B1–B4,
  B14) instead of patching endpoint by endpoint.
