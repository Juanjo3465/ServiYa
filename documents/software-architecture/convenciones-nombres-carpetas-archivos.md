# Folder and file naming conventions

Reference guide for naming folders and files consistently in the project. The project is divided into three parts: **frontend** (JavaScript + React, HTML, CSS), **backend** (Java + Spring) and **documents**. Each part follows the convention of its own language or ecosystem.

> **Golden rule:** within each section, be 100% consistent. Mixing styles *between* the three sections is fine, because each language has its own culture; but never mix styles *within* a single section.

---

## Summary table

| Section | Folders | Files |
|---|---|---|
| **Frontend** | `kebab-case` | `PascalCase` (components) / `camelCase` (JS) / `kebab-case` (CSS, HTML) |
| **Backend (Java)** | lowercase (all together) | `PascalCase` (= class name) |
| **Documents** | `kebab-case` | `kebab-case` |

---

## Style reminder

Before going into each section, these are the naming styles mentioned:

- **camelCase** → first word lowercase, the following ones capitalized: `formatDate`, `userProfile`.
- **PascalCase** → all words capitalized: `FormatDate`, `UserProfile`.
- **snake_case** → all lowercase separated by underscore: `format_date`, `user_profile`.
- **kebab-case** → all lowercase separated by hyphen: `format-date`, `user-profile`.

---

## 1. Frontend (React, JS, HTML, CSS)

### Folders → `kebab-case`

All lowercase and separated by hyphens. It is the safest option because it avoids case-sensitivity problems between operating systems (Windows is case-insensitive, but Linux is not, and that causes hard-to-detect errors in production).

```
src/
  components/
  user-profile/
  shared-hooks/
  auth/
  api-services/
```

### Files → depends on the type

**React components → `PascalCase`**

This is the almost universal convention in React. It lets you tell at a glance which file is a component.

```
UserCard.jsx
LoginForm.jsx
Navbar.jsx
ProductList.jsx
```

**JS hooks, utilities and services → `camelCase`**

Custom hooks always start with `use`.

```
useAuth.js
useFetchData.js
apiClient.js
formatDate.js
validators.js
```

**CSS**

- With **CSS Modules**, make the file match the component: `UserCard.module.css`.
- With **plain CSS**, use `kebab-case`: `user-card.css`, `global-styles.css`.

**HTML → `kebab-case`** in lowercase: `index.html`.

### Full structure example (frontend)

```
src/
  components/
    Navbar.jsx
    Navbar.module.css
  user-profile/
    UserProfile.jsx
    UserProfile.module.css
    userProfileApi.js
  hooks/
    useAuth.js
  utils/
    formatDate.js
    validators.js
  styles/
    global-styles.css
index.html
```

---

## 2. Backend (Java + Spring)

In Java the rules are stricter: they are not just preferences, but official conventions (and in the case of files, a compiler requirement).

### Folders (packages) → lowercase, all together

Package names are **always lowercase**, even when they have several words. **Neither camelCase, snake_case nor hyphens are used.** When there are several words, the recommendation is to stick them all together in lowercase.

```
✅ com.tuempresa.proyecto.userprofile
✅ com.tuempresa.proyecto.ordermanagement

❌ com.tuempresa.proyecto.userProfile    (camelCase, not allowed)
❌ com.tuempresa.proyecto.user_profile   (snake_case, not allowed)
❌ com.tuempresa.proyecto.user-profile   (hyphens are not even valid)
```

Since `userprofile` all together is hard to read, in practice many teams prefer to **keep package names short, single-word**, to avoid the problem. That way the tree stays clean:

```
com.tuempresa.proyecto
  ├── controller
  ├── service
  ├── repository
  ├── model
  ├── dto
  └── config
```

> The underscore (`_`) is only allowed in very specific cases (for example, when a word matches a Java reserved word). In day-to-day work you won't need it; avoid it.

### Files → `PascalCase` (= class name)

The file name must **mandatorily** match the name of the public class it contains. This is not optional: the compiler requires it.

```
UserController.java        → class UserController
UserService.java           → class UserService
UserRepository.java        → interface UserRepository
UserDto.java               → class UserDto
SecurityConfig.java        → class SecurityConfig
```

### Full structure example (backend)

```
src/main/java/com/tuempresa/proyecto/
  controller/
    UserController.java
    OrderController.java
  service/
    UserService.java
    OrderService.java
  repository/
    UserRepository.java
  model/
    User.java
    Order.java
  dto/
    UserDto.java
  config/
    SecurityConfig.java
```

---

## 3. Documents folder

### Folders → `kebab-case`

```
documentos/
  guias/
  api-reference/
  diagramas/
  actas-reunion/
```

### Files → `kebab-case`

All lowercase, with no spaces or capitals. Avoiding spaces and capitals prevents problems when sharing between operating systems and when linking files.

```
setup-guide.md
arquitectura.md
api-reference.md
guia-despliegue.md
```

**Versions or dates:** if you handle dated documents, a prefix in ISO format (`YYYY-MM-DD`) works very well because the files sort themselves chronologically.

```
2026-06-05-acta-reunion.md
2026-06-12-acta-reunion.md
```

### Full structure example (documents)

```
documentos/
  guias/
    setup-guide.md
    guia-despliegue.md
  api-reference/
    endpoints.md
    autenticacion.md
  diagramas/
    arquitectura.md
    flujo-datos.md
  actas-reunion/
    2026-06-05-acta-reunion.md
```

---

## Summary of best practices

1. **Consistency per section:** respect each language's convention and do not break it inside its folder.
2. **Lowercase folders whenever the language allows it:** avoids errors between Windows and Linux.
3. **No spaces in any name:** use hyphens or the appropriate style.
4. **In React, PascalCase = component:** helps read the structure at a glance.
5. **In Java, the file is named the same as the class:** it is mandatory.
6. **Descriptive but concise names:** the name should explain what it contains without becoming endless.
