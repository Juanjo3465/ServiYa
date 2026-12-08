# Fix B3 — `POST /categories` unauthenticated (should be admin)

**Bug:** B3 (CRITICAL) — *`POST /categories` unauthenticated (should be admin)*  
**Source:** `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` §4 (Bug catalog), *Bug* column.  
**Commit:** the code fix landed on `main` inside commit `a2e1d11` (fix B2), merged via PR #38.  
**Status:** fixed and verified (compilation green) on `origin/main`.

---

## What the bug was

Anyone, **even without being authenticated**, could create a category in the marketplace simply
by doing:

- `POST /api/v1/categories` — create category

Creating categories is an **admin-only** operation (it defines the marketplace catalog); allowing it
anonymously let anyone pollute/flood the catalog with no control at all.

## Why it happened (root cause)

1. **`SecurityConfig.java`** — The authorization rules did not cover `POST /api/v1/categories`. The
   endpoint did not appear in any explicit rule and fell into **`.anyRequest().permitAll()`**, remaining
   **open without login** (and without role).
2. **`CategoryController.java`** — `create()` had no security annotation or role check;
   it simply delegated to `marketplaceCategory.create(...)`.
3. **No `@EnableMethodSecurity` or `@PreAuthorize`** anywhere in the backend — the URL matchers in
   `SecurityConfig` are the only barrier. Since there was no rule for this endpoint, it was left open.

**Root cause:** lack of an authorization rule at the HTTP security layer. Since it is a global
operation (categories have no "owner"), the correct fix is a **role gate** (`ADMIN`), not an
ownership check.

## What was changed

### 1. `SecurityConfig.java` — require the `ADMIN` role for writes (defense in depth)

This rule was added **before** `.anyRequest().permitAll()`:

```java
// Category write (module 3): ADMIN only. Reads (GET) remain public.
.requestMatchers(HttpMethod.POST, "/api/v1/categories").hasRole("ADMIN")
```

Effect:

- `POST /api/v1/categories` → requires the **ADMIN** role. Anonymous → **401**; authenticated without the role → **403**.
  The request is rejected at the filter, before touching the business logic.
- `GET /api/v1/categories` and `GET /api/v1/categories/{id}` → **remain public** (catalog visibility
  for any visitor), because there is no prior GET rule that captures them and they fall into
  `anyRequest().permitAll()`.

### 2. Rule evaluated in the correct order

`POST /api/v1/categories` does not match any previous rule (auth, swagger, `offerers`,
`users/me`, `admin/**`, `reports`, `services`), so the new rule is the first one to capture it.
Verified: the match falls into `hasRole("ADMIN")` and not into `permitAll()`.

### 3. Compatibility with the JWT authority mapping (verified)

`JwtService.resolve()` builds the authorities as `ROLE_<NAME>` (e.g. `ROLE_ADMIN`), and
`hasRole("ADMIN")` compares against that same form → the gate works with existing tokens without
changes to issuance.

## Modified files (1)

- `backend/serviya/src/main/java/com/parosurvivors/serviya/config/SecurityConfig.java`

## Verification

```bash
cd backend/serviya
sh mvnw compile        # (mvnw lost its execution bit; use sh mvnw or chmod +x mvnw)
```

Result: **BUILD SUCCESS**. Since the fix accidentally traveled inside commit B2 (`a2e1d11`,
PR #38), it is already on `origin/main`; no additional code commit was needed.

## Note on the pattern

- Defense in depth: HTTP rule by role (`SecurityConfig`) as the first barrier. Since it is a
  global catalog operation (no owner), the role gate is the complete fix at this level.
- Optional hardening (backlog M1): enable `@EnableMethodSecurity` and annotate
  `CategoryController.create` with `@PreAuthorize("hasRole('ADMIN')")` so that the gate also lives in
  the application layer; it is not strictly necessary to close B3, but it eliminates the dependency
  on every future rule existing in `SecurityConfig`.
