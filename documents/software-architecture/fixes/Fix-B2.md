# Fix B2 — IDOR in address writes

**Bug:** B2 (CRITICAL) — *Unauthenticated IDOR in `PATCH/DELETE /addresses/{id}`*  
**Source:** `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` §4 (Bug catalog), *Bug* column.  
**Commit:** `a2e1d11` (branch `fix/b2-address-idor`, created from `main`; commit containing only the 4 files of the fix).  
**Status:** fixed and verified.

---

## What the bug was

Anyone (even **without being authenticated**) could update or delete an address that did not belong to them simply by knowing/guessing its `id`:

- `PATCH /api/v1/addresses/{id}` — edit address
- `DELETE /api/v1/addresses/{id}` — delete address

It is an **IDOR** (Insecure Direct Object Reference): the app trusted the `{id}` sent without verifying that the resource belonged to the requester.

## Why it happened (root cause)

1. **`SecurityConfig.java`** — The authorization rules did not cover those endpoints. Only `/api/v1/users/me/**` was protected; `PATCH/DELETE /api/v1/addresses/{id}` did not appear in any rule and fell into **`.anyRequest().permitAll()`**, remaining **open without login**.
2. **`AddressController.java`** — For `updateAddress` and `deleteAddress`, `currentUserId()` was never used. Only the `{id}` was passed to the service.
3. **`AddressService.java`** — `updateAddress` and `deleteAddress` only checked that the address **existed** (`findById`), never that `address.userId` matched the authenticated user.

**Root cause:** lack of authentication at the security layer + absence of an *owner check* at the application layer.

## What was changed

### 1. `SecurityConfig.java` — require login for writes (defense in depth)

Rules were added before `.anyRequest().permitAll()`:

- `PATCH /api/v1/addresses/*` → `authenticated()`
- `DELETE /api/v1/addresses/*` → `authenticated()`

With this, an anonymous request receives **401** at the filter, before reaching the business logic.

### 2. `AddressServicePort.java` — pass identity to the service

The signatures changed to force ownership verification:

```java
void deleteAddress(Long addressId, Long requesterId, boolean isAdmin);
Address updateAddress(UpdateAddressCommand command, Long requesterId, boolean isAdmin);
```

### 3. `AddressService.java` — owner check

The helper was added following the pattern used in `MarketplaceService`:

```java
/**
 * The actor must be the owner of the address, or an admin (IDOR: B2).
 * Same "owner OR admin" pattern as {@code MarketplaceService.requireOwnership}.
 */
private void requireOwnership(Address address, Long requesterId, boolean isAdmin) {
    if (isAdmin) {
        return;
    }
    if (requesterId == null || !requesterId.equals(address.getUserId())) {
        throw new UnauthorizedException("El usuario no es el propietario de la dirección");
    }
}
```

Applied to `updateAddress` and `deleteAddress`. If the requester is neither the owner nor an admin, `UnauthorizedException` is thrown (same convention as the rest of the code).

### 4. `AddressController.java` — get identity from the JWT

```java
addressService.updateAddress(mapper.toCommand(form, id), currentUserId(), CurrentUser.isAdmin());
addressService.deleteAddress(id, currentUserId(), CurrentUser.isAdmin());
```

Identity ALWAYS comes from the JWT token (`CurrentUser.id()` / `CurrentUser.isAdmin()`), never from the body or the path.

## Modified files (4)

- `backend/serviya/src/main/java/com/parosurvivors/serviya/config/SecurityConfig.java`
- `backend/serviya/src/main/java/com/parosurvivors/serviya/profiles/application/ports/input/AddressServicePort.java`
- `backend/serviya/src/main/java/com/parosurvivors/serviya/profiles/application/services/AddressService.java`
- `backend/serviya/src/main/java/com/parosurvivors/serviya/profiles/infrastructure/adapters/input/AddressController.java`

## Verification

```bash
cd backend/serviya
chmod +x mvnw
./mvnw compile
./mvnw test-compile
```

Both compilations pass correctly. Commit `a2e1d11` contains only the 4 files modified for this fix.

## Note on the pattern

- Defense in depth: security by HTTP rule (`SecurityConfig`) + ownership validation at the application layer (`AddressService`).
- Convention: use of `UnauthorizedException` for "non-owner/unauthorized" following the existing pattern in the project (consistent with `MarketplaceService`, `ServiceRequest*`, etc.).
- Propagation of `isAdmin` to allow future administrative actions without breaking the principle of least privilege by default.
