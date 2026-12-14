# Fix B5 — No self-action / last-admin guard (admin panel lockout)

**Bug:** B5 (HIGH) — *No self-action/last-admin guard → lockout*  
**Source:** `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` §4 (Bug catalog), *Bug* column; details in §3.1.  
**Branch:** `fix/b5-admin-self-action-guard`.  
**Status:** fixed and verified (compilation green + 25 tests of the `admin` module green).

---

## What the bug was

`AdminService` and `ModerationService` receive the identifier of the administrator executing the action
(`adminId`, always obtained from the JWT via `CurrentUser.id()`), but **they discarded it without using it**. That
allowed:

1. **Self-action:** an admin could ban or delete their **own** account, or remove their **own**
   `ADMIN` role.
2. **Lockout:** if the target was the **only** administrator in the system, the action left the system
   **without any active admin** and with no way to recover it via the API.

Affected endpoints:

- `POST   /api/v1/admin/users/{id}/ban` → `AdminService.banUser(adminId, userId, reason)`
- `DELETE /api/v1/admin/users/{id}` → `AdminService.deleteUser(adminId, userId)`
- `DELETE /api/v1/admin/users/{id}/roles/{role}` → `AdminService.revokeRoleByAdmin(adminId, userId, role)`
  (only when `role == ADMIN`)
- `POST   /api/v1/reports/{id}/actions/ban` → `ModerationService.banUserFromReport(reportId, adminId, reason)`

The scenario is self-inflicted and results in total lockout: `JwtAuthenticationFilter` revalidates
`isActive()` against the DB on **every** request, so the instant the admin bans
or deletes themselves, their own session is cut off; and if they were the only admin, nobody can grant
roles again nor unblock the account.

## Why it happened (root cause)

1. **`AdminService`** — `banUser`, `deleteUser` and `revokeRoleByAdmin` received `adminId` but never
   compared it with `userId` nor checked whether other admins existed. They delegated directly to
   `UserServicePort` / `UserDeletionServicePort` / `UserRoleServicePort`.
2. **`ModerationService`** — `banUserFromReport` resolved the report and banned
   `report.reportedUserId()` without checking that it was not the `adminId` themselves nor that any admin remained.
3. **Invariant not implemented:** there was no guard ensuring "the system always
   keeps at least one active administrator" nor prohibiting destructive actions on the actor's own
   account.

**Root cause:** absence of a self-action / last-admin policy at the application layer. It is not
an HTTP authorization problem (both endpoints already require `hasRole("ADMIN")` in `SecurityConfig`),
but a **business rule** within the `admin` module.

## What was changed

### 1. New `AdminActionGuard` (centralized rule)

`admin/application/services/AdminActionGuard.java` centralizes both invariants, reusing existing
input ports (`UserRoleServicePort`, `UserQueryServicePort`; it does not touch others' persistence):

```java
/** Rejects an admin performing a destructive action on their own account. */
public void requireNotSelf(Long adminId, Long targetUserId) {
    if (adminId != null && adminId.equals(targetUserId)) {
        throw new InvalidStateException(
                "No puedes realizar esta acción sobre tu propia cuenta de administrador");
    }
}

/** Rejects an action that would leave the system without any active administrator. */
public void requireAnotherActiveAdmin(Long targetUserId) {
    if (!userRoleServicePort.hasRole(targetUserId, RoleName.ADMIN.name())) {
        return; // the target is not an admin: it cannot cause a lockout
    }
    boolean anotherActiveAdmin = userRoleServicePort.findUserIdsByRole(RoleName.ADMIN).stream()
            .filter(id -> !id.equals(targetUserId))
            .anyMatch(this::isActiveUser);
    if (!anotherActiveAdmin) {
        throw new InvalidStateException(
                "La acción dejaría al sistema sin ningún administrador activo");
    }
}
```

An "active admin" is considered to be whoever has the `ADMIN` role and is **neither banned nor deleted**
(`User.isActive()`), because a banned/deleted account cannot operate the panel.

### 2. `AdminService` — apply the guards before the action

- `banUser(adminId, userId, reason)`: `requireNotSelf` + `requireAnotherActiveAdmin` before
  `userServicePort.banUser`.
- `deleteUser(adminId, userId)`: `requireNotSelf` + `requireAnotherActiveAdmin` before
  `userDeletionServicePort.deleteUser`.
- `revokeRoleByAdmin(adminId, userId, roleName)`: the guards apply **only if `role == ADMIN`**
  (removing `CLIENT`/`OFFERER` cannot cause lockout).

### 3. `ModerationService` — same guard when banning from a report

`banUserFromReport` applies `requireNotSelf(adminId, report.reportedUserId())` +
`requireAnotherActiveAdmin(report.reportedUserId())` before banning. It covers the case of an admin who bans
themselves while moderating (e.g. reporting themselves and resolving the report).

## Modified / created files (5)

- `backend/serviya/src/main/java/com/parosurvivors/serviya/admin/application/services/AdminActionGuard.java` **(new)**
- `backend/serviya/src/main/java/com/parosurvivors/serviya/admin/application/services/AdminService.java`
- `backend/serviya/src/main/java/com/parosurvivors/serviya/admin/application/services/ModerationService.java`
- `backend/serviya/src/test/java/com/parosurvivors/serviya/admin/application/services/AdminActionGuardTest.java` **(new)**
- `backend/serviya/src/test/java/com/parosurvivors/serviya/admin/application/services/AdminServiceTest.java` **(new)**
- `backend/serviya/src/test/java/com/parosurvivors/serviya/admin/application/services/ModerationServiceTest.java`

## Verification

```bash
cd backend/serviya
sh mvnw -o test -Dtest='AdminActionGuardTest,AdminServiceTest,ModerationServiceTest'
```

Result:

```
Tests run: 25, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Coverage of the new tests:

- **`AdminActionGuardTest` (7):** self-action rejected; action on another allowed; null `adminId` does not
  break; guard skipped if the target is not an admin; allowed if there is another active admin; rejected if the
  target is the only admin; rejected if the other admins are banned/deleted.
- **`AdminServiceTest` (5):** `banUser` and `deleteUser` run the guards **before** the action;
  `banUser` aborts if the guard rejects; `revokeRoleByAdmin("ADMIN")` applies guards; removing a non-admin
  role (`CLIENT`) **does not** apply the admin guards.
- **`ModerationServiceTest` (13):** 2 cases were added verifying that `banUserFromReport` uses
  `adminId` and aborts if the guard rejects (the rest, regression, remains green).

> Note: `ServiyaApplicationTests.contextLoads` fails in this environment due to the lack of MySQL
> (`Unable to determine Dialect without JDBC metadata`); **it is pre-existing and unrelated** to
> this change (verified by running it with the changes in `stash`). The rest of the suite (339 tests)
> passes.

## Note on the pattern

- The guard lives in the **application layer** (business rule), not in `SecurityConfig`: HTTP
  authorization already requires `ROLE_ADMIN`; what was missing was the self-action/lockout policy.
- Input ports from `users` are reused (not another module's persistence), keeping the dependency direction
  of the `admin` module as orchestrator.
- `InvalidStateException` → **HTTP 409** (project convention for business rule violations,
  same as `UserRoleService.acquireRole` when preventing self-assignment of `ADMIN`).
- Pending as future hardening (backlog **M1/M30**): enable `@EnableMethodSecurity` and
  map business rules to **422**, but it is not necessary to close B5.
