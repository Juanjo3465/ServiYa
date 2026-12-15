# ServiYa — Estado actual y plan futuro

> **Documento canónico** del estado del sistema y del plan de evolución (incluida la
> migración a microservicios). Centraliza lo que antes estaba disperso en
> `documents/project-structure/*`, la memoria del asistente y notas sueltas.
>
> - **Iniciado:** 2026-10-03 (sesión de diagnóstico, sin tocar código).
> - **Estado del documento:** EN CONSTRUCCIÓN. Backend diagnosticado (9/9 módulos).
>   Pendiente: frontend, auditoría de documentación/memoria, y el plan de migración.
> - **Convención:** severidades `[CRÍTICO] [ALTO] [MEDIO] [BAJO] [INFO]`. Las referencias
>   `archivo:línea` son del commit en curso; verificar antes de actuar.
> - **Relación con otros archivos:** `CLAUDE.md` = guía estable de arranque (se reescribirá
>   apuntando aquí). `NOTAS.txt` = log histórico (se mantiene). Este doc = foto viva + plan.

---

## 0. Cómo leer este documento

1. **§1 Resumen ejecutivo** — lo esencial en una página.
2. **§2 Estado actual** — qué hay y cómo está construido (por módulo).
3. **§3 Hallazgos transversales** — los ejes que cruzan todo el sistema.
4. **§4 Bugs** — catálogo accionable con severidad.
5. **§5 Funcionalidades faltantes**.
6. **§6 Mejoras y replanteamientos propuestos** — backlog de valor (se consolida al final).
7. **§7 Plan de migración a microservicios** — (pendiente del diagnóstico completo).
8. **§8 Decisiones abiertas** y **§9 Registro de sesión**.

---

## 1. Resumen ejecutivo

- **El backend está sustancialmente implementado y es de buena calidad** (dominio rico, hexagonal
  consistente, máquina de estados sólida, métricas event-driven), en contra de lo que afirmaba la
  versión previa de `CLAUDE.md` ("placeholders que lanzan `UnsupportedOperationException`"). Cifras:
  **569 clases Java** de producción + **~34 de test**; 9 módulos de negocio. El **frontend** también
  está construido (~30 páginas, React 19), no es un starter.
- **La arquitectura es un monolito modular** con fronteras hexagonales limpias pero **acoplamiento
  fuerte entre módulos**: llamadas síncronas, a veces a **puertos de persistencia ajenos**, y
  **transacciones que cruzan módulos**. Clúster duro `profiles↔services↔{metrics,feedback}`. Ese
  acoplamiento es el eje (y el principal obstáculo) del plan de microservicios.
- **Riesgo #1 — autorización** (ACTUALIZADO 2026-12-14): los IDOR de escritura de `services`/`addresses`/
  `categories` se **cerraron** (B1–B4/B14, parches por endpoint) y el default de `SecurityConfig` pasó de
  `anyRequest().permitAll()` a **`anyRequest().authenticated()`** con allow-list pública explícita + 
  `@EnableMethodSecurity` (M1, parcial; ver §6). Queda pendiente la **centralización** de la verificación de
  propiedad (OwnershipChecker) para no depender de parches por endpoint — resto de M1.
- **Riesgo #2 — concurrencia** (ACTUALIZADO 2026-11-22): el diagnóstico original (sin `@Version`;
  lost-update en métricas; propuestas duplicables; `@Scheduled` sin lock) fue **resuelto** por los fixes
  `fix/B7/B8/B9/B10` (mergeados en `main` **y** `api-gateway`; veredictos en §4.1). **`@Version` está hoy
  en ~32 entidades** (todas las de dominio mutables). B10 había introducido una regresión CRÍTICA (**B16 /
  §8**: el dominio no cargaba la versión → `update` con `version = null` → 500 en escrituras), **RESUELTA el
  2026-11-22** llevando `version` al dominio (29 agregados) con round-trip en los mappers. **493 tests verdes.**
- **Riesgo #3 — pruebas**: cobertura de **integración casi nula** (1 `@SpringBootTest` de contexto, 1
  controller probado de ~15). **ACTUALIZADO 2026-12-14:** `feedback` y `metrics` **ya NO están en 0**
  (`feedback` 3 tests, `metrics` 2), y el lost-update de `metrics` (§3.2) **ya tiene cobertura** vía
  `EventInboxTest` (reintento optimista, M40). La cobertura global sigue delgada (§3.7).
- **Deuda de documentación**: doc-rot sistémico (docs de diseño y javadocs que describen placeholders
  ya implementados); consolidada y corregida en esta sesión (CLAUDE.md reescrito; este documento es la
  fuente de verdad).
- **Dirección de la nueva fase (requisito de entrega)**: migrar a **microservicios con un API gateway
  que se comunica con todos los servicios**. El plan (§7) es **Strangler Fig** sobre un monolito
  **endurecido primero** (Fase 0: autorización, concurrencia, outbox, sagas, storage externo, pruebas),
  decomposición de **grano grueso** (el clúster `catalog`=`profiles`+`services` va como una unidad) y
  extracción de hoja a núcleo (`notifications`→`metrics`→…). La Fase 0 no es opcional ni "en vez de": es
  lo que evita terminar en un **monolito distribuido**.
- **Prioridades inmediatas recomendadas** (todas dentro de la Fase 0, valen migre o no): cerrar la clase
  de IDOR (M1), bloqueo optimista + contadores atómicos (M2), estrategia de pruebas como red de
  seguridad (M24), y los route guards del frontend (M16/F1).

---

## 2. Estado actual del sistema

### 2.1 Visión general

- **Monorepo** con tres piezas (`docker-compose.yml`): `backend/serviya` (Spring Boot 3.5.5,
  Java 21), `frontend/serviya` (React 19 + Vite, sin TS), `mysql/` (bootstrap SQL).
- **Puertos**: backend `8080`, frontend dev `5173` / prod (Nginx) `8081`, MySQL `3307→3306`.
- **Base de datos**: MySQL 8.4. Esquema por `mysql/create_database.sql` (solo en volumen limpio)
  **+** `ddl-auto: update` (Hibernate reconcilia en arranque). **Dos mecanismos de esquema**
  conviviendo.

### 2.2 Backend — configuración y capas transversales

**Stack confirmado** (`pom.xml`): Spring Boot 3.5.5, Spring Security, Data JPA, Validation, Web;
MySQL connector; JWT (jjwt 0.12.6); MapStruct 1.5.5 + Lombok (processor order configurado);
springdoc OpenAPI 2.8.9; java-dotenv; **Bucket4j** (rate limiting); devtools.

- **[INFO] CLAUDE.md desactualizado: Flyway NO está en el `pom.xml`.** CLAUDE.md afirma "Flyway
  está en el classpath"; es falso. No hay migraciones.
- **`application.yaml`**: `ddl-auto: update`; `show-sql`/logging web en `DEBUG`;
  `include-stacktrace: always` e `include-message: always`; paginación tope `max-page-size: 20`.
  Incluye config de word-filter (RNF-006), email (Brevo), password-reset (TTL + cron de limpieza),
  rate-limit, y `app.upload.dir`.
- **`shared/`** es ya un kernel transversal: `events/` (publisher + 8 eventos de dominio +
  `TagRef`), `security/` (`CurrentUser`, `PiiAttributeConverter`), `exceptions/` + 2 handlers
  globales (`GlobalExceptionHandler`, `RestAccessErrorHandler`), `textfilter/`, `StatisticsController`.
- **`SecurityConfig`**: JWT stateless, CORS, filtros (JWT + rate limiting en `/auth/**`).
  Autorización **solo por URL-matchers**, terminando en **`.anyRequest().permitAll()`**.
- **Seguridad transversal**:
  - **JWT HS256** (subject=userId, claim `roles`), secreto derivado por SHA-256.
  - **`JwtAuthenticationFilter` consulta la BD en CADA request autenticado** (`userReadPort.findById`
    para revalidar `isActive()`) → corta bans al instante pero cuesta una query por petición y acopla
    la auth de todo el sistema a la tabla `users`.
  - **PII AES-256-GCM** (`PiiAttributeConverter`) con IV aleatorio.

### 2.3 Backend — estado por módulo

> Orden del grafo de dependencias (de núcleo a orquestador). Para cada módulo: estado, lo bueno,
> y lo que va al catálogo de bugs/mejoras (§3–§6).

#### Módulo 1 — `users` (89 archivos)
- **Estado: implementado y maduro.** Auth (login/registro), recuperación de contraseña RF-003
  (token SHA-256, rate limiting Bucket4j, scheduler de limpieza), roles, consent, borrado orquestado.
- **Lo bueno**: dominio rico (`User`, `Role`, `PasswordResetToken`, `Consent`), orquestación segura
  (mensajes genéricos anti-enumeración, envío de correo diferido).
- **Hallazgos**: el `0L` placeholder de `currentUserId()` **ya no existe** (CLAUDE.md/memoria
  desactualizados); javadoc "placeholder" obsoleto en `UserService`/`RoleService` (tienen lógica real);
  acoplamiento directo a `profiles`, `services`, `requests`, `notifications` (ver §3.3).

#### Módulo 2 — `profiles` (76 archivos)
- **Estado: implementado**, con 2 placeholders reales y deuda de limpieza.
- **Hallazgos**: 🔴 **2 IDOR** (direcciones y slots de disponibilidad, §4); placeholders
  `AddressService.verifyAddress`/`getCoordinates` (geocodificación, el endpoint `/addresses/verify`
  devuelve 500); fotos en **disco local** (no apto microservicios); casi-ciclo `profiles↔services`
  resuelto partiendo en 2 beans; duplicidad de creación de perfil de oferente (llamada directa +
  evento); logging de depuración en `setSchedule`; `@Valid` desactivado en slots; excepciones
  inconsistentes (`IllegalArgumentException`→500).

#### Módulo 3 — `services` (57 archivos)
- **Estado: implementado** (CRUD, búsqueda por `Specification`, categorías, disponibilidad, fotos,
  detalle compuesto). Es el "template" hexagonal.
- **Hallazgos**: 🔴🔴 **IDOR masivo y sin autenticar** en todas las escrituras
  (`PATCH/DELETE /services/{id}`, activate/deactivate/soft-delete, `POST /categories`) — ver §3.1/§4;
  🔴 **el dominio importa dominio de otros módulos** (`ServiceDetail`→metrics/profiles,
  `FeedbackUser`→feedback/profiles); `MarketplaceService` es un hub (feedback+metrics+profiles);
  N+1 y doble lectura de métricas en `getDetailById`; fotos en disco local.

#### Módulo 4 — `requests` (56 archivos)
- **Estado: el más maduro.** Máquina de estados (8 estados, transiciones idempotentes, patrón
  Prototype para reprogramar), split CQRS (command/query/maintenance/proposals), eventos para
  métricas, **control de propiedad correcto** (`requireOwnership`/`requireParticipant`).
- **Hallazgos**: 🔴 propuestas PENDING duplicadas por carrera (sin índice único/lock); 🔴 sin
  `@Version` (lost-update en transiciones); 🔴 `@Scheduled` (4 tareas) **sin lock distribuido**
  (doble ejecución al escalar); acoplamiento profundo: lee **puertos de persistencia** de `services`
  y `profiles` (lee sus tablas conceptualmente); javadoc "reads placeholder" obsoleto.

#### Módulo 5 — `feedback` (62 archivos)
- **Estado: implementado y simétrico** (ServiceFeedback / ClientFeedback, rating+reseña+tags
  unificados, catálogo de tags por sentimiento).
- **Hallazgos**: 🗑️ **código muerto confirmado**: `FeedbackFlow` + `FeedbackFlowPort` (nadie los
  usa); doc-rot en los `*TagCatalogService`; N+1 + escaneo completo de catálogo por ítem en lecturas
  de lista; eventos **autocontenidos** hacia métricas (buen diseño).

#### Módulo 6 — `metrics` (67 archivos)
- **Estado: implementado, muy simétrico.** Lado de escritura = **puro consumidor de eventos**
  (8 `@TransactionalEventListener` AFTER_COMMIT); nadie lo llama para escribir.
- **Hallazgos**: 🔴 **lost-update confirmado** (read-modify-write sin `@Version` ni SQL atómico;
  `REQUIRES_NEW` agrava la carrera; `registerRating` recalcula media → especialmente frágil);
  🔴 fiabilidad: eventos AFTER_COMMIT **sin outbox/reintento/reconciliación** ni idempotencia
  (al migrar a broker con entrega ≥1, duplicaría contadores); el lado de **lectura NO es
  event-driven** (importa `requests` y `feedback`). Mitigación elegante: fila de métricas creada
  BEFORE_COMMIT al asignar rol.

#### Módulo 7 — `notifications` (40 archivos) → **EXTRAÍDO a `notifications-service` (2026-10-12)**
> **Actualización 2026-10-12:** el módulo ya no vive en el monolito. Es el microservicio
> `backend/notifications-service` (BD propia, consumidor RabbitMQ, bandeja REST tras el API gateway); en el
> monolito queda solo el cliente (`NotificationServicePort` + outbox). Detalle, contrato y operación en
> `documents/microservicios/notifications-service.md`. Lo de abajo describe el estado PREVIO a la extracción.
- **Estado: el mejor en fiabilidad.** INTERNAL en línea; EMAIL diferido (AFTER_COMMIT +
  REQUIRES_NEW); **reintentos con tope** y salto inteligente de tipos inservibles sin
  `protectedData`. Integra con **Brevo** (única llamada externa), adaptador que **nunca lanza**,
  `@ConditionalOnProperty`.
- **Hallazgos**: 🟠 IDOR leve en `markAsRead` (sin dueño + permitAll); `@Scheduled` de reintento sin
  lock distribuido; **`notify()` es el servicio más dependido** (lo llaman users/requests/feedback);
  depende de `users` para el correo del destinatario.

#### Módulo 8 — `reports` (68 archivos)
- **Estado: implementado y verificado.** Reporte polimórfico (base + 3 subtipos), `ReportActionType`
  como enum con comportamiento, trazabilidad de acciones, detalle resiliente a objetivos revertidos.
- **Hallazgos**: 🟠 `getReports` **carga tabla completa** y pagina en memoria (no escala); N+1 de
  nombres; **read-hub**: depende de los puertos de entrada de 5 módulos (profiles/requests/feedback/
  notifications/users). Separación correcta: transiciona estado + traza; los efectos de moderación
  viven en `admin`.

#### Módulo 9 — `admin` (24 archivos)
- **Estado: orquestador puro** (sin entidades ni persistencia). Gestión de usuarios/roles +
  `ModerationService`. Es el **ápice del grafo** (importa de los 8 módulos).
- **Hallazgos**: 🔴 **sin guard de auto-acción ni de "último admin"** (auto-ban/auto-delete →
  lockout si es el único admin); 🟠 `searchFeedback` carga todo con `Integer.MAX_VALUE` y pagina en
  memoria; 🔴 **violaciones de capa** (importa `infrastructure` de requests/metrics/users y puertos
  de **persistencia** de feedback); 🔴 **transacciones cross-módulo** (ban+resolve+notify;
  revoke+cascada) = bloqueante para microservicios. Conceptualmente es un **BFF/orquestador**.

### 2.4 Frontend

**Stack** (`package.json`): React 19 + Vite 8, **JSX sin TypeScript**, `react-router-dom` 7,
`react-hook-form`, `leaflet`/`react-leaflet`. **Sin axios** (fetch nativo), **sin librería de estado
global** (no Redux/Zustand/Context), **sin librería de UI** (CSS plano: `globals.css` + un `.css` por
componente). Cifras: **59 `.jsx`, 16 `.js`, 35 `.css`**; ~30 páginas.

**Estructura (espejo del backend)**: `src/modules/<capability>/{pages,components}` + `src/shared/`
(componentes, `hooks/`, `api.js`, `navConfig.js`, `index.js`) + `src/app/` (routing). Cada componente
en su carpeta con `.jsx`+`.css`; barrels `index.js` por módulo.

**Wiring**: `index.html` → `main.jsx` (monta `<RouterProvider>`, importa `globals.css`) →
`app/routes.jsx` (tabla URL→página con `createBrowserRouter`). `app/App.jsx` es un **pass-through**
(`return children`) — no hay layout/provider/contexto global a nivel de router.

**Capa de API (`shared/api.js`, 438 líneas)**: helper `request()` (headers JSON, `Authorization:
Bearer` cuando `auth:true`, lanza `Error` con el mensaje del backend en no-2xx); JWT en `localStorage`
(`serviya_token`), decodificado client-side con `atob` solo para UI (`isAuthenticated` = chequeo de
`exp` local, `rolesFromToken`, `userIdFromToken`); objetos por dominio (`authApi`, `profileApi`,
`serviceApi`, `requestApi`, `proposalApi`, `adminApi`, `reportApi`, `metricsApi`, `notificationApi`,
`feedbackApi`, `moderationApi`, …) ~1:1 con el backend. `API_BASE = VITE_API_URL ?? localhost:8080`.

**Estado real**: UI sustancialmente construida (~30 páginas, no es starter). Dashboards cliente/
oferente/admin cableados a API. Ver §3.6 para lo arquitectónico y §4/§5 para bugs/faltantes.

### 2.4.1 Consolidación de `estado-frontend-pendientes.md` (julio 2026)

> Ese archivo (no versionado, backlog personal de julio) queda **absorbido aquí** y debe borrarse.
> **Ya resuelto** en aquellas sesiones (no re-abrir): logout limpia token; iconos de categoría;
> avatares con iniciales + fallback (`Avatar`/`ServiceImage`); detalle de solicitud `/requests/:id`;
> endpoints booleanos de feedback-exists; AdminDashboard cableado a datos reales; detalle de usuario
> admin con métricas; crear usuario por admin; `OffererReschedulesPage`/`OffererRequestsPage`/
> `OffererServiceDetailPage`; recuperación de contraseña (`/recover` + `/reset-password`);
> "Mis reportes"; detalle de reporte admin; sidebar responsive (drawer); varios fixes de payloads.
> Lo que **sigue abierto** se traslada a §3.6 (arquitectura), §4 (bugs) y §5 (faltantes).

### 2.5 Base de datos / Docker / infra — _(ampliar)_
- Esquema en `mysql/create_database.sql` + seeds (`0x_*.sql`). `ddl-auto: update` convive.
- `docker-compose.yml` (prod-like) + `docker-compose.dev.yml` (hot-reload, volúmenes). Secretos por
  `.env`/`.env.example`.

---

## 3. Hallazgos transversales

### 3.1 Seguridad

- ~~**[CRÍTICO] Autorización = solo URL-matchers + `anyRequest().permitAll()`; cero `@PreAuthorize`.**~~
  **MITIGADO (2026-12-14, M1 parcial):** el default es ahora `anyRequest().authenticated()` (todo endpoint
  no declarado público nace cerrado) y `@EnableMethodSecurity` está activo. Los IDOR concretos (B1–B4/B14)
  ya se habían cerrado con `requireOwnership` por endpoint. Lo que FALTA es centralizar esa verificación de
  propiedad (OwnershipChecker) en vez de parches endpoint-a-endpoint — resto de M1 (§6).
- **[CRÍTICO] IDOR sin autenticar** (caen en `permitAll` y el servicio no verifica dueño):
  - `PATCH /api/v1/services/{id}`, `DELETE /api/v1/services/{id}` (hard delete),
    `POST /api/v1/services/{id}/activate|deactivate`, `PATCH /api/v1/services/{id}/soft-delete`.
  - `PATCH /api/v1/addresses/{id}`, `DELETE /api/v1/addresses/{id}`.
  - `POST /api/v1/categories` (debería ser solo-admin).
- **[ALTO] IDOR autenticado**: `DELETE|POST /api/v1/offerers/me/availability/slots/{id}`
  (delete/activate/deactivate) no verifican que el slot sea del oferente autenticado.
- **[BAJO] IDOR leve**: `POST /api/v1/notifications/{id}/read` (sin dueño + permitAll).
- **[ALTO] Secretos con defaults inseguros embebidos**: `JWT_SECRET` y `ENCRYPTION_KEY` tienen valor
  por defecto en el código; si falta la variable, la app arranca con claves públicas conocidas
  (firma JWT falsificable, PII descifrable).
- **[ALTO] Sin guard de auto-acción / último-admin** (`AdminService`/`ModerationService` reciben
  `adminId` pero no lo usan) → auto-ban/auto-delete → lockout si es el único admin.
- **[MEDIO] `include-stacktrace: always` + `include-message: always`** → fuga de stacktraces al
  cliente. Config de dev que no debe ir a prod.
- **[MEDIO] Roles del JWT no se revalidan por request** → revocar un rol no surte efecto hasta que
  expira el token (solo ban/delete cortan al instante).
- **[BAJO] `PiiAttributeConverter`**: fallback silencioso que devuelve bytes crudos ante fallo de
  descifrado (enmascara clave equivocada/corrupción); columnas cifradas **no consultables por valor**
  (IV aleatorio).
- **[BAJO] CORS hardcodeado** con IP personal y URL de ngrok concreta (no configurable por entorno).

### 3.2 Concurrencia y consistencia

> **ACTUALIZADO 2026-11-22:** los cuatro primeros hallazgos (diagnóstico original) se **resolvieron** con
> `fix/B7/B8/B9/B10` (mergeados en `main` y `api-gateway`; §4.1). Se conservan tachados abajo con su estado
> real. El único derivado abierto es la **regresión de `@Version`** que B10 introdujo (**B16 / §8**).

- ~~**[ALTO] Sin `@Version` en NINGUNA entidad.**~~ **RESUELTO (B10)**: `@Version` en ~32 entidades de
  dominio (faltan solo outbox/auditoría, donde es innecesario). La regresión derivada **B16/§8**
  (`save(toEntity)` con `version=null` → 500 en los `update`) quedó **RESUELTA el 2026-11-22**.
- ~~**[ALTO] Métricas con read-modify-write no atómico.**~~ **RESUELTO parcial (B7)**: `@Version` evita la
  corrupción silenciosa (lanza `OptimisticLockException`); falta *retry*/contador atómico SQL → **M2/M40**.
- ~~**[ALTO] Propuestas de reprogramación PENDING duplicadas por carrera.**~~ **RESUELTO (B8)**: índice
  único parcial (columna generada `VIRTUAL`) + `@Version` + retry ante `DataIntegrityViolationException`.
- ~~**[ALTO] `@Scheduled` sin lock distribuido.**~~ **RESUELTO (B9)**: lock propio sobre `redis-coord`
  (ShedLock descartado, D-04; §6.6). Ya no bloquea el escalado horizontal.
- ~~**[MEDIO] Eventos in-process sin outbox/idempotencia** → al pasar a broker, riesgo de doble
  procesamiento (métricas infladas).~~ **RESUELTO (2026-12-13): inbox de idempotencia.** Tabla
  `processed_events` con `UNIQUE(consumer, event_id)` + componente `EventInbox.runOnce(consumer, eventId,
  acción)` (`REQUIRES_NEW`) que envuelve los 9 listeners AFTER_COMMIT de `metrics`; los servicios de
  métricas pasaron de `REQUIRES_NEW` a `REQUIRED` para unirse a esa transacción (registro en el inbox +
  escritura de métrica, atómicos). Cada evento de dominio lleva ahora `eventId` (UUID, `DomainEventIds`).
  El listener de `RoleAssigned` no se tocó: su `initializeMetrics` ya es idempotente (find-or-create).
  Deja los contadores seguros ante entrega at-least-once cuando estos eventos se muevan al broker.

### 3.3 Acoplamiento y cohesión (grafo de dependencias)

**Clúster duro (bidireccional):** `profiles ↔ services ↔ {metrics, feedback}`.
- `services.MarketplaceService` → feedback + metrics + profiles.
- `profiles.OffererPublicProfileService` → services + metrics (casi-ciclo resuelto partiendo beans).
- `ServiceDetail`/`FeedbackUser` (dominio de `services`) importan dominio de metrics/profiles/feedback.

**Acoplamiento a puertos de SALIDA/persistencia ajenos** (más profundo que por puerto de entrada;
equivale a leer las tablas de otro módulo):
- `requests` → `services` (ServicePersistencePort, ServiceAvailabilityPersistencePort,
  CategoryPersistencePort) + `profiles` (UserProfilePersistencePort, AddressPersistencePort).
- `admin` → `feedback` (ServiceFeedbackPersistencePort, ClientFeedbackPersistencePort).

**Servicios transversales muy dependidos:** `notifications.notify()` (users/requests/feedback/...),
`users` (auth en cada request), `metrics` (lecturas síncronas de profiles/services/admin).

**Violaciones de la regla de dependencia** (la propia que CLAUDE.md declara):
- `admin` importa `infrastructure` (web mappers/DTOs) de `requests`, `metrics`, `users`.

**Transacciones que cruzan módulos** (bloqueante #1 para microservicios): `ModerationService.ban…`,
`AdminService.revokeRoleByAdmin`, `UserDeletionService.deleteUser`, `UserCreationService` —
escrituras multi-módulo en una sola `@Transactional` (válido con una BD, no con BDs separadas).

**Jerarquía para extracción** (de más fácil a más difícil de separar):
`notifications` / `metrics` (hojas/consumidores) → `feedback` → `requests` →
`profiles`+`services` (clúster, juntos) → `reports` → `admin` (último, es el orquestador).

### 3.4 Rendimiento / escalabilidad

- **[MEDIO] N+1 recurrente**: nombres de oferente (`ServiceController.search`), reseñas por autor
  (`getDetailById`), tags por feedback (`feedback`), nombres en reportes.
- **[MEDIO] Doble lectura de métricas** del oferente en `getDetailById`.
- **[MEDIO] Listados que cargan tablas completas y paginan en memoria**: `reports.getReports`,
  `admin.searchFeedback` (`Integer.MAX_VALUE`).
- **[MEDIO] Catálogo de tags escaneado completo por ítem** en lecturas de feedback.
- **[MEDIO] Query a BD por request autenticado** (revalidación `isActive()` en el filtro JWT).
- ~~**[BAJO] Rate limiting en memoria** (Bucket4j local) → no compartido entre instancias.~~ **RESUELTO (rama `redis`, Fase 3, 2026-10-11):** `RateLimiter` distribuido sobre `redis-coord` (Lua); Bucket4j eliminado. Ver §6.6.

### 3.5 Calidad / deuda / doc-rot / código muerto

- **[MEDIO] Doc-rot sistémico**: CLAUDE.md describe el backend como placeholders (falso);
  javadocs "placeholder/sin lógica aún" sobre clases ya implementadas (`UserService`, `RoleService`,
  `AddressService`, `*TagCatalogService`, `RescheduleProposalService` "reads placeholder");
  CLAUDE.md afirma `@PreAuthorize` y `0L` que no existen, y Flyway que no está.
- **[BAJO] Código muerto**: `FeedbackFlow`, `FeedbackFlowPort` (y revisar `FeedbackParts`).
- ~~**[BAJO] Almacenamiento en disco local** de fotos (profiles + services) → estado no compartible.~~
  **RESUELTO (M5, 2026-12-14):** `FileStoragePort` + adaptador S3/MinIO (opt-in `STORAGE_TYPE=s3`), smoke en vivo verde.
- **[BAJO] Limpieza**: imports duplicados/muertos (`MarketplaceService`, `ServiceController`,
  `AddressService`), logging de depuración (`OffererAvailabilityService`), `@Valid` comentado,
  excepciones `IllegalArgumentException` donde corresponde 422/404.
- **[INFO] `UnauthorizedException` → 401** (el handler global mapea ownership a 401, no 403;
  contra lo que dice CLAUDE.md — documentar la decisión real).

### 3.6 Frontend — arquitectura y transversales

- **[ALTO] Sin route guards.** `routes.jsx` monta cada ruta como `page(<Componente/>)` sin protección.
  Verificado: **no existe `ProtectedRoute`, ni `useContext`, ni `loader` en todo `src`**. Cualquier URL
  (`/admin/*`, `/offerer/*`, `/dashboard`) se renderiza sin sesión ni rol; el backend rechaza las
  llamadas (401) pero la UI ya se pintó → errores de carga. Las piezas existen (`isAuthenticated`,
  `rolesFromToken`, `homePathForRoles`) pero el router no las usa. **Bug de frontend #1.**
  (Nota: con los IDOR de §3.1, para las escrituras de `services`/`addresses` el backend tampoco frena.)
- **[MEDIO] Sin interceptor de 401 en `request()`.** Un token expirado/ inválido produce un `Error`
  genérico por llamada; no hay `clearToken()` + redirección a `/login` centralizados → el usuario queda
  atascado con errores sueltos.
- **[MEDIO] Sin estado/sesión global.** No hay Context/Store: **9 páginas hacen `getMyProfile()` por su
  cuenta** y recalculan el rol → fetch repetido, avatar/nav pasados por props en cada página.
  `DashboardLayout` **recibe `nav`/`avatar` por prop** (no los deriva del rol) y hace polling de
  notificaciones cada 30 s con `setInterval` por instancia de layout.
- **[BAJO] Sin error boundaries / `errorElement`.** Un error de render deja la app en blanco (sin UI de
  error por ruta). `App.jsx` es un pass-through, no envuelve nada.
- **[BAJO] N+1 de nombres en el cliente**: `userApi.getDisplayName` se llama por fila (resuelve
  `/offerers/{id}/summary` uno a uno) en listados (reportes, servicios) → espejo del N+1 del backend.
- **[INFO] Autenticación client-side por `exp`**: `isAuthenticated` solo compara `exp` local; no detecta
  revocación (consistente con la limitación del backend, §3.1/B15).
- **[INFO] Duplicación de utilidades**: `timeAgo`/`TYPE_META` reimplementados en varias páginas
  (pendiente mover a `shared/`); paginación de notificaciones por botón-por-página (no escala).

### 3.7 Testing / cobertura de pruebas

- **[ALTO · DEUDA] Cobertura insuficiente y casi nula de integración.** ~34 clases de test frente a
  **569 de producción**, **predominantemente unitarias con mocks** (24 `@ExtendWith(MockitoExtension)`,
  117 `@Mock`). La integración está **prácticamente ausente**: **1 solo `@SpringBootTest`** (solo carga
  de contexto, `ServiyaApplicationTests`) y **1 solo `@WebMvcTest`** (`AccountControllerIntegrationTest`);
  un único archivo usa `MockMvc` → **solo 1 de ~15 controllers probado**.
- **[ALTO → PARCIAL] Cobertura creciente en `feedback` y `metrics`.** **ACTUALIZADO 2026-12-14:** ya NO es
  "0 tests" (`feedback` 3: `FeedbackApiFacadeTest`, `ClientFeedbackServiceTest`, `ServiceFeedbackServiceTest`;
  `metrics` 2: `MetricsApiFacadeTest`, `ClientMetricsServiceTest`). El lost-update de `metrics` (§3.2) **ya
  tiene cobertura**: `EventInboxTest` verifica el reintento ante `OptimisticLockingFailureException` (M40).
  Falta aún profundizar los otros 5 servicios de métricas y los adaptadores de persistencia (0 `@DataJpaTest`).
- **Sin tests de persistencia reales** (0 `@DataJpaTest`; los "adapter tests" mockean el repositorio)
  → nada valida mappers/queries contra una BD real.
- **Tests de autorización/endpoint** (ACTUALIZADO 2026-12-14): existe `SecurityAuthorizationTest`
  (@SpringBootTest+MockMvc+spring-security-test) que fija el default `authenticated()` y la allow-list
  pública (fallaría si se volviera a `permitAll()` por defecto o se abriera un endpoint sensible). Falta
  aún cubrir la verificación de PROPIEDAD por servicio (owner-vs-otro) con tokens de distinto userId.
- **Sin tests de concurrencia** → ~~B7 (lost-update)~~ cubierto por `EventInboxTest` (2026-12-14); B8
  (propuestas duplicadas) aún no se reproduce.
- **Sin tooling de cobertura** (no jacoco) ni fase de integración separada (no failsafe) en `pom.xml`.
- **Reparto por módulo**: users 8, services 9, requests 6, reports 3, profiles 2, notifications 2,
  shared 2, admin 1, **feedback 3, metrics 2** (ACTUALIZADO 2026-12-14; antes 0 y 0; + `EventInboxTest` en shared/events). (requests y services son los mejor cubiertos; el resto,
  parcial o nulo.)

---

## 4. Catálogo de bugs (accionable)

> **✅ ESTADO (2026-10-12): B1–B15 y F1–F5 RESUELTOS** e integrados en la rama `redis` (merge desde
> `main`). Auditados **uno por uno** (código real verificado en el árbol mergeado, no solo los docs de
> `documents/fixes/`) + smoke test e2e. Veredicto por fix y salvedades en **§4.1**. La tabla se conserva
> como referencia histórica del problema original.
>
> **⚠️ ACTUALIZADO 2026-11-22:** las 14 ramas `fix/*` están mergeadas en `main` **y** `api-gateway`
> (verificado por `merge-base`). **B16** (abajo), la **regresión de `@Version`** que el fix B10 introdujo,
> se detectó y **RESOLVIÓ el 2026-11-22** (ver §8). **B1–B16 cerrados.**
|---|-----|--------|-----|-------|
| B1 | CRÍTICO | services | Escrituras IDOR sin autenticar (update/delete/activate/deactivate/soft-delete) | `ServiceController` + `SecurityConfig` + `MarketplaceService` (sin check de dueño) |
| B2 | CRÍTICO | profiles | IDOR sin autenticar en `PATCH/DELETE /addresses/{id}` | `AddressController` + `SecurityConfig` |
| B3 | CRÍTICO | services | `POST /categories` sin autenticar (debe ser admin) | `CategoryController` + `SecurityConfig` |
| B4 | ALTO | profiles | IDOR autenticado en slots de disponibilidad (delete/activate/deactivate) | `OffererAvailabilityService` (sin check de dueño) |
| B5 | ALTO | admin | Sin guard auto-acción/último-admin → lockout | `AdminService`, `ModerationService` |
| B6 | ALTO | config | Secretos con defaults inseguros embebidos (JWT/PII) | `JwtService`, `PiiAttributeConverter` |
| B7 | ALTO | metrics | Lost-update por read-modify-write sin `@Version`/SQL atómico | `OffererMetricsService` et al. |
| B8 | ALTO | requests | Propuestas PENDING duplicadas por carrera | `RescheduleProposalService.createProposal` |
| B9 | ALTO | requests/notifications | `@Scheduled` sin lock distribuido (doble ejecución al escalar) | `RequestMaintenanceScheduler`, `NotificationRetryScheduler` |
| B10 | MEDIO | global | Sin `@Version` en ninguna entidad (consistencia) | todas las entidades |
| B11 | MEDIO | config | Stacktraces/mensajes expuestos al cliente | `application.yaml` |
| B12 | MEDIO | profiles | `/addresses/verify` devuelve 500 (placeholder) | `AddressService.verifyAddress/getCoordinates` |
| B13 | MEDIO | reports/admin | Listados cargan tabla completa y paginan en memoria | `ReportService.getReports`, `AdminService.searchFeedback` |
| B14 | BAJO | notifications | IDOR leve en `markAsRead` | `NotificationController` |
| B15 | BAJO | security | Roles del JWT no se revalidan por request | `JwtAuthenticationFilter` |
| **B16** | **CRÍTICO (RESUELTO 2026-11-22)** | global | **Regresión de B10:** `update` hacía `save(toEntity(dominio))` con `version=null` → 500 "detached entity … uninitialized version". **Fix (opción a):** `version` llevado al dominio (29 agregados) + round-trip en mappers; `CategoryPersistenceAdapter` (manual) copia `version`. 493 tests verdes + 2 de regresión | Dominios `*` + `*PersistenceMapper` (auto-map) + `CategoryPersistenceAdapter`. Ver §8 |

**Frontend:**

| # | Sev | Área | Bug | Dónde |
|---|-----|------|-----|-------|
| F1 | ALTO | routing | Sin route guards: toda ruta protegida se renderiza sin sesión/rol | `app/routes.jsx` |
| F2 | MEDIO | api | Sin interceptor de 401 (no hay logout+redirect centralizado) | `shared/api.js` `request()` |
| F3 | MEDIO | admin | `AdminServicesPage`: filtro de categoría por input numérico (no dropdown); IDs crudos en vez de nombres (`AdminFeedbackPage`/`AdminServicesPage`) | páginas admin |
| F4 | BAJO | requests | `RequestServicePage` (wizard de 4 pasos para contratar un servicio; `/request-service/:serviceId`, guard `['CLIENT']`): **ACTUALIZADO 2026-11-23**, ya NO es maqueta (hace `createRequest` + carga servicio/disponibilidad/direcciones), pero **sigue SIN enlazar** desde la UI (ningún `navigate` la alcanza) **y con payload ROTO** (manda `scheduledAt`; `CreateServiceRequestForm` espera `scheduledDate` `@NotNull` → 400). **Redundante**: `ServiceDetailPage` ya crea la solicitud inline y **correctamente** (`scheduledDate`). **RESUELTO 2026-11-23: BORRADA** (página + ruta + export del barrel + import en `routes.jsx`); la función la cubre `ServiceDetailPage`. Build verde; 3 `no-unused-vars` menos | ~~`RequestServicePage`~~ (eliminado) |
| F5 | BAJO | ux | Sin error boundaries / `errorElement` → error de render = app en blanco | `app/routes.jsx`, `App.jsx` |

> Nota: F1 agrava los IDOR del backend (§3.1) solo en lectura de UI; las escrituras IDOR son del
> backend (B1–B4). Los bugs de concurrencia/seguridad que la doc de julio listaba como "frontend"
> (self-admin, carrera de propuestas, revocación de rol) son en realidad del backend → B5, B8, B15.

---

### 4.1 — Resolución y auditoría (merge `main` → `redis`, 2026-10-12)

Cada fix verificado contra el **código mergeado** (no solo su `Fix-*.md`) y contra los estándares del
proyecto (hexagonal; `UnauthorizedException`→401; gate de rol en endpoint + autorización fina en servicio
[[role-security-split-convention]]; DTOs record; `created_at` manual). Resultado: **todos arreglan su bug y
están alineados**; salvedades menores anotadas (no bloquean).

| Fix | ¿Arregla el bug? | Alineación / salvedades |
|---|---|---|
| **B1–B4** IDOR | **Sí** — `requireOwnership(owner‑o‑admin)` en servicio + reglas `authenticated()`/`hasRole(ADMIN)` en `SecurityConfig`; identidad siempre del JWT | Alineado: `UnauthorizedException`→401, patrón de split de rol, hexagonal intacto. La vía definitiva centralizada (`@PreAuthorize`/`OwnershipChecker`) sigue diferida a **M1** (estos son parches por endpoint, correctos pero endpoint‑a‑endpoint) |
| **B5** self/último‑admin | **Sí** — `AdminActionGuard` (`requireNotSelf` + `requireAnotherActiveAdmin`) en `AdminService`+`ModerationService` | Alineado: regla de negocio en capa app (no en SecurityConfig), reusa **puertos de entrada** de `users` (no persistencia ajena); `InvalidStateException`→409 |
| **B6** secretos débiles | **Sí** — fail‑fast en `JwtService`/`PiiAttributeConverter`; `.env.example` vaciado | Alineado con las restricciones de seguridad. **Efecto**: exige secretos fuertes en `.env` → ver **M38** (nos bloqueó el arranque hasta poner `JWT_SECRET`/`ENCRYPTION_KEY` fuertes). Es el comportamiento deseado |
| **B7** lost‑update métricas | **Parcial‑sí** — `@Version` en las 6 entidades metrics + columnas `version` en SQL | Previene la corrupción silenciosa (ahora lanza `OptimisticLockException`). **Salvedad**: no hay *retry*; bajo alta contención un incremento de métrica podría perderse (excepción en el listener AFTER_COMMIT, logueada). El contador atómico SQL completo sigue en **M2** |
| **B8** propuestas PENDING dup. | **Sí** — índice único parcial (columna generada) + `@Version` + retry ante `DataIntegrityViolationException` | Alineado. **Corregido durante el merge**: la columna era `STORED` (incompatible con el FK `ON DELETE CASCADE` → MySQL 1215, rompía el reseed limpio) → la pasé a **`VIRTUAL`** (conserva CASCADE y la UNIQUE). Commit `cd40623` |
| **B9** lock `@Scheduled` | **Sí** — vía el **lock propio sobre `redis-coord`** (Fase 2) | **Decisión del merge**: ShedLock (JDBC) de `main` **eliminado** para no tener dos sistemas de lock (ADR D‑04). Ver §6.6 |
| **B10** `@Version` global | **Sí** — `@Version` en 34 entidades | Alineado (≠ `@CreationTimestamp`, que sí está proscrito [[created-at-convention]]). **Salvedad**: el `01_create_database.sql` solo trae la columna `version` en metrics/reschedule; el resto se crean por `ddl-auto: update` al arrancar (coherente con el doble mecanismo ya documentado; el cierre real es Flyway, **M25**). Tipo `Integer` salvo reschedule (`Long`) — inocuo |
| **B11** stacktrace expuesto | **Sí** — `include-stacktrace/message: never` + perfil `application-dev.yaml` con `always` | Alineado (seguridad). En el merge se tomó `never` de `main` conservando `forward-headers-strategy` de redis |
| **B12** `/addresses/verify` 500 | **Sí** — `GeocodingPort` (puerto salida) + `NominatimGeocodingAdapter` + `WebClient` | Alineado: hexagonal correcto (puerto+adaptador). Nueva dep `spring-boot-starter-webflux`. **Sinergia**: respetar el límite de Nominatim (1 req/s) lo cubre ahora la política `address-verify` del rate limiter |
| **B13** paginación en memoria | **Sí** — métodos `Page<>` con filtros en repos/ports; `ReportService.getReports`→`findReports` | Alineado (lecturas tipo CQRS, O(pageSize)) |
| **B14** IDOR `markAsRead` | **Sí** — reglas `notifications/**` + `notification-channels` `authenticated()` (el servicio ya validaba dueño por `findByIdAndUserId`) | Alineado |
| **B15** roles JWT no revalidados | **Sí** — `JwtAuthenticationFilter.revalidateRoles()` relee roles de BD por request | Alineado (revocación inmediata). **Interacción**: ahora cada request autenticada hace `findById` **+ roles** → **refuerza M34** (cachear identidad; ver §6.5.b) |
| **F1–F5** frontend | **Sí** — `ProtectedRoute`+guards por rol, interceptor 401 en `api.js`, dropdown+resolución de nombres admin, `RequestServicePage` cableada, `ErrorBoundary`+`errorElement` | Alineado con el backlog frontend (M16–M21) y con los fixes de backend (B1–B4/B14) |

**Conclusión:** ninguna incompatibilidad con las decisiones/estándares del proyecto. Dos arreglos propios
fueron necesarios para que el merge fuera **desplegable**: ShedLock→lock propio (B9) y `STORED`→`VIRTUAL`
(B8).

#### Fixes a **analizar/reconsiderar** a futuro (deuda abierta)

Los fixes anteriores cierran su bug, pero estos quedan con deuda que conviene revisar (no bloquean):

| Fix | Qué reconsiderar | Trackeado en |
|---|---|---|
| **B1–B4, B14** | Parches IDOR endpoint‑por‑endpoint: cada endpoint nuevo debe acordarse del check → frágil. Sustituir por autorización centralizada (`@EnableMethodSecurity`/`@PreAuthorize`/`OwnershipChecker`) | **M1** |
| **B7** | `@Version` sin retry → puede **perderse** un incremento de métrica bajo contención. Pasar a contador atómico SQL o retry con backoff | **M40** (→ **M2**) |
| **B10** | El `01_create_database.sql` no trae la columna `version` de ~19 tablas (dependen de `ddl-auto: update`); además tipo `Integer` vs `Long` (reschedule). Unificar y migrar con Flyway | **M25** |
| **B12** | Geocoding externo síncrono sin breaker/caché/rate‑limit de salida; `webflux` cargado solo por `WebClient` | **M39** |
| **B15** | Relee roles **+** `isActive` de BD en cada request → más carga por request. Cachear identidad con TTL + invalidación | **M34** |
| **B6** | El guard rechaza por substring (`dev-`,`default`,…): podría dar falso positivo sobre un secreto fuerte legítimo que contenga esa subcadena. Revisar heurística (p. ej. solo longitud+entropía) | *(menor; sin M)* |

Salvedades de config ya accionadas por el usuario: **M38** (secretos de dev fuertes en `.env`).

---

## 5. Funcionalidades faltantes (backend)

**Backend:**
- **Geocodificación/validación de direcciones** (`verifyAddress`/`getCoordinates`) — placeholder.

**Frontend (endpoints del backend aún no expuestos/consumidos en `api.js` o sin UI):**
- **Cambio de email** (`PATCH /users/me/email`): no está en `api.js` (solo `changePassword`).
- **Catálogos de tags de feedback** (`GET /service-feedback-tags`, `/client-feedback-tags`): sin
  exponer → el modal de reseña no puede ofrecer tags para calificar.
- **Lectura de reseñas por servicio** (`GET /services/{id}/feedback`): `feedbackApi` solo lee por
  `requestId`, no la lista por servicio.
- **Gestión fina de disponibilidad del oferente** (borrar/activar/desactivar slots): `availabilityApi`
  solo tiene `get`/`save` (PUT del horario completo).
- **Reportar reseña de cliente**: `reportApi.createClientFeedbackReport` existe pero **sin UI** que lo
  invoque (un oferente no puede reportar la reseña de un cliente).
- **Paginación real** en las 3 páginas de búsqueda admin; **campo de nota/justificación** al moderar.
- **Transiciones de servicio** (`POST /services/{id}/activate|deactivate`, `PATCH .../soft-delete`):
  el backend las tiene pero `serviceApi` no las expone (solo `update`/`delete`).
- **Otros gaps de bajo impacto en `api.js`** (de la doc de julio, verificar vigencia): propuestas por
  solicitud (`GET /service-requests/{id}/proposals`); catálogo de roles admin (`GET /admin/roles`,
  hoy hardcodeado); `POST /categories` + `GET /categories/{id}`; detalle admin de solicitud
  (`GET /admin/service-requests/{id}`). Las métricas por tag y principales **ya están expuestas**
  (`metricsApi`), gap residual menor.
- _(Ampliar cruzando con `estructura-endpoints.md`: endpoints del diseño no implementados en backend.)_

---

## 6. Mejoras, replanteamientos y nuevas capacidades propuestas

> **Backlog preliminar** sembrado desde el diagnóstico del backend. Se consolidará y priorizará al
> cerrar el diagnóstico (frontend + docs). Marcadas con su valor y si son **prerrequisito de
> microservicios** (⚙️).

### 6.1 Fundacionales (habilitan todo lo demás)

- **M1 — Capa de autorización centralizada.** **PARCIAL — default cerrado HECHO (2026-12-14):**
  `SecurityConfig` pasó de `anyRequest().permitAll()` a **`anyRequest().authenticated()`** con allow-list
  explícita de SOLO las lecturas públicas (catálogo de servicios, perfil/reputación del oferente, categorías,
  catálogos de tags, platform/stats, auth, swagger, jwks). La reputación del CLIENTE queda autenticada
  (solo relevante en flujos con sesión). Ahora ningún endpoint queda abierto "por
  olvido" y los nuevos nacen cerrados. Se añadió `@EnableMethodSecurity` (hook para `@PreAuthorize`, inerte
  hasta usarse). Cubierto por `SecurityAuthorizationTest` (@SpringBootTest+MockMvc+spring-security-test):
  anónimo→401 en protegidos (incl. `GET /service-requests/{id}`, que antes caía en permitAll), público
  alcanzable, y con JWT el gate pasa. En esta rama (`api-gateway`) el gate de ROL vive en el gateway (decisión
  #8), así que `@PreAuthorize` de rol en el monolito no aplica. **RESTO DE M1 (`OwnershipChecker` uniforme) —
  POCO RECOMENDABLE / NO HACER por ahora (decisión 2026-12-14):** los chequeos de propiedad/participación **ya
  existen y funcionan** (`requireOwnership`/`requireParticipant`/`isParticipant` + comparaciones inline con
  `ForbiddenException` en requests/feedback/profiles/reports); los IDOR de B1–B4/B14 están cerrados y el default
  ya es `authenticated()` → **no hay hueco de seguridad que justifique el refactor**. Además, la parte difícil
  (cargar el agregado y conocer su campo *dueño*) **debe quedarse en cada servicio**: centralizarla en `shared`
  rompería el layering hexagonal; lo único centralizable sin violar capas es la comparación numérica, que es lo
  trivial. Riesgo = churn en ~8–10 servicios sensibles por valor marginal bajo. **Si algún día se hace**, que
  sea la forma mínima: extraer `requireOwner`/`requireParticipant` a un util pequeño en `shared/security` con
  tests y reemplazar las copias idénticas — **sin** mover la carga del recurso. Prioridad: baja; mejor invertir
  en capacidades nuevas.
- **M2 — Bloqueo optimista (`@Version`) + contadores atómicos.** `@Version` en todas las entidades;
  para métricas, `UPDATE … SET x = x + ?` atómico (o reproyección) en vez de read-modify-write.
  Resuelve B7, B8, B10.
- **M3 — ⚙️ Transactional Outbox + consumidores idempotentes.** Persistir los eventos de dominio en
  una tabla outbox dentro de la transacción de negocio y publicarlos tras commit con reintento;
  consumidores con clave de idempotencia. Da fiabilidad a métricas HOY y es **la base del
  event-driven entre microservicios** (reemplaza los `@TransactionalEventListener` in-process).
- **M4 — ⚙️ Lock distribuido para `@Scheduled`** (ShedLock o equivalente). Prerrequisito para
  escalar a >1 instancia. Resuelve B9.
- **M5 — ⚙️ Almacenamiento de objetos externo** (S3/MinIO) detrás de un puerto `FileStoragePort`,
  en vez de disco local. Prerrequisito para réplicas/contenedores efímeros.
  **✅ RESUELTO (2026-12-14).** Puerto `shared/storage/application/FileStoragePort` con dos adaptadores
  seleccionados por `app.storage.type` (`@ConditionalOnProperty`): `LocalDiskFileStorageAdapter` (default
  `local`, mismo comportamiento y URLs `/uploads/...`, + guard de path-traversal) y `S3FileStorageAdapter`
  (`s3`, AWS SDK v2 `software.amazon.awssdk:s3` v2.31.6, endpoint-override + path-style → compatible MinIO;
  devuelve `<public-url>/<key>`). `UserProfilePhotoStorageService` y `ServicePhotoStorageService` ya **no**
  tocan el disco — delegan en el puerto, conservando validación + convención de clave
  (`profiles|services/<id>/<uuid>.<ext>`). Config `app.storage.*` parametrizada (`STORAGE_TYPE`, `S3_*`),
  default `local` → runtime intacto. `docker-compose.yml`: env S3 opt-in en `backend` + `minio-init`
  aprovisiona bucket `serviya-uploads` + usuario `serviya` (política rw) cuando se define
  `MINIO_SERVIYA_ACCESS_KEY`. Verificado: `LocalDiskFileStorageAdapterTest` (3), `ServicePhotoStorageServiceTest`
  (8, integración vía puerto), context-load + ArchUnit verdes, y **smoke en vivo** `S3FileStorageAdapterIT`
  (gated por `-Dstorage.s3.it=true`) contra MinIO real: store → head/get (contenido+tamaño) → delete, **verde**.
  Estado compartible entre réplicas/contenedores efímeros. (Quedó fuera de scope servir las URLs S3 tras CDN;
  hoy `public-url`=endpoint/bucket.)
- **M6 — Gestión de secretos sin defaults**: fail-fast si falta `JWT_SECRET`/`ENCRYPTION_KEY` en
  prod; perfiles Spring (`dev`/`prod`) que separen config de desarrollo (stacktraces, DEBUG, CORS).
  - **Higiene de secretos — HECHO (2026-12-14):** (1) `.env.example` completo y con **solo placeholders**
    (`dev`/`…-change-me-…`/vacíos) — se añadió `CHAT_MYSQL_PORT`; (2) **auditoría**: `.env` y el ACL
    renderizado `infra/redis/acl/users.coord.acl` están **gitignored**, y ningún valor real de secreto
    (`JWT_SECRET`, `ENCRYPTION_KEY`, `*_PASSWORD`, `NOTIFICATIONS_PAYLOAD_KEY`, …) aparece en archivos
    versionados (lo único que coincidía era el placeholder `change-me`); (3) **generador** de secretos de
    dev fuertes `infra/gen-dev-secrets.sh` (24 claves `openssl rand -hex 32` + par JWT EC P-256), que
    satisface el guard B6 (≥32 chars, sin `dev-`/`change-me`/`default`/`example`). *Nota:* `ENCRYPTION_KEY`,
    `JWT_SECRET` y `NOTIFICATIONS_*_KEY` son **passphrases** (la app deriva la clave AES-256 por SHA-256),
    no claves base64 — por eso un string aleatorio fuerte basta.
  - **Follow-ups cerrados (2026-12-14):** (1) se eliminó del `.env` la var muerta `JWT_EXPIRATION_MS`
    (la app lee `JWT_ACCESS_TTL`, default 15m — la obsoleta se ignoraba); (2) se **rotaron todas las
    contraseñas de redis-coord** (antes placeholders `change-me`) a valores fuertes, se re-renderizó el
    ACL y se recrearon redis-coord + los 4 servicios — validado: los 6 usuarios ACL autentican y los 4
    targets de Prometheus siguen `up`. **Gotcha documentado y corregido en el gen script:**
    `REDIS_COORD_PASSWORD` (con el que conecta el backend) DEBE ser idéntica a
    `REDIS_SVC_SERVIYA_COORD_PASSWORD` (hash del usuario `svc-serviya-coord` en el ACL); (3) el 3.º
    (mensajes de chat = 0) NO es cleanup: era el síntoma de **CHAT-1** (ver arriba), ya RESUELTO: el
    monolito declara los exchanges `serviya.requests`/`serviya.users`, publica y hace backfill inicial.
  - **Gestor de secretos de PROD (D-14 / Fase 7) — PENDIENTE (plan):** `.env` plano vale solo para dev
    local. Para prod, externalizar a un gestor y **no** montar secretos como variables de entorno planas.
    Opción recomendada por coste/encaje: **(a) Docker/Swarm/K8s secrets** (archivos en `/run/secrets`,
    leídos por Spring con `spring.config.import=optional:file:/run/secrets/…` o `CONFIG_TREE`) si el
    despliegue es contenedores; **(b) SOPS + age/GPG** para cifrar los `.env`/YAML **en el repo** si se
    quiere GitOps; **(c) gestor de nube** (AWS Secrets Manager / GCP Secret Manager / Vault) para rotación
    y auditoría. En los tres, `render-acl.sh` y `gen-dev-secrets.sh` siguen sirviendo para dev; en prod las
    passphrases/llaves vienen del gestor. **Regla:** al extraer `identity-service` (Fase 8A), su
    `JWT_PRIVATE_KEY` (único que firma) debe vivir en el gestor, no en `.env`.
- **M25 — ⚙️ Herramienta de migraciones (Flyway).** Reemplazar `create_database.sql` (solo volumen
  limpio) + `ddl-auto: update` por **Flyway** con `ddl-auto: validate`: `V1__baseline.sql` derivado del
  SQL actual y cambios futuros como migraciones versionadas (`V2__`, …). Recomendado **Flyway** sobre
  Liquibase (el equipo ya escribe SQL, MySQL, modelo simple). En microservicios, **cada servicio** versiona
  su propio esquema con sus migraciones. Da esquema reproducible entre entornos y migraciones de datos
  seguras; prerrequisito de la BD-por-servicio.
  **PARCIAL (2026-12-14):** Flyway cableado en el monolito — deps `flyway-core`+`flyway-mysql` (versión del
  BOM) y `src/main/resources/db/migration/V1__baseline.sql` (36 tablas) **generado del esquema real de la
  MySQL viva** (`mysqldump --no-data`, limpiando GTID/LOG_BIN/`DROP`/contadores `AUTO_INCREMENT`) — no del
  `create_database.sql`, para que refleje lo que las entidades esperan (incl. columnas `version` de B10 que
  solo creaba `ddl-auto:update`). Config: `ddl-auto: ${DDL_AUTO:update}` y `flyway.enabled:
  ${FLYWAY_ENABLED:false}` + `baseline-on-migrate`. **Default = runtime intacto** (dev sigue con initdb +
  `update`); activación prod: `FLYWAY_ENABLED=true DDL_AUTO=validate`. Verificado: V1 **aplica limpio en
  MySQL 8.4** (schema desechable → 36 tablas, orden de FKs OK), compile + context-load (Flyway off en H2) +
  ArchUnit verdes. **VERIFICADO (end-to-end, 2026-12-14):** además del replay limpio de V1, un
  `SchemaValidationIT` (`@DataJpaTest` + `ddl-auto=validate`, gated `-Dschema.validate.it=true`) apuntado a un
  schema desechable **construido por V1** cargó el contexto en verde → **todas las entidades pasan `validate`
  contra el esquema que produce la baseline**. Es la garantía de volumen limpio (fresh volume + Flyway V1 +
  validate arranca sin tocar nada). Con esto **B10** (columnas `version` fuera del SQL base) queda capturado en V1.
  **✅ CUTOVER HECHO (2026-12-14):** Flyway es ahora el **default** (`flyway.enabled=${FLYWAY_ENABLED:true}`,
  `ddl-auto=${DDL_AUTO:validate}`); el esquema lo crea V1 (location `db/migration`) y los **seeds de dev**
  pasaron a `V2__dev_seed.sql` (location `db/seed`, concatenación de `mysql/02..10`), aplicados solo si
  `FLYWAY_LOCATIONS` incluye `classpath:db/seed` (el `docker-compose.yml` lo hace; prod NO). `docker-compose.yml`:
  **se retiró el mount `./mysql:/docker-entrypoint-initdb.d`** → el doble mecanismo (initdb + `ddl-auto:update`)
  queda eliminado; MySQL crea la BD vacía y Flyway la gobierna. Los 2 `@SpringBootTest` sobre H2 llevan
  `spring.flyway.enabled=false`. Verificado: suite H2 verde con los defaults flipeados (28 tests), y la cadena
  **V1+V2 en MySQL 8.4 real** sobre schema desechable vacío → 36 tablas + seeds (users=20, services=25,
  requests=11). **CAVEAT operativo:** migrar un **volumen YA sembrado** choca (Flyway intentaría re-aplicar V2);
  el cutover asume **volumen limpio** → hacer el reseed habitual una vez (`docker compose down` + borrar el
  volumen `mysql_data` + `up`), ver [[dev-prod-ops-gotchas]]. Falta solo un `docker compose up --build` real
  desde cero como confirmación de humo (la cadena Flyway equivalente ya está verde).
- **M24 — ⚙️ Estrategia de pruebas (red de seguridad de la migración).** Prerrequisito real del
  estrangulamiento: sin tests que fijen el comportamiento, refactorizar fronteras y partir servicios es
  a ciegas. Incluye: **(a)** tests de **integración con Testcontainers** (MySQL real) por módulo/flujo;
  **(b)** tests de **controlador + seguridad** (`@WebMvcTest` + `spring-security-test`/`@WithMockUser`)
  que cubran autorización e IDOR (B1–B4); **(c)** profundizar **`feedback` y `metrics`** (ACTUALIZADO
  2026-12-14: ya NO en 0 — feedback 3 / metrics 1; falta cobertura de servicios/listeners), con
  **tests de concurrencia** para el lost-update (B7) y las propuestas duplicadas (B8); **(d) jacoco**
  + umbral de cobertura y **failsafe** (fase de integración separada); **(e)** al partir, **contract
  tests** (Spring Cloud Contract / Pact) entre el API gateway y cada servicio, y sobre los esquemas de
  evento del bus. Es la base que vuelve seguro todo lo demás de la Fase 0.

### 6.2 Replanteamientos de diseño

- **M7 — Read-models / proyecciones para lecturas compuestas pesadas** (detalle de servicio,
  listados de reportes/feedback). Hoy se componen en caliente con N+1 y lecturas cruzadas; una
  proyección denormalizada (materializada o CQRS) mejora rendimiento **y** marca la costura por donde
  separar los servicios de lectura. Resuelve B13 y los N+1.
- **M8 — Reemplazar llamadas síncronas cross-módulo por contratos explícitos.** Prohibir el acceso a
  **puertos de persistencia ajenos** (requests→services/profiles; admin→feedback) y a
  `infrastructure` ajena (admin). Introducir APIs/puertos de consulta estables entre módulos — paso
  previo obligatorio a convertirlos en llamadas remotas o réplicas de datos.
- **M9 — Sagas/orquestación para flujos cross-módulo** (borrado de cuenta, moderación, revocación de
  rol). Hoy son transacciones ACID multi-módulo; rediseñarlas como saga con compensación es el
  trabajo central de la migración.
- **M10 — Normalizar manejo de errores**: excepciones de dominio consistentes (nada de
  `IllegalArgumentException`→500); revisar `UnauthorizedException`→401 vs 403 y documentar la
  decisión.

### 6.3 Nuevas capacidades / valor (a evaluar)

- **M11 — Observabilidad**: logging estructurado, métricas (Micrometer/Prometheus), trazas
  distribuidas (OpenTelemetry). Imprescindible antes y durante la migración.
- **M12 — API gateway + versionado**: `admin` ya tiene forma de BFF; formalizar un gateway/BFF y el
  versionado `/api/v1` como contrato.
- **M13 — Rate limiting distribuido** (Redis) cuando haya varias instancias.
- **M14 — Búsqueda dedicada** (índice tipo OpenSearch) si el volumen de servicios crece; hoy
  `Specification` sobre MySQL es suficiente.
- **M15 — Reconciliación de métricas** (job que recalcula desde la fuente de verdad) como red de
  seguridad del modelo event-driven.

### 6.4 Frontend (del diagnóstico del frontend)

- **M16 — `<ProtectedRoute>` + redirección por rol** (usa `isAuthenticated`/`rolesFromToken`/
  `homePathForRoles`, ya existentes). Resuelve F1.
- **M17 — Contexto de sesión global (`AuthContext`/`SessionContext`)**: usuario, roles, avatar, token
  en un solo lugar. Elimina el fetch repetido de perfil (9 páginas) y el hardcode de avatar/nav.
- **M18 — `DashboardLayout` que derive nav+avatar del rol/usuario** (hoy por props) — se apoya en M17.
- **M19 — Interceptor de 401 en `request()`** (clearToken + redirect a `/login`). Resuelve F2.
- **M20 — Error boundaries / `errorElement`** por ruta. Resuelve F5.
- **M21 — Limpieza**: deduplicar `timeAgo`/`TYPE_META` a `shared/`; paginación escalable de
  notificaciones; decidir destino de `RequestServicePage` (cablear o borrar la ruta muerta); dropdown
  de categoría en `AdminServicesPage`; resolver nombres en lote (no N+1 en el cliente).
- **M22 — Endpoint de stats admin dedicado** (`GET /api/v1/admin/stats`) en vez de 4 consultas de
  listado + N+1 de nombres en el dashboard admin (hoy aprovecha `totalElements`).
- **M23 — Enriquecer el detalle de servicio** (`ServiceDetailPage` pública y/o la del oferente) con
  feedback de ambas partes, más métricas del servicio/oferente y tags de reseña (hoy muestra un set
  limitado; requiere exponer/usar más lecturas de feedback — ver §5).

### 6.5 Propuestas a futuro — mejoras adicionales y roadmap de features (sesión 2026-10-03)

> Ideas propuestas por el asistente, **no compromisos**. Priorizar con el equipo. Separadas del backlog
> de correcciones (M1–M25) porque añaden capacidades nuevas, no arreglan lo existente.

**6.5.a — Seguridad y validación (endurecimiento adicional)**
- **M26 — Access tokens cortos + refresh tokens (rotación).** Resuelve la revocación de rol / ban
  diferido (§3.1/B15) y es el modelo de auth natural para el API gateway.
- **M27 — Verificación de email en el registro** (hoy cualquier correo registra) + **política de
  fortaleza de contraseña** (hoy solo ≥8).
  **✅ RESUELTO (2026-12-14):** modelo **suave + bloqueo de acciones** (decisión del usuario): el usuario
  sin verificar inicia sesión y usa la app, pero se le **bloquean las acciones sensibles** hasta verificar.
  - *Política de contraseña*: constraint Bean Validation `@StrongPassword` + `StrongPasswordValidator`
    (kernel `shared/validation`), configurable por `serviya.security.password.*` (defaults: min 8,
    minúscula + mayúscula + dígito; carácter especial opcional/apagado). Reemplaza `@Size(min=8)` en
    `RegisterUserForm`, `ChangePasswordForm`, `ConfirmPasswordResetForm` y `CreateUserByAdminForm`. El
    mensaje enumera solo los requisitos que fallan. El validador se autoinyecta la config vía `@Value`
    (la fábrica de validadores de Spring lo gestiona; en slices resuelve los defaults).
  - *Verificación de email*: columna `users.email_verified` (dominio `User.emailVerified` +
    `verifyEmail()`/`isEmailVerified()`; `changeEmail()` la vuelve a poner `false`). Infra de token
    espejo del reset de contraseña: `EmailVerificationToken` + `EmailVerificationService` (SHA-256 hex,
    `SecureRandom` 256-bit, un solo uso, TTL `serviya.email-verification.token-ttl-minutes:1440`,
    limpieza `@Scheduled` + `DistributedLock sched:email-verification-cleanup`), `VerifyLinkPort`
    (`serviya.frontend.verify-email-url`). El registro crea la cuenta, envía bienvenida y encola el correo
    de verificación (solo EMAIL, enlace en `protectedData` — nunca toca la tabla `notifications`); el
    usuario queda logueado igual (modelo suave). Cuentas creadas por admin salen auto-verificadas.
  - *Endpoints* (`AuthController`, públicos bajo `/auth/**`): `POST /auth/verify-email` (token en body,
    204/409) y `POST /auth/verify-email/resend` (autenticado, `CurrentUser.id()`, 202; no-op si ya está
    verificado).
  - *Gate de acciones* (sin acoplar módulos, respeta la regla de módulos hoja de ArchUnit): el estado
    viaja como **claim `email_verified` del JWT** (`JwtService.issue` lo emite; `TokenProviderPort.issue`
    ganó el parámetro; `RefreshTokenService`/`UserAuthenticationService` lo releen de BD en cada emisión,
    así un refresh tras verificar ya trae el claim a `true`). Anotación transversal `@RequiresVerifiedEmail`
    (kernel `shared/security`) + `VerifiedEmailInterceptor` (lee `CurrentUser.isEmailVerified()`; registrado
    en `StaticResourceConfig` **antes** de idempotencia). Si el correo no está verificado lanza
    `EmailNotVerifiedException` → **403** con código propio `EMAIL_NOT_VERIFIED` (distinto de `FORBIDDEN`
    genérico, para que el frontend muestre "verifica tu correo"). Anotados: crear servicio, crear solicitud,
    adquirir rol OFFERER/CLIENT.
  - *Migración* `V4__email_verification.sql` (columna `email_verified` DEFAULT 1 para no romper cuentas
    pre-existentes/seed; la app siempre fija el valor explícito; tabla `email_verification_tokens`).
  - *Verificado*: unit `EmailVerificationServiceTest` (9) + `StrongPasswordValidatorTest` (8); tests de
    emisión de token adaptados (`JwtServiceTest` + claim, `RefreshTokenServiceTest`,
    `UserAuthenticationServiceTest` con envío de verificación en register, `AccountControllerIntegrationTest`);
    `SchemaValidationIT` con V1+V3+V4 contra MySQL real (`validate` verde); ArchUnit (9).
  - *Deudas menores (cerradas 2026-12-14)*: (a) rate-limit del reenvío — política
    `verify-email-resend` (cap 3/60m, CLOSED) + `@RateLimit` en `/auth/verify-email/resend` (por usuario);
    (b) frontend — `VerifyEmailPage` (`/verify-email`) + `authApi.verifyEmail/resendVerificationEmail` +
    ruta (confirma con `?token=` al abrir; sin token permite reenviar).
  - *Consistencia cross-servicio (auditoría 2026-12-14)*: al ser M27 un cambio de contrato de auth, se
    revisaron los 5 servicios. **Gaps reales arreglados en el gateway**: (1) `POST /auth/verify-email` es
    público (enlace del correo) pero no estaba en el allowlist `permitAll` de `GatewaySecurityConfig` →
    habría devuelto 401; añadido (el `resend` queda autenticado vía `anyExchange()`, correcto). (2) El
    mapa exacto de `AuthRateLimitWebFilter` no cubría los nuevos paths; añadidas políticas por IP
    `verify-email-ip` (20/15m) y `verify-email-resend-ip` (10/60m) + test de regresión. El claim
    `email_verified` es **aditivo** al JWT: los decoders lo ignoran y el gate de acción vive en el monolito,
    así que no rompe el contrato JWKS ni requiere cambios en el resto de servicios. **Pendiente futuro**:
    cuando `identity-service` (hoy stub, sin entidades) asuma la emisión de tokens, deberá emitir el claim
    `email_verified` y portar `@StrongPassword` + la verificación de correo.
- **M28 — Audit log transversal** de acciones sensibles/admin (hoy solo existe `report_actions`).
- **M29 — MFA para admins** + bloqueo progresivo en login (complementa el rate limiting).
- **M30 — Validación consistente**: activar `@Valid` donde falta (slots), validar formatos
  (teléfono/documento/precio/coordenadas), y reglas de negocio como **422** (no `IllegalArgumentException`
  →500).
  **✅ RESUELTO (2026-12-14):**
  - **`@Valid` en listas:** `OffererAvailabilityController.setSchedule` ahora recibe
    `@Valid @RequestBody List<@Valid AvailabilitySlotForm>` (el `@Valid` a nivel de elemento garantiza la
    cascada a cada franja, no solo al contenedor). Antes el `import jakarta.validation.Valid` estaba
    comentado y los elementos no se validaban.
  - **Formatos (Bean Validation en los Forms):** coordenadas con rango geográfico
    (`@DecimalMin/@DecimalMax`: lat [-90,90], lng [-180,180]) en `CreateAddressForm`, `UpdateAddressForm`
    y `RegisterUserForm`; teléfono `@Pattern` (permisivo, acepta móviles con separadores) en
    `RegisterUserForm`, `UpdateProfileForm`, `CreateUserByAdminForm`, `UpdateUserByAdminForm`; documento
    `@Pattern` (`[A-Za-z0-9-]{3,30}`) en `RegisterUserForm` y `CreateUserByAdminForm`; `weekDay`
    `@Min(0) @Max(6)` en `AvailabilitySlotForm`, `CreateServiceAvailabilityForm` y
    `UpdateServiceAvailabilityForm`. (El precio ya estaba validado con `@DecimalMin/@DecimalMax` en
    `CreateServiceForm`/`UpdateServiceForm`.) Patrones deliberadamente permisivos para no rechazar los
    datos reales observados (p. ej. móviles de 10 dígitos).
  - **Bug latente corregido:** `UpdateServiceAvailabilityForm` usaba `@Size(min=0,max=6)` sobre un `byte`,
    inválido en Bean Validation (`UnexpectedTypeException` en tiempo de validación) → cambiado a
    `@Min(0) @Max(6)`.
  - **Reglas de negocio → 422, nunca 500:** `GlobalExceptionHandler` mapea `BusinessRuleException`→**422**
    (`BUSINESS_RULE`) y añade una **red de seguridad** `IllegalArgumentException`→**400**
    (`INVALID_ARGUMENT`) para argumentos que escapen de capas internas. Se convirtieron a excepciones de
    dominio los `throw new IllegalArgumentException` que representaban reglas de negocio o recursos no
    encontrados en `ServiceAvailabilityService`, `OffererAvailabilityService`, `ServicePhotoStorageService`,
    `UserProfilePhotoStorageService`, `ServiceAvailability` (dominio), `UserService` (contraseña actual
    incorrecta) y `ServiceController`. Los `IllegalArgumentException` de guardas nulas / enum desconocido /
    almacenamiento se dejan como están: la red de seguridad los convierte en 400.
  - **Tests:** actualizados los que asertaban `IllegalArgumentException` en rutas convertidas
    (`ServiceAvailabilityServiceTest`, `ServiceAvailabilityTest`, `ServicePhotoStorageServiceTest`,
    `UserServiceTest`) a `BusinessRuleException`/`ResourceNotFoundException`; `ErrorResponseContractTest`
    gana dos casos de contrato 4.4 (422 `BUSINESS_RULE`, 400 `INVALID_ARGUMENT`).
  - **Alineación cross-servicio (verificada 2026-12-14):** el cuerpo de error 4.4 y los códigos ya son
    comunes a monolito, gateway y notif (ver M42); el chat diverge con namespace `CHAT_*`/RFC 9457
    (variante aceptada, M42). 422 ya estaba en el catálogo de estados del diseño
    (`estructura-endpoints.md`: 422 regla de negocio). Veredicto de transversalidad de M30 por servicio:
    - **serviya**: ✅ completo (422 regla / 400 validación + red de seguridad `IllegalArgumentException`→400
      + formatos en Forms).
    - **notifications-service**: ✅ consistente — su `GlobalExceptionHandler` ya mapea
      `IllegalArgumentException`→400 `BAD_REQUEST` (filtro inválido, no 500); no usa `@Valid` (único POST es
      `/{id}/read`, sin cuerpo); es consumidor sin reglas de negocio → 422 N/A.
    - **api-gateway**: ✅ N/A — sólo emite errores de auth/rate-limit (`TOKEN_*`, `FORBIDDEN`,
      `RATE_LIMITED`); no valida cuerpos de negocio (los pasa del downstream).
    - **chat-service**: ⚠️ parcial — valida **a mano** (0 `@Valid`/constraints Jakarta en `main`), así que
      **no** hay riesgo de 500 por `MethodArgumentNotValidException` (su handler sí cubre
      `HttpMessageNotReadable`/`TypeMismatch`/`MissingParam`→400). PERO su `ProblemResponses.statusFor`
      **no tiene 422**: las reglas de negocio caen al `default`→**400**; sólo distingue 403/404/409/429/503.
      Divergencia semántica real respecto a la convención 422 de M30, pero es el contrato documentado de
      otro equipo (RFC 9457 §8.1) → **coordinación, no edición unilateral** (ver ajuste blando en M42).
    - **identity-service**: stub (sin API ni handler) → N/A; diferido a cuando emita tokens.
- **M31 — Idempotency keys** en POST de estado (aceptar/crear): elimina la clase "doble submit",
  incluida la carrera de propuestas (B8) a nivel de API.
  **✅ RESUELTO (2026-12-14):** mecanismo opt-in por cabecera `Idempotency-Key` sobre endpoints POST
  anotados con `@Idempotent` (kernel `shared/idempotency`). Flujo: `IdempotencyInterceptor` (sobre
  `/api/v1/**`, tras el de rate-limit) reclama la clave por `(userId, scope, key)` vía
  `IdempotencyService` → `IdempotencyStoreAdapter` (INSERT `status=IN_PROGRESS` en tabla
  `idempotency_keys`, `@Transactional(REQUIRES_NEW)` + `saveAndFlush`; la violación de UNIQUE se
  traduce a `DuplicateIdempotencyKeyException`). Tres resultados: **Claimed** (primera vez → ejecuta y,
  en `afterCompletion`, si fue 2xx guarda status+body+contentType, si no libera la clave),
  **Replay** (clave ya COMPLETED → repite la respuesta guardada sin re-ejecutar el negocio),
  **InProgress** (clave en vuelo → **409**). El body se captura con `IdempotencyResponseCachingFilter`
  (`ContentCachingResponseWrapper`); no se usó AOP porque aspectjweaver no está en el classpath.
  Anotados **todos** los POST que crean recurso o tienen efectos no idempotentes: `requests` (7),
  `reschedule-proposals` (4, incluye la carrera B8), `submit*Feedback` (2), `admin` crear-usuario/ban/
  unban/grant-role (4), `moderation` warn/ban/revert/close/mark-not-provided/remove (6), crear reporte
  (3), crear dirección, crear categoría, crear disponibilidad, crear servicio (multipart), aplicar
  plantilla, activar/desactivar servicio y slots, adquirir rol OFFERER/CLIENT. Se **excluye**
  `POST /addresses/verify` (lectura, no muta) y los endpoints de `auth` (pre-login: sin `userId` el
  interceptor no actúa). Como la clave se indexa por `(userId, scope, key)`, los endpoints públicos sin
  identidad simplemente no entran al mecanismo.
  **Mejora de cabeceras:** el replay repite status + body + content-type **y** las cabeceras semánticas
  (p. ej. `Location`, `X-*` de negocio) vía `IdempotencyHeaderCodec` (columna `response_headers`). Un
  **denylist** excluye cabeceras de framework/por-petición: `Content-Length`/`Content-Type` (recalculada/
  guardada aparte), hop-by-hop, `Date`/`Server`, `Set-Cookie` (sesión) y `X-Request-Id` (correlación,
  debe reflejar la petición actual, no la original). Limpieza por `IdempotencyKeyCleanupScheduler`
  (`@Scheduled` + `DistributedLock sched:idempotency-cleanup`, retención
  `serviya.idempotency.retention-hours:24`). Entidad mapeada con `@JdbcTypeCode(SqlTypes.LONGVARCHAR)`
  en `response_body`/`response_headers` (longtext) — **NO** `@Lob String`, que en Hibernate 6 espera
  tinytext/CLOB y rompe `validate`. Migración `V3__idempotency_keys.sql`.
  Verificado: unit del protocolo (6), integración MVC dedup+replay **con cabeceras** (Location/X-Custom)
  con controller de prueba (H2), `SchemaValidationIT` con V1+V3 contra MySQL real (`validate` verde),
  context-load + ArchUnit (9).
- **M32 — Export de datos / derecho al olvido** (completa consent + soft-delete existentes).

**6.5.b — Comportamiento y diseño**
- **M33 — Problem Details (RFC 9457)** como cuerpo de error estándar (ya citado en el doc de diseño).
- **M34 — Caché** de datos casi-estáticos (**PARCIAL-CERRADO en Fase 6 Redis, 2026-12-14**):
  - **Nota de evolución (rama `api-gateway`):** el candidato original más crítico (`JwtAuthenticationFilter.isActiveUser()`
    y revalidación de roles contra MySQL por request) **dejó de aplicar en esta arquitectura** porque la
    autenticación pasó a JWT ES256 stateless validado por JWKS + umbral `auth:min_iat:{userId}` en `redis-coord`
    (el gateway revoca sesiones al instante sin consultar MySQL).
  - **Ya implementado (Fase 6 + 6.2):** `redis-cache` (`allkeys-lfu`, sin persistencia) + `RedisCacheConfig`
    (con circuit breaker independiente `redis-cache`, F6-19) + `CacheSpec` cubriendo `platform-stats` (5m),
    `categories` (30m), `service-feedback-tags` / `client-feedback-tags` (60m), `geocoding` (24h con clave
    SHA-256 sin PII + negative caching, cierra parte de **M39**) y `offerer-summary` (3m + evict al editar perfil).
  - **Estado:** **M34 CERRADO** (futuros cachés se conectan declarando un nuevo bean `CacheSpec`).
- **M35 — Prevención de doble reserva / motor de agenda**: verificar y, si falta, implementar detección
  de conflicto de horario del oferente (anti-doble-booking, buffers, zona horaria). **Posible gap de
  corrección — verificar en código.**
- **M36 — Paginación configurable** (el tope duro de 20 limita).
- **M37 — Throttling de logs en outage de Redis** (Fase 4): con `redis-coord` caído, `RedisRateLimiter`
  loguea `ERROR` con stacktrace en **cada** petición de política OPEN (p. ej. `api-default`). Con tráfico
  alto = ruido masivo de logs. Bajar a `WARN`/`DEBUG` o muestrear tras la primera ocurrencia (contador +
  sampling). No bloqueante. Anotado también en NOTAS.txt (2026-10-11).
- **M39 — Resiliencia del geocoding externo (B12)**: `NominatimGeocodingAdapter` hace una llamada HTTP
  **síncrona** a un servicio externo (OpenStreetMap) sin *circuit breaker* ni caché, y sin respetar su
  política de uso (1 req/s). Riesgos: un Nominatim lento cuelga el hilo del request (aunque hay timeout de
  5s, es alto); sin caché se repiten geocodificaciones; posible baneo por exceso. Acciones: breaker/timeout
  corto (reusar el patrón de Fase 4), caché de direcciones→coordenadas (encaja con `redis-cache`, Fase 6),
  y rate-limit de salida. Revisar además si `spring-boot-starter-webflux` (traído solo por `WebClient` en
  una app servlet) se puede sustituir por `RestClient` para no cargar el stack reactivo completo.
- ~~**M40 — `@Version` sin retry en métricas (refinar B7)**~~ **RESUELTO (2026-12-14): retry con backoff
  en el inbox.** `@Version` convertía el lost-update en `OptimisticLockException` que el listener
  AFTER_COMMIT logueaba y **perdía** el incremento bajo contención. Ahora `EventInbox.runOnce` (el único
  chokepoint por el que pasan los 18 listeners de métricas) ejecuta cada intento en su propia transacción
  vía `TransactionTemplate` (REQUIRES_NEW) dentro de un **bucle de reintento** (`MAX_ATTEMPTS=5`, backoff
  lineal + jitter) que captura `OptimisticLockingFailureException`/`CannotAcquireLockException`: al chocar,
  reabre tx, **re-lee la fila fresca y re-aplica** el incremento → ningún incremento se pierde. Elegida la
  vía "retry" (de las dos que planteaba M2/B7) por ser un único punto de cambio sin reescribir cada
  contador a SQL atómico. Cubierto por `EventInboxTest` (idempotencia + reintento hasta éxito + agotamiento)
  y `ClientMetricsServiceTest`. Con esto **B7 queda cerrado del todo** (antes "parcial": corrupción evitada
  pero incremento perdible). La opción de contador atómico SQL puro queda como mejora futura opcional (M2).
- **M38 — Secretos de dev (`JWT_SECRET` y `ENCRYPTION_KEY`) marcados inseguros por el guard B6**: tras
  integrar `main`, el guard de B6 rechaza secretos con `dev-`/`change-me`/`example`/`default` o <32 chars,
  **tanto en `JwtService` (JWT_SECRET) como en `PiiAttributeConverter` (ENCRYPTION_KEY)**. Con los valores
  de dev: `JWT_SECRET` débil → **el backend NO arranca** (falla el bean `jwtService`); `ENCRYPTION_KEY`
  débil → **500 al cifrar PII** (registro) y `PiiAttributeConverterTest` falla. Acción: generar **ambos**
  secretos fuertes en `.env` (y en el gestor de secretos de prod, D-14/Fase 7). No es regresión del merge;
  son los secretos de dev vs. el guard nuevo. (Verificado: con valores fuertes, arranca y los tests pasan.)

**6.5.c — Nuevas características / módulos (roadmap, por impacto)**
1. **Pagos + escrow** (prioridad alta): pasarela (Stripe / Mercado Pago), retención hasta completar,
   pagos al oferente, reembolsos. Hoy el precio se registra pero **no hay flujo de dinero** → es el mayor
   salto a producto real. (Nuevo módulo `payments`.)
2. **Chat cliente↔oferente** (WebSocket) — coordinar el servicio. (Nuevo módulo `messaging`.)
3. **Notificaciones en tiempo real** (WebSocket/SSE) en vez del polling de 30 s del frontend.
4. **Verificación/KYC del oferente + insignias de confianza** (documento verificado, badge).
5. **Resolución de disputas estructurada** (evidencias, mediación) más allá de `mark-not-provided`.
6. **Descubrimiento**: favoritos, búsquedas guardadas, recomendaciones, "oferentes cerca de ti".
7. **Promociones / paquetes / cupones** y precios dinámicos.
8. **Dashboard de ganancias/analítica para el oferente** (sobre el módulo de métricas).
9. **i18n + PWA/móvil.**

> Roadmap inmediato sugerido tras la Fase 0: **pagos** (define el modelo de negocio) y **tiempo real**
> (chat + notificaciones). El resto, incremental.

**6.5.d — Observabilidad y consistencia transversal entre servicios (auditoría 2026-11-22)**

Hallazgo (verificado en código): la observabilidad de la Fase 6 (auth) se construyó **auth-first** — monolito
y gateway completos; notif con métricas+correlación; **el chat quedó corto** y **no hay servidor que consuma
las métricas**. Nota: el **chat es Java/Spring** (no Python, como se asumía), con 107 clases Java. Matriz:

| Capacidad | monolito | notif | gateway | chat | identity (Slice 0) |
|---|---|---|---|---|---|
| Resource server ES256/JWKS | ✅ | ✅ | ✅ | ✅ (`JwtDecoderConfig`) | ❌ placeholder `permitAll` |
| Error 4.4 (`code`+`correlationId`) | ✅ | ✅ | ✅ | ⚠️ `code` propio `CHAT_*`; verificar `correlationId` en el cuerpo | n/a |
| Métricas `/actuator/prometheus` | ✅ | ✅ | ✅ | ✅ (`micrometer-registry-prometheus` en 9090 + dominio: `chat_ws_connected_users`, `chat_outbox_events_published_total`; `/actuator/**` permitido; scrape + dashboard de Grafana, 2026-11-25) | pom listo, sin endpoints |
| Correlation-id en MDC/logs | ✅ (`requestId`) | ✅ (`requestId`) | ⚠️ solo cabecera (reactor→MDC pendiente) | ✅ (clave `correlationId`, distinta) | patrón sí, filtro no |
| Auditoría de seguridad | ✅ `security_audit` | ❌ | n/a | ❌ | n/a |

- **M41 — Observabilidad de los microservicios (más allá de auth/gateway).** Fallas por servicio en la matriz
  de arriba. Acciones:
  - (a) **chat sin métricas → HECHO 2026-11-22 (endpoint):** añadido `micrometer-registry-prometheus` +
    expuesto `/actuator/prometheus` en el puerto de gestión `9090` (no publicado), como notif/monolito. Da ya
    las métricas estándar (JVM, `http.server.requests`, …). **Métricas de dominio → HECHO 2026-11-22:** gauge
    `chat.ws.connected_users` (usuarios con sesión WS activa) + contador `chat.outbox.events.published{routing_key}`
    (throughput de eventos al bus; los **mensajes** se observan por el tag `routing_key="chat.message.sent"`).
  - (b) **Servidor Prometheus + Grafana en `docker-compose` → HECHO 2026-11-25 (T6.23).** Servicios
    `prometheus` (:9091) + `grafana` (:3000) en el compose raíz; `observability/prometheus.yml` (scrape de
    monolito/gateway/notif por `:9090/actuator/prometheus` + reglas `prometheus-alerts.yml`) y
    `grafana-datasource.yml` (autoconfig). Verificado: monolito UP, 7 reglas cargadas, Grafana healthy.
    Gateway/notif aparecen UP con sus imágenes actuales (rebuild del gateway por su imagen previa al puerto
    9090; notif levantado). **Ampliación 2026-11-25:** **3 dashboards provisionados** (`observability/dashboards/`):
    *Auth & Edge*, *Visión general de la plataforma* (por label `service`) y **ServiYa — Chat (tiempo real)**
    (`chat_ws_connected_users`, `chat_outbox_events_published_total{routing_key}` + genéricas del chat). Se
    **habilitó el scrape del chat** en `prometheus.yml` y se permitió `/actuator/**` en su `SecurityConfig`
    (mismo fix que gateway/notif). **Verificado:** gateway+monolito+notif **UP** con datos; los 3 dashboards
    provisionados en Grafana. El target `chat-service` queda presente y muestra datos cuando el stack de chat
    se levanta (falta `CHAT_DB_ROOT_PASSWORD`/`CHAT_DB_PASSWORD` en `.env`). *Gotcha Grafana:* la contraseña
    admin se fija solo en el 1.er init del volumen; cambiar por `grafana cli admin reset-admin-password`. Ver
    guía de auth T6.23. **Pendiente menor:** dashboards de dominio/negocio del monolito.
  - (c) **Clave de MDC → RESUELTO 2026-11-22: unificada a `correlationId` en todo el sistema.** Se cambió el
    monolito (`AuditContextFilter` + patrón de log) y notif (`CorrelationIdMdcFilter` + patrón) de
    `requestId`→`correlationId`; el chat **ya la usaba** y además la tiene **ligada a su correlation/causation
    ID de eventos** (`OutboxEventPublisher`/`EventEnvelope`), por eso se convergió a **su** término (estándar
    de tracing) y no al revés. De paso se corrigió una inconsistencia **interna** del monolito
    (`AuditContextFilter`=`requestId` vs `CorrelationContext`=`correlationId`). Ya coincide con el campo
    `correlationId` del cuerpo de error 4.4. Una consulta de logs agregados por `correlationId` sirve para todos.
  - (d) **Auditoría de seguridad solo en el monolito.** El `monolito` queda **excluido** de esta deuda (se
    está descomponiendo). **Requisito registrado:** todo microservicio que se separe (identity el primero)
    debe incorporar auditoría/observabilidad equivalentes — **se asegura en la Fase 8 y posteriores** (parte
    de la definición de "listo" de cada extracción). Opciones de almacenamiento de auditoría evaluadas (P6.1),
    para elegir en prod: **1)** tabla en BD (lo actual) + retención/particionado por fecha; **2)** logs
    estructurados → colector/SIEM (ELK, Grafana Loki, Wazuh, Splunk); **3)** evento de auditoría al bus
    (RabbitMQ/Kafka) + consumidor dedicado que persiste (desacopla del path de la petición, escala, varios
    consumidores); **4)** almacenamiento inmutable/WORM (write-once) si la auditoría necesita valor
    legal/forense. Hoy = tabla + logs JSON en paralelo (suficiente pre-prod).

- **M42 — Consistencia transversal de decisiones y mejoras entre servicios.** Riesgo sistémico: decisiones ya
  tomadas (error 4.4, ES256/JWKS, correlación, métricas, rate-limit) no se aplican de forma uniforme. El chat
  (equipo distinto) es el caso más visible: **(i) formato de error** — RECONCILIADO 2026-11-22: el chat usa
  **RFC 9457 (Problem Details)**, una elección de estándar documentada (su `openapi.json`/guía) y probada, y
  se **acepta como variante equivalente** del contrato 4.4 (invariante: `code` estable + mensaje +
  correlation-id; `api.js` ya maneja ambas formas; ver guía §4.4). Queda un **ajuste blando**: alinear con el
  equipo de chat los **valores** de `code` transversales (`CHAT_RATE_LIMITED`→`RATE_LIMITED`, los 403 de
  dominio→`FORBIDDEN`) para que un cliente que ramifica por `code` vea los mismos valores en todos los
  servicios; **y (añadido 2026-12-14, raíz M30)** alinear la **taxonomía de estado**: el chat mete las
  reglas de negocio en **400** (`ProblemResponses.statusFor` no tiene `422`), mientras monolito/diseño usan
  **422** para regla de negocio. Si se coordina, el chat debería devolver 422 para sus violaciones de regla
  (p. ej. `UserCannotSendException`) y reservar 400 para validación de forma. **(ii) clave de MDC divergente**
  (`correlationId` vs `requestId`); **(iii) sin métricas**.
  Acción: **checklist transversal por servicio** (resource server ES256, error 4.4 con `code` estándar,
  métricas `/prometheus`, correlación con clave unificada, auditoría si aplica, **y alta en la rutina de CI**)
  atado a los **contract tests (M24 / T6.19–21)** y a la definición de "listo" de cada servicio nuevo. Los
  contract tests son la red que evita que esto se repita.

  > **⚙️ REGLA DE CI (2026-11-22):** **todo microservicio nuevo debe añadirse a la matriz de la rutina de CI**
  > (`.github/workflows/ci.yml`, job `backend-test`, lista `matrix.module`), para que sus tests —incluidos los
  > contract tests (T6.22)— corran como gate en cada push/PR. Hoy la matriz cubre `serviya`, `api-gateway`,
  > `notifications-service`, `chat-service`, `identity-service`; al extraer un servicio nuevo (p. ej. en
  > Fase 8) hay que **sumarlo ahí**.

  > **✅ CONTRACT TESTS CERRADOS (2026-11-25) — T6.19/T6.20/T6.21:** verificados local (`mvn install` del
  > monolito: `JwtDecoderTokenContractTest`, `ErrorResponseContractTest`, `JwksControllerTest` OK + stub jar
  > instalado) y como gate en CI. **Stub-runner formal añadido:** `JwksStubRunnerContractTest` (gateway) corre
  > el stub del productor y verifica el consumo del contrato JWKS → un cambio de forma del emisor rompe el
  > build del consumidor. Va en un **job de CI dedicado** `contract-stub-runner` (instala el stub del monolito y
  > corre el test `@Tag("stubrunner")` con `-Dgroups=stubrunner`); el build normal lo excluye
  > (`excludedGroups=stubrunner`). **REGLA:** al mover el emisor del JWKS a `identity-service` (Fase 8A Slice 1),
  > repuntar el productor del stub a ese servicio y actualizar el job dedicado.

  > **🔎 AUDITORÍA TRANSVERSAL (2026-12-14) — raíz de M42, tras M27.** Se revisaron los 5 servicios contra las
  > decisiones ya resueltas. **Verificado OK:** CI matrix (5 servicios + frontend); Flyway+`validate` (serviya,
  > notif, chat; identity comparte esquema y valida; gateway sin BD); `created_at` manual (0 `@CreationTimestamp`
  > reales); idempotencia adecuada por servicio (serviya kernel `@Idempotent`; chat vía `clientMessageId`; notif
  > consumidor idempotente); error 4.4/Problem Details reconciliado (ver arriba). **Gaps M27 arreglados en el
  > gateway** (detallados en M27): allowlist del `verify-email` público + cuotas por IP de los nuevos paths de
  > auth. **chat `@Version` — ANALIZADO A FONDO 2026-12-14: NO es deuda (retractado el hallazgo inicial).**
  > El `grep @Version=0` era superficial. Al trazar TODAS las rutas de mutación, el chat protege su estado
  > concurrente con mecanismos **válidos y, para sus patrones de acceso, preferibles** al bloqueo optimista:
  > (1) `ConversationEntity` (status/context_status/last_seq) sólo muta en `ApplyRequestStatusService` vía
  > `findByRequestIdForUpdate` = **SELECT … FOR UPDATE (bloqueo pesimista)** antes de mutar en la misma
  > transacción; la creación usa **UNIQUE + `ConversationAlreadyExistsException`**. (2) `ParticipantEntity`
  > (`last_read_seq`) sólo se actualiza con `advanceReadPointer` = **UPDATE condicional monótono**
  > (`… and lastReadSeq < :seq`), atómico y sin read-modify-write (un bulk `@Modifying` **ignora `@Version`**
  > de todos modos). (3) `UserDirectoryEntity` es una **proyección event-sourced** (upsert last-writer-wins
  > alimentada por `USER_REGISTERED/UPDATED`); `@Version` no es la herramienta (lo sería el guardado por
  > `occurredAt`). `MessageEntity` es append-only. **Conclusión:** añadir `@Version` sería redundante y
  > potencialmente contraproducente (mezcla con el lock pesimista; drift en bulk updates) y exigiría cambiar
  > el esquema de otro equipo sin beneficio → **NO se añade**. La convención **B16** se cumple en espíritu
  > (estado concurrente controlado) mediante otro mecanismo. Pendiente futuro ya registrado: cuando
  > `identity-service` asuma la emisión de tokens, portar `@StrongPassword` + verificación de correo + claim
  > `email_verified`.

- **M43 — Endurecimiento de la sesión/refresh contra robo de cookie (mejora futura).** La cookie de refresh
  ya es `HttpOnly; SameSite=Strict; Secure(prod); Path=/api/v1/auth` + rotación + detección de reuso
  (revoca la familia) — inmune a robo por XSS; el riesgo residual es malware/acceso local y la **ventana de
  reuso** (mientras el ladrón usa el refresh y el legítimo no refresca). Opciones a evaluar: **token binding**
  (atar el refresh a huella de dispositivo/IP), **DPoP / mTLS de cliente** (prueba criptográfica de posesión),
  **alertas por geolocalización/cambio de dispositivo**, **rotación más agresiva**. Complementa M29 (backoff
  por cuenta + MFA de admins). No urgente pre-prod; el modelo actual es estándar.

- **M44 — Unificar el formato de error del sistema hacia RFC 9457 (Problem Details), el estándar que ya
  sigue el chat.** Hoy conviven dos formas (ambas aceptadas, guía §4.4): el **shape 4.4 custom**
  (`{status, error, code, message, correlationId}`, `application/json`) en monolito/gateway/notif, y
  **RFC 9457** (`{type, title, status, code, trace_id}`, `application/problem+json`) en el chat. RFC 9457 es
  un **estándar IETF**; el 4.4 es bespoke. Deuda (dirección preferida del usuario, 2026-11-22): **converger
  todo el sistema a RFC 9457** y retirar el shape custom, para tener **un solo estándar** en vez de dos.
  Alcance: migrar `ErrorResponse` (monolito/notif) y los escritores de error del gateway
  (`GatewayErrorWriter`/entry-point/handlers) a Problem Details; actualizar el contrato §4.4, los contract
  tests (T6.21) y el frontend (`api.js` ya maneja ambas formas, así que el cambio es de backend). Mantener
  el `code` estable como invariante. Complementa el ajuste blando de valores de `code` transversales (M42).

- **M45 — Deuda de lint del frontend (~22 errores).** `npm run lint` (eslint flat config) falla con ~22
  errores pre-existentes, sobre todo **`react-hooks/set-state-in-effect`** (15: `setState` síncrono dentro de
  `useEffect`, patrón usado en varias páginas) + `react-hooks/immutability`, más ~13 warnings
  (`exhaustive-deps`). **No son regresión**; los destapó el gate de CI (T6.22). **CI (2026-11-23):** el job del
  frontend corre `lint` como **advisory (no bloquea)** y gatea con **`build`** (que pasa). **Arreglado de paso:**
  el `no-undef 'process'` (3 ocurrencias en `App`/`ErrorPage`/`ErrorBoundary`) — `process.env.NODE_ENV` no
  existe en el navegador con Vite y estaba justo en los componentes de error (riesgo de doble fallo/pantalla en
  blanco); migrado a `import.meta.env.DEV`. **Progreso 2026-11-23 (Fase A, quick wins):** eliminados todos los
  `no-unused-vars` (`Hero`, `ProfilePage` catch + estado `offererProfile` write-only) y el
  `react-hooks/immutability` de `ProfilePage` (se movió `reverseGeocode` antes de su efecto → se resolvió el
  "accessed before declared"; como ese efecto hace `setGeoLoading` síncrono, quedó reclasificado como un
  `set-state-in-effect` normal, que se limpiará con M46). Lint: **19→16 errores** (los 16 restantes son TODOS
  `react-hooks/set-state-in-effect`) + 13 warnings `exhaustive-deps`. **Pendiente = M46:** migrar el
  data-fetching a un hook/TanStack Query elimina los 16 `set-state-in-effect` + los `exhaustive-deps` por
  construcción. Backlog frontend consolidado en §2.4.1.

- **M46 — Abstracción de data-fetching del frontend (raíz de la deuda de lint M45).** La mayoría de los
  errores/warnings de lint vienen de un mismo patrón: **cada página hace el `fetch` directamente dentro de un
  `useEffect` y llama `setState`** (el stack es `fetch` plano, sin axios ni React Query). La regla nueva
  `react-hooks/set-state-in-effect` marca ~15 casos y `exhaustive-deps` ~13 (en ~13 páginas: dashboards,
  history, requests, search, profile, availability, reports…). Suprimir la regla línea a línea **no** es
  arreglo. **Fix escalable (recomendado):** un **hook compartido de fetching** —`useApi`/`useResource` que
  devuelva `{data, loading, error, reload}` y encapsule loading/error/`setState` **fuera** del componente— o
  adoptar **SWR/React Query** (ligero). Resuelve ambas reglas **por construcción** y unifica el manejo de
  carga/error/reintento en todas las páginas (mejora de mantenibilidad y escalado, no solo "callar el lint").
  Refactor mediano → hacerlo deliberadamente página por página. **Fuera de esta deuda (se arregla ya):**
  `no-unused-vars`, el `react-hooks/immutability` puntual de `ProfilePage`, y los sync de estado simples. Los
  `no-unused-vars` de `RequestServicePage` se resolvieron **borrando** la página (F4, 2026-11-23).
  **Decisión 2026-11-23: TanStack Query (React Query v5)** — es *estado de servidor*, NO una lib de estado de
  cliente (no contradice "sin Redux/Context"); da caché, dedup y revalidación. Se monta sobre `api.js` (los
  fetchers), así el **refresh de 401 se conserva** (el fetcher lo hace); su `retry` se configura para saltar
  401/403. **Progreso:** (1) instalado `@tanstack/react-query@5.108.3` + `QueryClientProvider` en `main.jsx`
  (`app/queryClient.js`, `retry` 401/403 off, `staleTime` 30s). (2) **`SearchPage` migrada como referencia:**
  categorías + búsqueda/paginación pasan a `useQuery` (queryKey = filtros + página ⇒ refetch automático;
  `setPage` en la paginación; reset a página 0 al cambiar filtros; rama de error en el render). Elimina su
  `set-state-in-effect` de fetch + 2 `exhaustive-deps`. **Lint 16→14 errores, 13→11 warnings; build verde**
  (verificado por build+lint, **falta smoke test manual** de búsqueda/paginación/filtros). El sync URL↔estado
  de `SearchPage` **también se resolvió** (2026-11-23): `nameQuery`/`activeCatId`/`offererIdFilter` se
  **derivan de `searchParams`** en render (URL = fuente única; sin estado ni efecto de sync; `setPage(0)` en
  los handlers), eliminando el último `set-state-in-effect`. **`SearchPage` queda en 0 problemas de lint.**
  **Migración en lote (2026-11-23), mismo patrón `useQuery`:** `ClientDashboardPage`, `ClientHistoryPage`,
  `OffererHistoryPage`, `MyReportsPage` (`enabled:!!userId` + `select`), `ClientRequestsPage` +
  `OffererRequestsPage` (filtro+paginación; optimistas de cancel/confirm/reschedule → `refetch()`),
  `ReschedulesPage` + `OffererReschedulesPage` (el `Promise.all` de pending+history → **una** `useQuery` que
  devuelve ambos; accept/reject/cancel → `refetch()`), `OffererDashboardPage` (solicitudes activas; acciones →
  `refetch()`), `AdminUsersPage` (queryKey = filtros+page; ban/baja/crear/editar → `refetch()`), y
  `OffererProfilePage` (su sync de estado del avatar del navbar pasó a **derivarse en render**, no efecto).
  **Lint: 19 → 3 errores, 9 → 7 warnings; build verde** en cada lote (verificado por build+lint; **falta smoke
  test manual** de cada página migrada). Commits `3e13966`…`149d0de` en `api-gateway`.
  **Los 3 errores restantes (seed/sync de estado editable) — CERRADOS (2026-11-23, opción (b) refactor,
  elegida por el usuario).** No eran data-fetching de lista sino *estado editable sembrado desde un dato
  externo*, donde `useQuery` no elimina el `setState` en efecto; se resolvieron sin suprimir la regla:
  • **`AvailabilityPage` (era :164):** disponibilidad por servicio → **overlay/diff sobre `useQuery`**. El dato
  del servidor vive en la query (`['service-availability', selectedServiceId]`, `enabled`); `serviceEdits`
  (`{serviceId, schedule}`) guarda **sólo** la copia en edición y a qué servicio pertenece; `serviceSchedule`
  (y `initialServiceSlots`) se **derivan** (overlay si hay ediciones del servicio activo, si no el dato del
  servidor). Guardar/aplicar-plantilla → `setServiceEdits(null)` + `refetch()`. Las ediciones se descartan al
  cambiar de servicio por construcción (el `serviceId` del overlay deja de coincidir). *Nota de comportamiento:*
  volver a un servicio con ediciones sin guardar ahora las conserva (antes re-leía del backend); aceptable.
  • **`ProfilePage` / `AddressModal` (eran :40 y :74):** patrón *"no necesitas un efecto"*. El seed del form
  desde `editedAddress` pasó a **`defaultValues` de react-hook-form + inicializador perezoso de `useState`**
  (el modal se re-monta por apertura, así que el montaje ya trae los valores correctos; se eliminó `reset()`
  del efecto). El *reverse-geocoding* se dispara **desde el evento** (clic en el mapa / arrastre del marcador /
  "usar mi ubicación"), no desde un efecto que observa `location`. *Nota de comportamiento:* al **editar** una
  dirección ya guardada ya **no** se re-geocodifica en el montaje (conserva su texto; probablemente mejor).
  **Lint: 0 errores** (quedan **5 warnings `react-hooks/exhaustive-deps`** preexistentes: `ProfilePage:371/384`,
  `ClientSchedulePage:75`, `OffererServicesPage:247`, `ServiceDetailPage:98` — advisory, cleanup aparte).
  **CI: el step `lint` se volvió BLOQUEANTE** (se quitó `continue-on-error`; `eslint` falla el gate ante
  cualquier ERROR nuevo, las warnings siguen advisory). Commits `149d0de`…(este lote) en `api-gateway`.
  **PENDIENTE (bloqueante antes de cerrar M46):** smoke test manual en runtime de TODAS las páginas migradas —
  en especial las dos con cambio de comportamiento (editar disponibilidad por servicio; editar/crear dirección
  con el mapa). Verificado sólo por build+lint.
  **Smoke test ejecutado (2026-11-24, stack docker local):** flujos A/B/C verificados manualmente por el
  usuario; M46 queda **validado en runtime**. Se levantó el stack completo (gateway+backend+mysql+redis-coord+
  frontend); gotchas del entorno: el `.env` estaba pre-ES256 (hubo que generar par EC P-256), faltaban 3
  passwords de Redis, y el rate limiter en frío devolvía 429/500 (se desactivó `RATE_LIMIT_ENABLED` solo para
  la prueba). El smoke destapó varios bugs de UX **pre-existentes** (no de M46), corregidos aparte (ver M47).

- **M47 — Correcciones de UX del smoke test + switcher de rol (IMPLEMENTADO 2026-11-24).** Hallazgos del smoke
  test manual, todos **pre-existentes** (no regresiones de M46), resueltos:
  • **Contraseña ver/ocultar:** componente reutilizable `PasswordInput` (icono `eyeOff`) en **todos** los
  campos (login, registro, restablecer, perfil, crear usuario admin). Cambiar contraseña revoca la sesión
  (min_iat) → ahora cierra sesión y redirige a `/login` con aviso (antes dejaba al usuario hasta un 401 seco).
  • **Mapa (Leaflet):** `shared/leafletIcon.js` reconfigura el icono por defecto (Vite lo mostraba como imagen
  rota) en Perfil y Registro; `RecenterMap` robusto (el `flyTo` en el montaje del modal con tamaño 0 lanzaba y
  el error subía al Error Boundary → "error inesperado"): difiere + `invalidateSize`+`setView` + try/catch.
  • **Servicio/disponibilidad:** icono de caneca al borrar franja; hora de solicitud con `<input type=time>`
  libre; nombres de día correctos (0=Domingo) y rango en AM/PM (quitado "Día 0").
  • **Switcher de rol (CLIENT/OFFERER/ADMIN):** nuevo concepto **rol activo** persistido (`getActiveRole`/
  `setActiveRole`) que decide el menú de las páginas compartidas (`navForActiveRole`); componente reutilizable
  `RoleSwitcher` en el `Sidebar` y el `AdminSidebar` (CLIENT/OFFERER cambian el modo del shell, ADMIN salta a
  su área propia; solo con 2+ roles). Los paneles fijan el rol activo al entrar. Se retiró "Buscar servicios"
  del menú de oferente. Commits `fde82db` (backend logging), `b227fbf` (frontend) en `api-gateway`.
  **Nota menor abierta:** un usuario **solo-ADMIN** en una página compartida ve el menú de cliente por defecto
  (cosmético, preexistente). **Backend:** el `GlobalExceptionHandler` ahora **loguea los 500 inesperados** con
  stack+correlationId (antes se tragaban en silencio).

- **M48 — Validación de auto-solicitud (RESUELTO 2026-11-24).** Un usuario con rol dual podía crear una
  `ServiceRequest` sobre **su propio servicio** (clientId == offererId del servicio). Añadida la guarda en
  `ServiceRequestCommandService.createRequest` (tras `findById`): `service.offererId() == command.clientId()`
  → `BusinessRuleException` (**400** `BUSINESS_RULE`, "No puedes solicitar tu propio servicio"). Verificado
  e2e (auto-solicitud → 400; cliente distinto pasa la guarda). Commit en `api-gateway`.

- **M49 — Extender React Query como patrón por defecto del estado de servidor (CERRADO 2026-11-25).** Hoy
  `@tanstack/react-query` se usa **selectivamente** (12 páginas de listas/lectura migradas en M46); ~16 páginas
  siguen con `useEffect`+fetch y **ninguna** acción usa `useMutation` (hacen `refetch()` manual). Plan por
  valor: (a) **datos compartidos** — una query de `me/profile` (se re-pide en muchas páginas) y los
  **contadores de no-leídos** de notificaciones/chat (hoy `setInterval` cada 30 s a mano en `DashboardLayout`)
  → `refetchInterval` + caché compartida; (b) **`useMutation` + `invalidateQueries`** en las acciones
  (cancel/accept/reschedule/ban/crear) en vez del `refetch()` manual; (c) resto de páginas de lectura (Profile,
  ServiceDetail, RequestDetail, Admin) → también elimina las **5 warnings `exhaustive-deps`** restantes.
  Adoptarlo como default para páginas nuevas; migración oportunista, no big-bang.
  **Progreso M49 (2026-11-24/25) — prácticamente COMPLETO:**
  • **Datos compartidos:** polling de no-leídos del `DashboardLayout` → `useQuery`+`refetchInterval`; hook
  compartido `useMyProfile` (adoptado en dashboards y OffererServices).
  • **Acciones → `useMutation` + optimista:** ClientRequests (plantilla), ClientDashboard, OffererDashboard,
  Reschedules (cliente/oferente), OffererSchedule, OffererServices (CRUD), y las acciones de NotificationsPage.
  • **Lecturas → `useQuery`:** ClientSchedule, ServiceDetail, HomePage, OffererSchedule, AdminDashboard,
  AdminReports, Notifications (paginada), RequestDetail (compuesta), OffererProfile, OffererServices,
  ProfilePage (direcciones compartidas + overlay editable del perfil oferente).
  • **Consistencia:** selectores de hora de reprogramar/proponer → `input type=time`.
  • **Resultado: lint del frontend 0 errores y 0 warnings (100% limpio).** Ya se puede subir
  `react-hooks/exhaustive-deps` a *error* en la config de eslint para blindar contra regresiones.
  • **Decisión: el chat (ConversationView/MessagesPage) QUEDA EXCLUIDO de M49 (2026-11-25).** No es el
  antipatrón que M49 ataca ("fetch-en-efecto que solo se muestra"): es **estado de tiempo real**. Los mensajes
  llegan por **WebSocket** (`onMessage → setMessages(merge)`), hay **envío optimista con cola de pendientes**
  (sending/enviado/fallido), **scroll infinito por cursor** y `bump` para actualizar la lista en vivo. Su
  `useEffect` inicial **siembra estado local que luego vive mutado por el WS** — eso es legítimamente estado
  local, no estado de servidor cacheable.
    - *Rendimiento:* no gana nada. El cuello es el WebSocket y el render, no el fetch; y la caché de RQ aporta
    poco con datos tan volátiles (se invalidan casi tan seguido como se actualizan). El único beneficio sería
    menor (mostrar mensajes cacheados al reabrir una conversación).
    - *Calidad:* `useInfiniteQuery` + `setQueryData` (patrón RQ para WS) sería algo más limpio en la paginación
    y la carga inicial, **pero el núcleo custom se mantiene igual** (cola de envío optimista + `mergeMessages`/
    dedup por `seq`), así que la ganancia es marginal y no justifica el riesgo de reescribir realtime (orden de
    mensajes, duplicados, scroll) — más aún sin poder smoke-testearlo (chat-service no levantado). El chat **ya
    pasa el lint** (incluido `exhaustive-deps` en error), así que no hay deuda de lint que lo empuje.
    - *Reconsiderar solo si:* el chat crece mucho (más features/devs y la consistencia pesa) o se quiere
    explícitamente el "instantáneo al reabrir"; en ese caso, con el chat-service arriba para verificar.
  • **AdminServices/AdminFeedback** tampoco son objetivos (ya buscan por acción del usuario, no fetch-en-efecto).
  **Con el chat excluido y justificado, M49 queda CERRADO.**

- **M50 — Hallazgos del smoke test de acciones (2026-11-24).**
  • **Reprogramación libre del cliente fuera de disponibilidad (RESUELTO, backend).** `rescheduleRequest` no
  validaba disponibilidad; añadido `checkServiceAvailability`. El flujo de propuesta del oferente
  (`acceptProposal`) es independiente y sigue pudiendo salirse (por diseño). Verificado e2e (fuera→400,
  dentro→201). Commit en `api-gateway`.
  • **Error intermitente al cancelar (REVISADO, sin acción).** No se reproduce como error del servidor: un
  cancel limpio devuelve 204, **0 `500` en el log** (que ahora se registran), rate limiting off, y el código
  optimista solo toca la caché del cliente. Hipótesis: borde de expiración del access token (15 min) →
  401+refresh+retry; transitorio. Si recurre con error real del servidor, el logging del handler lo capturará.

### 6.6 Adopción de Redis (sustrato de coordinación) — decisiones y aplazamientos (2026-10-10)

> **Fuente de verdad detallada:** `documents/software-architecture/redis/guia-redis-implementacion.md` (guía dedicada, 9 fases,
> registro de decisiones tipo ADR). Esta sección es el **resumen + tracker de aplazamientos**, para no
> perder de vista lo postergado. Resuelve la **deuda #1 (M4)** y, por fases, **#6/M13** y **M34**.

> **Estado de implementación (rama `redis`):** Fase 0 (fundamentos) ✅ · Fase 1 (entorno local seguro:
> `redis-coord` + ACL + health por PING) ✅ verificada en runtime · **Fase 2 (lock distribuido) ✅**:
> interfaz `DistributedLock`/`LockHandle` + `RedisDistributedLock` (protocolo propio, scripts Lua
> `lock_acquire`/`_fenced`/`release`/`renew`), los **6 `@Scheduled` envueltos**, prueba de exclusión mutua
> con Testcontainers, `protocolo-lock.md` escrito y las 6 claves `lock:{sched:...}` en el catálogo. Con esto
> la **deuda #1 queda resuelta**: el monolito puede correr en ≥2 instancias sin doble ejecución de los
> schedulers.
>
> **Fase 3 (rate limiting distribuido, #6/M13) ✅ (2026-10-11):** interfaz `RateLimiter` +
> `RedisRateLimiter` sobre `redis-coord` con **dos algoritmos Lua** — token bucket (techo global
> `api-default`) y **ventana deslizante** (auth/costosos). **Bucket4j eliminado** (contador local → clave
> `rl:v1:{...}` compartida). Dos niveles: (1) `GlobalRateLimitFilter` tras el JWT, por user/IP; (2)
> `@RateLimit` + interceptor en endpoints 🔴 (requests/propuestas que notifican, subidas multipart,
> geocoding) + stats. Auth migrado (login/registro/reset) con el sujeto estandarizado **D-09** (correo solo
> en reset; login sin correo → evita DoS de bloqueo) y endurecido el XFF (`forward-headers-strategy=native`).
> **D-07 mixto** (login OPEN; registro/reset/costosos CLOSED) + **compensación 1a**: si Redis cae, las
> notificaciones externas se difieren (`CoordinationAvailability` → FAILED → las reenvía el retry scheduler
> al recuperarse). Con esto la **deuda #6 queda resuelta** (superficie de auth + techo global + 🔴).
> Verificado e2e (login 429 al 11º, stats 429 al 31º, claves `rl:*` en `redis-coord`). ACL ampliado
> (`+time` + comandos ZSET). Pendientes menores completados (search/report-create/account-security
> anotados, commit `4c9ce35`).
>
> **Fase 4 (resiliencia) ✅ (2026-10-11):** circuit breaker **Resilience4j** (`resilience4j-spring-boot3`
> 2.3.0) sobre `redis-coord`. (1) **Timeouts diferenciados**: `coordHotRedisTemplate` con
> `hot-command-timeout=300ms` para el rate limit (hot-path de cada petición); el lock de schedulers sigue
> en 2s (background). (2) **Una** instancia de breaker `redis-coord` compartida por `RedisRateLimiter` y
> `RedisDistributedLock` (al abrir → `CallNotPermittedException` → modo de fallo D-07/D-08 al instante, sin
> esperar el timeout). Config 100% en `application.yaml` (`resilience4j.circuitbreaker.*`:
> COUNT_BASED/20, min-calls 10, failure 50%, slow-call 300ms/80%, open 10s, half-open 3). (3)
> `register-health-indicator=false` a propósito (breaker abierto = degradado-pero-OK; no debe sacar la
> instancia del balanceador → se observará por métrica en Fase 5). (4) **La app arranca con `redis-coord`
> caído** (conexión lazy), degradada. **Bucket4j eliminado** del `pom`. Verificado e2e con `docker pause`
> (Redis colgado): primeras req ~650ms (2×300ms), breaker abre, resto fast-fail ~20ms, todas 401 (OPEN
> sigue sirviendo); al recuperar, 429 vuelve a aplicar; arranque con Redis detenido OK.
>
> **Fase 5 (observabilidad + pruebas) ✅ COMPLETADA (slice A 2026-10-11 + cierre 2026-12-14):**
> - *Lado aplicación (slice A):* `/actuator/prometheus` en puerto de management separado (`9090`, no publicado al host),
>   métricas `ratelimit.decision`, `resilience4j.circuitbreaker.*`, `redis.lock.acquire`/`renew`/`release` y
>   **`redis.lock.held`** (Timer, §3.5). Pruebas de contrato Lua, concurrencia y métricas con Testcontainers (`redis:8.2-alpine`)
>   ejecutándose en CI (`.github/workflows/ci.yml`).
> - *Observabilidad externa (cierre 2026-12-14, D-18, integrado sin duplicados):* `redis-exporter` (`oliver006/redis_exporter:v1.66.0-alpine`,
>   usuario ACL `monitor`, red interna `serviya-redis-net`, sin puertos al host) en `infra/redis/docker-compose.redis.yml`;
>   Prometheus existente (`docker-compose.yml`, conectado a `default` + `redis-net` y corregido el mount de `prometheus-alerts.yml`)
>   scrapeando `redis-exporter:9121` (`job=redis-coord`, `redis_up=1`); grupo de alertas `serviya-redis` (7 reglas) añadido en
>   `prometheus-alerts.yml`; dashboard auto-provisionado `documents/microservicios/observability/dashboards/serviya-redis.json` en Grafana.
>
> **Fase 6 (caché sobre `redis-cache`) ✅ COMPLETADA (2026-12-14):**
> - *Infraestructura (D-12 / D-13):* `infra/redis/conf/cache.conf` (`allkeys-lfu`, sin persistencia), `infra/redis/acl/users.cache.acl.tpl`
>   (usuario `svc-serviya-cache` restringido a `~cache:serviya:*`, sin `KEYS`), servicio `redis-cache` (`read_only`, `tmpfs /data`,
>   sin `ports:`) + `redis-cache-exporter` en `infra/redis/docker-compose.redis.yml` y job `redis-cache` en `prometheus.yml`.
> - *Aplicación (D-10):* `shared/cache/RedisCacheConfig` + `CacheSpec` (patrón modular que pasa `ModuleBoundaryTest`),
>   `RedisCacheManager` con prefijo `cache:serviya:v1:` (`REDIS_CACHE_KEY_VERSION`), serialización JSON tipada sin `@class`
>   (`FAIL_ON_UNKNOWN_PROPERTIES=false`), TTL con jitter ±10 %, `BatchStrategies.scan(1000)`, estadísticas habilitadas,
>   `GracefulCacheErrorHandler` (degrada a BD si `redis-cache` cae) y health por `PING` (`redisCacheHealthIndicator`).
> - *Primeros cachés:* `platform-stats` (5m ± 10 %) y `categories` (30m ± 10 %, `@CacheEvict` al crear categoría). Verificado
>   con `RedisCacheConfigTest` (5/5), `ModuleBoundaryTest` y `ServiyaApplicationTests` (15/15 verdes) + smoke en vivo.
> **Siguiente: Fase 7** (endurecimiento para producción: TLS, gestor de secretos, backups RDB, tuning de host y runbooks).
>
> **Merge `main` → `redis` (2026-10-11):** integrados los 46 commits de `main` (fixes B1–B15, F01). 3
> conflictos resueltos (2 schedulers + `application.yaml`) + 6 archivos auto-mergeados. **Decisión B9:** se
> eliminó **ShedLock** (deps, `ShedLockConfig`, `@SchedulerLock`, tabla `shedlock`) y B9 queda resuelto por
> el **lock propio sobre `redis-coord`** (ADR D-04, no dos sistemas de lock). De `main` se conservaron sus
> endurecimientos (`include-stacktrace/message: never` B11, geocoding B12, @Version B10, unique B8, etc.).
> Suite tras merge: **377 tests, 0 failures, 3 errors ambientales** (contextLoads=BD; Pii×2=`ENCRYPTION_KEY`
> débil, ver **M38** — pasa con clave fuerte). Rama `redis` **pusheada** a `origin/redis`.
> **Fix de esquema durante el smoke test (bug de main/B8):** `reschedule_proposals.pending_request_id` era
> columna generada **STORED** cuya base (`request_id`) tiene FK `ON DELETE CASCADE` → MySQL lo rechaza
> (ERROR 1215, falla el reseed limpio). Cambiado a **VIRTUAL** (conserva CASCADE + la UNIQUE de B8).
> Smoke test: MySQL siembra el schema mergeado OK; backend bloqueado solo por `JWT_SECRET` débil (M38).

**Decisión:** adoptar Redis como sustrato de coordinación, en modalidad **Vía B (slice mínimo)**: solo
`redis-coord` + una interfaz `DistributedLock` (**protocolo propio** `SET NX PX` + Lua, **D-04 = Opción
B**) para envolver los **6 `@Scheduled`** (requests ×4, reintento de notificaciones, limpieza de
reset-tokens) → habilita el despliegue en **≥2 instancias** sin doble ejecución.

- **ShedLock descartado** a favor de un único sistema de locking coherente (ver guía §2.1).
- **Fencing token** no se usa en los schedulers (idempotentes); la API lo expone para secciones críticas
  por-entidad futuras (p. ej. **B8** — propuestas PENDING duplicadas).
- **Versiones:** Spring Boot 3.5.5 gestiona `spring-boot-starter-data-redis` (Lettuce 6.5.x, Java 21 OK);
  Redis server **`redis:8.2-alpine`** (patch exacto a fijar al implementar; **D-02 PENDIENTE**).
- **Secretos:** `.env` local (**D-14** local DECIDIDO); gestor de prod PENDIENTE.

**Aplazado para fases posteriores (tracker):** `redis-cache` + caché M34 (Fase 6); ~~rate limiting
distribuido **#6/M13** (Fase 3)~~ ✅; ~~resiliencia/circuit breaker (Fase 4)~~ ✅; observabilidad del lado
de la app (Fase 5, slice A) ✅ — **observabilidad externa diferida** (`redis_exporter`/Prometheus/Grafana/
dashboards/alertas + CI → Fase 7); TLS +
secretos de prod + backups + runbooks + **Actuator en puerto de management separado y no publicado**
(Fase 7 — el puerto separado **ya se adelantó en Fase 5** (9090 no publicado); en Fase 1 el grupo de health
`redis` quedó en `show-details: when_authorized` para no filtrar detalles por el 8080 público); alta disponibilidad Sentinel/Cluster/gestionado
(Fase 8); interop multilenguaje (Fase 9); fencing token / columna `version` en tablas (al proteger una
sección crítica por-entidad). **Detalle y mapeo por fase en la guía §2.1.**

---

## 7. Plan de migración a microservicios

> Enfoque acordado: **gradual, priorizando viabilidad, factibilidad y facilidad**. Se apoya en el
> grafo de acoplamiento (§3.3) y en las mejoras fundacionales (§6.1). Patrón rector:
> **Strangler Fig** (estrangulamiento) sobre un **monolito modular endurecido** — nada de reescritura.

### 7.0 Marco de decisión (requisito de entrega)

**El modelo de microservicios con un API gateway que se comunica con todos los microservicios es un
REQUISITO de la nueva fase del proyecto, no una opción.** Por tanto la separación **se hará completa**:
todos los servicios detrás del gateway. El driver aquí es el **requisito de entrega**, y eso resuelve
la pregunta del "si"; la ingeniería se concentra en el **"cómo"**, para que el resultado no degrade en
un **monolito distribuido** (el peor de los mundos: la complejidad de red sin la independencia real):

- **Fase 0 (§7.2) primero o en paralelo, nunca después.** Endurecer las fronteras del monolito —quitar
  el acceso a persistencia ajena (§3.3), convertir las transacciones cross-módulo en sagas, meter el
  outbox, arreglar autorización y concurrencia— **antes** de cortar. Partir sobre el acoplamiento actual
  reproduce esos problemas convertidos en fallos de red, mucho más caros.
- **Grano grueso (§7.3).** El clúster `catalog` (`profiles`+`services`) viaja como **una sola unidad**;
  sub-dividirlo sería el monolito distribuido de manual.
- **Strangler Fig por hojas (§7.4).** Empezar por `notifications`/`metrics` **de-riska** el gateway, el
  bus de eventos y la operación distribuida antes de tocar el núcleo — pero el **destino es el split
  completo**, no un alto a mitad de camino.
- **Pruebas como red de seguridad (M24).** Sin tests de integración/contrato, el estrangulamiento es a
  ciegas (hoy la cobertura de integración es casi nula, §3.7).

> Clave: **la Fase 0 no es "en vez de" microservicios; es lo que hace que el split sea viable.** Su
> trabajo se reutiliza al 100 % en la separación y además deja el sistema sano desde el día 1.

### 7.1 Principios rectores

1. **Monolito modular endurecido primero.** Convertir las fronteras de módulo actuales en fronteras
   duras (sin acceso a persistencia ajena, sin transacciones cross-módulo) **dentro** del monolito.
   Si eso se logra, el 80 % del trabajo de microservicios ya está hecho y el split se vuelve mecánico.
2. **Grano grueso.** Pocos servicios grandes, no nano-servicios. El clúster `profiles`+`services`
   **viaja junto** (§3.3): partirlo sería un monolito distribuido.
3. **Datos por servicio.** Cada servicio dueño de sus tablas; lo que hoy es un `JOIN`/FK cruzando
   módulos se vuelve llamada a API o **réplica de datos vía eventos**.
4. **Event-driven donde ya lo es.** Métricas y notificaciones ya consumen eventos → son la cabeza de
   playa natural, una vez que los eventos salgan del proceso (outbox + broker).
5. **Contratos explícitos.** Nada de compartir entidades de dominio entre servicios; DTOs/esquemas
   versionados (anti-corruption layer).

### 7.2 Fase 0 — Endurecer el monolito modular (prerrequisito, aporta valor por sí sola)

> Es la fase **más importante y la de mayor ROI**. Todo esto es valioso aunque nunca se migre.

| Paso | Mejora (§6) | Resuelve |
|---|---|---|
| Autorización centralizada (method security + propiedad) | M1 | B1–B4, B14 (clase IDOR) |
| Bloqueo optimista `@Version` + contadores atómicos | M2 | B7, B8, B10 |
| **Transactional Outbox + consumidores idempotentes** | M3 | fiabilidad de eventos; **base del bus** |
| Lock distribuido para `@Scheduled` | M4 | B9 (habilita >1 instancia) |
| Almacenamiento de objetos externo (puerto `FileStoragePort`) | M5 | estado compartible |
| Secretos sin defaults + perfiles dev/prod | M6 | B6, B11 |
| **Prohibir acceso a persistencia/infra ajena; introducir APIs de consulta entre módulos** | M8 | desacopla el grafo §3.3 |
| **Sagas/compensación para flujos cross-módulo** (borrado de cuenta, moderación, revocación de rol) | M9 | transacciones distribuidas |
| Read-models para lecturas compuestas pesadas | M7 | N+1, costura de lectura |
| Observabilidad (logs estructurados, métricas, trazas) | M11 | operar un sistema distribuido |

**Hito de salida de Fase 0:** el monolito corre en **≥2 instancias** sin duplicar trabajo
(schedulers con lock, estado fuera del disco, eventos fiables), con autorización correcta y sin que
ningún módulo toque la persistencia de otro. **Si no se llega aquí, no se empieza a partir.**

#### 7.2.1 Contratos entre módulos (M8) — Incrementos 1–4 (2026-11-08)

Primer paso ejecutable de M8: convertir las fronteras de módulo en contratos explícitos y congelar la
deuda actual como **ratchet** para que no crezca mientras se paga.

- **`ModuleBoundaryTest`** (ArchUnit, 9 comprobaciones): ningún módulo importa `infrastructure`,
  `application.ports.output` ni `domain` de otro; `shared` no conoce módulos de negocio; los paquetes
  `.api` son puros; `domain`/`application` respetan las capas hexagonales.
- **Convención**: cada módulo publica `com.parosurvivors.serviya.<módulo>.api` (interfaces + DTOs
  `record`); la implementación es una fachada en `<módulo>.application.api` que delega en los casos
  de uso existentes. Los enums que cruzan fronteras viajan como `String`; los tags como `boolean`.
- **Contratos definidos**: `shared.contract` (`PageResult`, `Roles`), `notifications.api`
  (`Channel`, `NotificationCommand`, `NotificationCommandApi`) y `users.api`
  (`UserQueryApi`, `UserCommandApi`, `UserContactApi`).
- **Contratos de eventos**: `RequestStatusChangedEvent` usa `String`; `TagRef` usa
  `(Long tagId, boolean positive)`. Se eliminan las dependencias de `shared` hacia
  `requests.domain` y `feedback.domain`; `metrics` deja de importar `requests.domain`.
- **Baseline ArchUnit**: 451 → **272** violaciones congeladas (shared 24→0, domain 326→234,
  persistence 64→8, infrastructure 37→30). Las reglas nuevas sí fallan ante una violación nueva.
- **Incremento 2A (catalog)**: añadidos `profiles.api` (`ProfileQueryApi`, `ProfileCommandApi`) y
  `services.api` (`ServiceQueryApi`, `ServiceCommandApi`), con lecturas por lote
  (`findProfiles`, `findByIds`). El resumen del oferente no incluye rating (lo compone
  `metrics.api`) y no se expone `ServiceDetail`.
- **Incremento 2B (`requests` → catalog)**: `requests` ya no importa `profiles`/`services`
  `domain` ni `application.ports.output`; usa `ProfileQueryApi` y `ServiceQueryApi`. Se
  reemplazaron los 6 puertos de persistencia ajenos y se adaptaron los tests de command/query/
  reschedule. El baseline bajó de **414 a 316**.
- **Incremento 3 (workflow contracts)**: añadidos `requests.api` (`RequestQueryApi`,
  `RequestCommandApi`), `feedback.api` (`FeedbackQueryApi`, `FeedbackCommandApi`) y
  `metrics.api` (`MetricsQueryApi`) con DTOs propios y fachadas. No exponen vistas compuestas:
  admin/BFF compone nombres, servicio y categoría. El baseline sigue en **316**.
- **Migración `feedback` → `requests.api`**: reemplazados `ServiceRequestReadPort` y
  `ServiceRequest` por `RequestQueryApi`/`RequestSnapshot`; tests nuevos de feedback.
  Baseline **316 → 294**.
- **Migración `users` → `profiles.api`**: `AccountController` usa `ProfileQueryApi` en lugar de
  `UserProfileRepository`. Baseline **294 → 287**.
- **Módulo `statistics`**: `PlatformStatsRepository`/controller salen de `shared` y componen con
  `users.api`, `requests.api`, `feedback.api` y `services.api`. Baseline **287 → 272**;
  la regla de pureza de `shared` queda absoluta (0 violaciones).
- **Incremento 4 (`reports.api`)**: añadidos `ReportQueryApi`/`ReportCommandApi` con snapshots
  propios y fachada. No expone el detalle enriquecido; el BFF compone nombres y payloads.
  Baseline sin cambios (**272**).
- **`RequestLookupApi` + gate completo**: lectura mínima de requests para feedback (rompe el ciclo
  de beans `feedback → requests → services → marketplace → feedback`); H2 + `ENCRYPTION_KEY`
  permiten correr **toda** la suite sin exclusiones. **454 tests, 0 fallos, 14 skipped**.
- **Migración `reports` → APIs públicas**: `ReportService`, `RequestReportService`,
  `ClientFeedbackReportService` y `ServiceFeedbackReportService` usan `ProfileQueryApi`,
  `RequestQueryApi`, `ServiceQueryApi`, `FeedbackQueryApi`, `UserQueryApi` y
  `NotificationCommandApi`. El detalle compuesto (nombres, título de servicio, ciudad y nombres de
  tags) se arma en el propio BFF de reports a partir de snapshots. Baseline **272 → 263**.
- **Migración `services` → `metrics.api`/`profiles.api`/`feedback.api`**: `MarketplaceService`,
  `ServiceAvailabilityService`, `ServiceController` y los mappers dejan de usar puertos y dominio
  ajenos. `ServiceDetail`/`FeedbackUser` guardan snapshots públicos. El filtro por rating se
  resuelve con `MetricsQueryApi.findServiceIdsByAverageRating`, eliminando el import de
  `ServiceMetricsEntity` en `ServiceSpecificationRepository`. Nuevo `RequestCountApi` para romper
  el ciclo `metrics → requests query → services → marketplace`. Baseline **263 → 183**.
- **Migración `metrics`/`notifications`**: `MetricsController` enriquece tags con
  `FeedbackQueryApi`; `UserRecipientEmailAdapter` usa un `UserContactApi` estrecho
  (`UserContactFacade`) que evita el ciclo
  `notifications → user API → user service → notifications`. Baseline **183 → 176**.
- **Migración `users`**: autenticación, `UserService` y borrado de cuenta usan
  `NotificationCommandApi`/`Channel`, `RequestCommandApi`/`RequestSnapshot` y
  `ProfileCommandApi`/`AddressSnapshot`. Baseline **176 → 160**.
- **Migración `profiles`**: `OffererProfileService` y `OffererPublicProfileService` usan
  `MetricsQueryApi` y `ServiceQueryApi` en lugar de puertos/dominio ajenos. Baseline **160 → 136**
  (domain 100, persistence 8, infrastructure 28, shared 0).
- **Filtros de búsqueda de `services`**: `ProfileQueryApi` expone `findUserIdsByFullName` y
  `findUserIdsWithinDistance`; `MarketplaceService` resuelve nombre y geolocalización a ids de
  oferentes y `ServiceSpecificationRepository` deja de importar `profiles.infrastructure`.
  Baseline **136 → 130** (infrastructure 28 → 22).
- **Migración `admin`**: `AdminService`, `ModerationService` y `AdminActionGuard` usan las APIs
  de users/profiles/metrics/reports/requests/services/feedback/notifications. El listado y detalle
  de usuarios y el detalle admin de solicitudes se componen en el BFF de admin con snapshots. Se
  ampliaron contratos (`getAllRoles`, `patchProfile`, búsqueda de feedback, creación de reportes de
  subtipo) y se añadieron `ReportTypes`/`ReportActions` a `shared.contract`. Baseline **130 → 0**.
- **ArchUnit sin freeze**: al llegar a 0 violaciones se eliminó `FreezingArchRule` y el
  `archunit_store`; las reglas son absolutas.
- **BFF y módulos hoja**: se creó el módulo `bff` y se movieron allí las lecturas compuestas:
  vitrina/resumen de oferente, búsqueda/detalle/listado de servicios, plantilla de disponibilidad,
  tag-metrics, métricas de cliente y métricas propias. `metrics`, `notifications`, `profiles` y
  `services` quedaron como hojas (solo `shared`); `notifications` usa un adaptador de correo en
  `config.integration` y `services` dejó de importar `profiles`/`metrics`/`feedback`.
- **Grafo acíclico**: `ModuleBoundaryTest` incorpora una matriz determinista de dependencias
  (Tarjan) y una regla de módulos hoja. El grafo ya no tiene ciclos.
- **Gate actual**: **470 tests, 0 fallos, 0 errores, 14 skipped**. No queda deuda de acoplamiento
  ni ciclos entre módulos.

> Detalle, convención completa, comandos y pendientes: `documents/arquitectura/apis-modulos.md`.

Siguiente: decidir la extracción del siguiente microservicio con fronteras y grafo ya limpios.

### 7.3 Decomposición objetivo (grano grueso)

Candidatos de servicio derivados del grafo (§3.3), agrupando lo que está fuertemente acoplado:

| Servicio | Módulos actuales | Datos (tablas) | Nota |
|---|---|---|---|
| **identity** | `users` (+ auth, roles, consent, reset) | users, roles, user_roles, consents, password_reset_tokens | Fundacional; todos dependen de él. |
| **catalog** | `profiles` **+** `services` (clúster) | user_profiles, offerer_profiles, addresses, availabilities, services, categories | Van **juntos** (acoplamiento bidireccional). |
| **requests** | `requests` | service_requests, reschedule_proposals | Máquina de estados; ya aislada en lógica. |
| **feedback** | `feedback` | *_feedback, *_feedback_tags(+catalog) | Consumidor/productor de eventos. |
| **metrics** | `metrics` | *_metrics (read-models) | Puro consumidor de eventos. |
| **notifications** | `notifications` | notifications, deliveries, channels | Hoja + integración externa (Brevo). |
| **moderation** | `reports` + `admin.ModerationService` | reports(+subtipos), report_actions | Orquesta identity/feedback/requests. |
| **gateway/BFF** | `admin` (orquestación) + API gateway | — | No es servicio de datos; orquesta y enruta. |

### 7.4 Orden de extracción (Strangler Fig, de hoja a núcleo)

1. **notifications** — la más fácil: ya es hoja + I/O externo. Requiere: recibir `notify` como
   **evento** (no llamada síncrona) y conocer el email (API a identity o réplica). Primer servicio real.
   ✅ **HECHO (2026-10-12, rama `feature/notifications-microservice`)**: outbox transaccional en el monolito →
   RabbitMQ → `notifications-service` (BD propia con Flyway, consumidor idempotente, DLQ); el correo viaja en el
   mensaje, sellado con AES-GCM; **API gateway** (Spring Cloud Gateway) levantado como fachada del
   estrangulamiento. Ver `documents/microservicios/notifications-service.md`.
2. **metrics** — puro consumidor de eventos vía el bus (M3). Su lado de lectura (hoy síncrono desde
   catalog/moderation) se sirve por API o read-model replicado.
3. **feedback** — productor/consumidor de eventos; depende de `requests` (validación) → API de consulta.
4. **catalog** (`profiles`+`services`) — el clúster, extraído como **una unidad**. Aquí se paga el
   grueso del desacople (read-models M7, contratos M8).
5. **requests** — depende hoy de la persistencia de catalog/profiles (§3.3) → se convierte en llamadas
   a catalog + datos denormalizados que ya trae en eventos.
6. **moderation** (reports+admin moderación) — penúltimo: orquesta a casi todos vía **saga** (M9).
7. **gateway/BFF** — se formaliza al final (o desde temprano como fachada del estrangulamiento):
   enruta, agrega (sustituye la composición que hoy hace `admin`/detalle de servicio) y valida el JWT.

**identity** se extrae temprano o se mantiene como núcleo compartido según convenga (todos dependen
de él; una opción pragmática es que sea el primer "núcleo" detrás del gateway).

> **Microservicio de chat (greenfield).** No es una extracción del monolito sino un servicio nuevo con BD MySQL
> propia. Diseño en `documents/microservicios/chat/` (alineado al stack real: IDs `BIGINT`, MySQL 8.4, JWT
> **ES256/JWKS** (DP-03, ver `guia-implementacion-auth.md`), exchanges `serviya.*`, Notificaciones como ejecutor puro).
> **Implementado (2026-11-09) en `backend/chat-service/`, en Java 21 + Spring Boot** (no Python/FastAPI como decía la
> guía: ver `backend/chat-service/docs/adr/0002`), con la fase 1 (MVP) completa y probada de punta a punta contra
> infraestructura real; ruta `/api/chat/**` en el gateway (REST + WebSocket `/api/chat/v1/ws`, puerto 8000). CHAT-1
> resuelto (el monolito publica los eventos, declara sus exchanges y hace backfill inicial, ver abajo); mientras falte
> el emisor ES256 real, se prueba con `backend/chat-service/dev/` (emisor de tokens de desarrollo y productor stub de
> eventos).
> **Prerrequisitos que debemos aportar nosotros** (detalle en NOTAS.txt 2026-11-06, CHAT-1..4):
> - **CHAT-1 [RESUELTO salvo backfill, 2026-12-13]:** el monolito publica al bus los eventos de dominio de
>   `requests` (`service_request.created`, `status_changed` en cada transición) y de `users`
>   (`registered/updated/suspended/reactivated/deleted`), con `*_id` `BIGINT`, vía el outbox (M3,
>   `ChatEventPublisher` → `DomainEventOutbox`). **Corrección del diagnóstico del 2026-12-14:** el
>   cableado de aplicación SÍ existía (los servicios ya llamaban a `ChatEventPublisher`); lo que faltaba
>   era la **topología**: los exchanges `serviya.requests`/`serviya.users` solo los creaba el script
>   manual `infra/rabbitmq/setup-topology.sh`, que NO está en `docker-compose`, así que en un arranque
>   normal no existían → el relay publicaba a un exchange inexistente, el confirm fallaba y las filas se
>   acumulaban en el outbox (por eso `chat_outbox_events_published_total{...message.sent}` quedaba en 0).
>   **Arreglo:** el monolito ahora declara esos exchanges él mismo (`DomainEventMessagingConfig`, igual
>   que `serviya.notifications`), así funcionan out-of-the-box. **Backfill inicial HECHO (2026-12-13):**
>   `ChatBackfillRunner` (en `config`, la raíz de composición, único punto autorizado a orquestar módulos,
>   llamando solo a sus `api`) reemite al arrancar, una sola vez (marcador en `processed_events`), el
>   estado actual: perfiles → `user.updated` (`ChatDirectoryBackfillApi`, upsert del directorio) y
>   solicitudes → `service_request.created` con su estado (`RequestConversationBackfillApi`, abre la
>   conversación) y usuarios baneados → `user.suspended` (`UserChatBackfillApi`, tras el directorio, que
>   deja los perfiles ACTIVE, para corregir a los baneados). Idempotente en el chat (upsert por userId /
>   conversación por solicitud / suspensión por userId); desactivable con `CHAT_BACKFILL_ENABLED=false`.
> - **CHAT-2 [DEUDA]:** establecer un **sobre de eventos estándar** para todo ServiYa (hoy solo existe
>   `notification.requested.v1`, con formato propio y cifrado). Encaja con el *schema registry* de §7.5.
> - **CHAT-3 [frontend]:** cliente WebSocket (reconexión/backoff/sync/estados); no hay base hoy.
> - **CHAT-4:** Notificaciones queda como **ejecutor puro**; el chat compone y emite
>   `notification.requested.v1` (contrato existente), no se le añade lógica de decisión por el chat.

### 7.5 Infraestructura transversal necesaria (cuando se parta)

- **API Gateway** (enrutado, TLS, agregación BFF) + **service discovery** + **config centralizada**.
- **Bus de eventos** (Kafka/RabbitMQ) alimentado por el **outbox** (M3); **schema registry** para
  contratos de evento versionados; consumidores **idempotentes** (clave de evento).
- **Autenticación distribuida**: validar el JWT en el gateway o en cada servicio; sustituir la
  **consulta a BD por request** (§3.1) por introspección/caché o TTL corto + refresh (evita que
  `identity` sea un cuello de botella síncrono).
- **Datos por servicio**: partir el esquema MySQL único; las FK que cruzan servicios pasan a API o a
  **réplicas por evento** (p. ej. `requests` denormaliza `client_id/offerer_id`, ya lo hace).
- **Rate limiting distribuido** (Redis, M13); **storage de objetos** (M5); **observabilidad**
  distribuida con trazas (M11).

### 7.6 Riesgos y anti-patrones a evitar

- **Monolito distribuido**: partir el clúster `catalog` o dejar llamadas síncronas en cadena → peor
  que el monolito. Mitigación: grano grueso (§7.3) + read-models (M7).
- **N+1 de red**: los N+1 de §3.4 se vuelven llamadas remotas. Resolver ANTES (read-models) de partir.
- **Consistencia eventual mal entendida**: las métricas ya son eventualmente consistentes; con broker
  hace falta idempotencia + reconciliación (M15) o los contadores derivan/duplican.
- **Sagas sin compensación**: los flujos de §3.3 (ban+resolve, borrado de cuenta) necesitan pasos de
  compensación explícitos, no "transacción distribuida".
- **Sobre-fragmentación**: resistir el impulso de un servicio por módulo; empezar por los 2–3 que
  tengan un driver real.

### 7.7 Resumen ejecutable

El destino es el **split completo con API gateway** (requisito). Secuencia recomendada para llegar
con el mínimo riesgo:

1. **Fase 0 (§7.2) — ya / en paralelo.** Obligatoria; de-riska todo y es reutilizable al 100 %.
   Incluye la estrategia de pruebas (M24), que es la red de seguridad del resto.
2. **Levantar el API gateway temprano** como fachada del estrangulamiento: al principio enruta todo al
   monolito; luego, a medida que se extraen servicios, enruta a cada uno (el gateway habla con todos).
3. **Extraer de hoja a núcleo (§7.4):** `notifications` → `metrics` → `feedback` → **`catalog`
   (como unidad)** → `requests` → `moderation`; `identity` como núcleo detrás del gateway.
4. **Destino:** todos los servicios tras el **API gateway**, comunicados por **API síncrona vía
   gateway** + **eventos** (bus con outbox e idempotencia). Datos por servicio (§7.5).

**Evitar (§7.6):** sub-dividir `catalog`; partir antes de la Fase 0; dejar cadenas de llamadas
síncronas (los N+1 de §3.4 se vuelven N+1 de red); sagas sin compensación; sobre-fragmentar.

---

## 8. Decisiones abiertas

- **[2026-10-12 · RESUELTO 2026-11-22 · = B16] Bug sistémico de `@Version` (regresión de B10)**: las entidades
  tenían `@Version` pero ningún dominio llevaba la versión; los `update` hacían
  `repository.save(mapper.toEntity(dominio))` con `version = null` y Hibernate lo trataba como entidad nueva →
  500 ("Detached entity … uninitialized version value 'null'", p. ej. `PATCH /api/v1/users/me/profile`).
  **Fix 2026-11-22 (opción a, round-trip completo):** se añadió `version` a los **29 agregados de dominio**
  (`Long` en metrics + reschedule, `Integer` en el resto); MapStruct lo auto-mapea en ambos sentidos (no se
  tocaron los 28 mappers); el único adapter manual (`CategoryPersistenceAdapter`) ahora copia `version` y usa
  el builder. Los flujos `update()` mutan el dominio cargado in-place → `version` se preserva; los entity-only
  (tags, `UserRole`) son insert/delete → `version=null` correcto. **493 tests verdes** + 2 de regresión
  (`CategoryPersistenceAdapterTest#versionRoundTripsForOptimisticLock_B16`,
  `UserProfilePersistenceMapperTest#versionRoundTrips_B16`). Desbloquea Fase 8A Slices 2–3.
  **Pendiente menor (abierto):** `GlobalExceptionHandler` aún no registra las excepciones genéricas; un
  `@DataJpaTest` real del round-trip (save→load→update + incremento de `version`) reforzaría el lock.
  Ref: `documents/microservicios/notifications-service.md` §9.5.

- Ubicación/nombre definitivo de este documento (hoy en la raíz del repo).
- ¿`CLAUDE.md` se reescribe conciso apuntando aquí (recomendado) o se elimina? — pendiente de tu
  decisión del inicio.
- Destino de cada doc en `documents/project-structure/` (dejar/actualizar/eliminar) — frente de docs.
- ¿Se versiona este documento en git? **Estado real del tracking** (verificado en `.gitignore`):
  `CLAUDE.md` y `NOTAS.txt` **NO** están versionados (ambos en `.gitignore`); `documents/` **SÍ**
  (37 archivos); este documento (`ESTADO-ACTUAL-Y-PLAN-FUTURO.md`) **no está en `.gitignore`** → se
  versionaría si se hace `git add`. Decidir si versionarlo (recomendado: sí, es la fuente de verdad).
- **Frontend — decisiones de diseño pendientes** (de la doc de julio, siguen vigentes):
  - Destino de `AdminFeedbackPage` (`/admin/feedback`): se quitó del menú pero la ruta/página existen
    → reintegrar, fusionar o eliminar.
  - ~~`RequestServicePage`: cablear el wizard o borrar la ruta muerta~~ **RESUELTO 2026-11-23: borrada** (redundante con `ServiceDetailPage`; ver F4).
  - Comportamiento de las pestañas de rol del login (multi-rol) y destino del logo con sesión activa.

---

## 9. Auditoría de documentación y memoria

> `documents/` está **versionado en git** (37 archivos) → cualquier borrado es recuperable.
> Decisiones: **DEJAR** / **ACTUALIZAR/ANOTAR** / **ELIMINAR** / **CONSOLIDAR**.

### 9.1 `documents/` — decisiones por archivo

| Documento | Rol | Estado | Decisión |
|---|---|---|---|
| `GUIA-EJECUCION-SERVIYA.md` | Guía de ejecución (ops) | Vigente, canónica | **DEJAR** |
| `project-structure/GUIA_DTOS.txt` | Convención DTO/mappers | El código la sigue | **DEJAR** (referencia) |
| `project-structure/estructura-endpoints.md` | Spec REST completa | **Drift**: dice `UnauthorizedException`→403 (real: **401**); `max size=100` (real: **20**) | **ACTUALIZAR/ANOTAR** "diseño; el código manda" |
| `project-structure/estructura-servicios.docx` | Firmas de cada servicio | Probable stale (feedback unificado, `FeedbackFlow` muerto, servicios renombrados) | **ANOTAR** stale; fuente real = código |
| `project-structure/documentacion-BD.docx` | Tablas de la BD | Posible stale tras unificación de feedback | **ANOTAR**; fuente real = `create_database.sql` + entidades |
| `project-structure/estructura-frontend.md` | Referencia frontend (estudio) | Solapa con §2.4 | **DEJAR** (estudio); §2.4 manda para estado |
| `project-structure/planificacion-recuperacion-contrasena.md` | Planificación de RF-003 | Feature **ya implementada y verificada** | **ELIMINAR** (histórico; contenido en código + memoria) |
| `convenciones-nombres-carpetas-archivos.md` | Convenciones de nombres | Vigente | **DEJAR** (o fusionar lo esencial en CLAUDE.md) |
| `SERVIYA_Exposicion_Tecnica.pptx` | Presentación técnica (entregable) | Entregable académico | **DEJAR** |
| `requirements/backlog-requirements.docx` (EN) + `backlog-requisitos.docx` (ES) | Backlog RF/RNF (referenciado por el código) | **Par EN/ES duplicado** | **DEJAR** (preguntar: ¿un idioma?) |
| `user-stories/user-stories.docx` (EN) + `historias-usuario.docx` (ES) | Historias de usuario | **Par EN/ES duplicado** | **DEJAR** (preguntar: ¿un idioma?) |
| `diagrams/*` (ER, clases, BPMN, CRC, arquitectura) | Diagramas de diseño | Vigentes | **DEJAR** |
| `Workshop-2/docs/*` | **Casi-duplicado** de `diagrams/*` | Snapshot de entrega del Workshop 2 | **CONSOLIDAR** (preguntar: es entregable calificado) |

**Acciones que requieren tu visto bueno** (entregables académicos / calificables): eliminar la
duplicación `Workshop-2/docs` ↔ `diagrams/`, y consolidar los pares EN/ES. No las ejecuto sin OK.

### 9.2 Memoria del asistente — correcciones pendientes

> La memoria (`~/.claude/.../memory/`) se consolida en el cierre (junto a CLAUDE.md/NOTAS). Hallazgos:

- **ACTUALIZAR `security-gating-status`**: afirma "3 controllers con 0L pendientes" → **ya no hay
  `0L`** (todos usan `CurrentUser.id()`). El hallazgo real vigente es distinto: `permitAll` por
  defecto + IDOR en escrituras (§3.1).
- **PRUNE (histórico resuelto)**: `main-broken-feedback-merge`, `docker-secrets-not-injected` — eran
  incidencias puntuales ya resueltas; su valor es nulo para el futuro.
- **MANTENER (vigentes y confirmadas en este diagnóstico)**: `unauthorized-maps-to-401`,
  `backend-concurrency-perf-audit`, `metrics-events-implementation`, `role-security-split-convention`
  (matizar: el "gate fino en servicio" **no** se cumple en services/profiles), `created-at-convention`,
  `repo-moved-out-of-onedrive`, `e2e-*`.
- **AÑADIR** (de este diagnóstico): puntero a este documento como fuente de verdad del estado + plan.

### 9.3 CLAUDE.md — reescritura pendiente (cierre)
Correcciones mínimas imprescindibles (hoy induce a error): backend **no** es placeholder; **no** hay
Flyway; **no** hay `@PreAuthorize` (autorización = URL-matchers + `permitAll`); `UnauthorizedException`
→ 401 (no 403); apuntar a este documento para el estado/plan.

---

## 10. Registro de la sesión de diagnóstico

- **2026-11-08** — **Fronteras entre módulos: ArchUnit + Incremento 1 de contratos públicos**
  (M8, §7.2.1). Añadido `ModuleBoundaryTest` (7 reglas ArchUnit) con baseline congelado
  (`FreezingArchRule`, `src/test/resources/archunit_store`): prohíbe importar `infrastructure`,
  puertos de persistencia y `domain` ajenos; exige `.api` puro; y vigila las capas hexagonales
  internas. Primeros contratos: `shared.contract` (`PageResult`, `Roles`), `notifications.api`
  (`Channel`, `NotificationCommand`, `NotificationCommandApi`) y `users.api` (`UserQueryApi`,
  `UserCommandApi`, `UserContactApi`), implementados como fachadas en `<módulo>.application.api`.
  Los contratos de eventos pasan a tipos serializables: `RequestStatusChangedEvent` con `String` y
  `TagRef` con `boolean positive`; `shared` deja de importar `requests.domain`/`feedback.domain` y
  `metrics` deja de importar `requests.domain`. Baseline ArchUnit: **451 → 414** violaciones
  congeladas (shared 24→15, domain 326→298). Verificación: 390 tests, 0 fallos, 14 skipped (Redis
  sin Docker), excluyendo solo `ServiyaApplicationTests` (falta H2) y `PiiAttributeConverterTest`
  (falta `ENCRYPTION_KEY`), fallos ambientales preexistentes. Detalle en
  `documents/arquitectura/apis-modulos.md`. Siguiente: Incremento 2A (`profiles.api` + `services.api`).
- **2026-11-08** — **Incremento 2A: contratos del cluster catalog**. Añadidos `profiles.api`
  (`ProfileQueryApi`, `ProfileCommandApi`; `ProfileSnapshot`, `OffererProfileSnapshot`,
  `OffererProfileSummarySnapshot`, `AddressSnapshot`, `OffererAvailabilitySnapshot`) y
  `services.api` (`ServiceQueryApi`, `ServiceCommandApi`; `ServiceSnapshot`, `CategorySnapshot`,
  `ServiceAvailabilitySnapshot`). Las lecturas usan los puertos de persistencia del propio módulo
  para no arrastrar la composición de `OffererPublicProfileService`/`ServiceDetail`; se añadieron
  `findByUserIdIn` y `findByIds` para evitar N+1. El resumen de oferente excluye `averageRating`
  (lo compone `metrics.api`) y no se expone `ServiceDetail`. Fachadas en
  `<módulo>.application.api`; tests `ProfileApiFacadeTest` (11) y `ServiceApiFacadeTest` (8).
  Baseline ArchUnit sin cambios (**414**). Verificación: 409 tests, 0 fallos, 14 skipped. Siguiente:
  Incremento 2B (migrar `requests` a catalog).
- **2026-11-08** — **Incremento 2B: `requests` migrado a las APIs de catalog.** Eliminados de
  `ServiceRequestCommandService`, `ServiceRequestQueryService` y `RescheduleProposalService` los
  puertos `ServicePersistencePort`, `ServiceAvailabilityPersistencePort`, `CategoryPersistencePort`,
  `UserProfilePersistencePort` y `AddressPersistencePort`. Ahora usan `ServiceQueryApi` y
  `ProfileQueryApi` (`ServiceSnapshot`, `ServiceAvailabilitySnapshot`, `CategorySnapshot`,
  `ProfileSnapshot`, `AddressSnapshot`). La fórmula Haversine de `Address` se movió a un helper
  privado de requests. Tests adaptados: 33 + 14 + 21. Baseline ArchUnit: **414 → 316**
  (domain 249, persistence 15, shared 15, infrastructure 37). Suite: 409 tests, 0 fallos, 14
  skipped. Siguiente: Incremento 3 y el resto de violaciones profundas.
- **2026-11-08** — **Incremento 3: contratos de workflow.** Añadidos `requests.api`
  (`RequestQueryApi`, `RequestCommandApi`; `RequestSnapshot`, `RequestDetailSnapshot`,
  `RequestSummary`, `RequestSearchCriteria`), `feedback.api` (`FeedbackQueryApi`,
  `FeedbackCommandApi`; `ServiceFeedbackSnapshot`, `ClientFeedbackSnapshot`,
  `TagCatalogEntry`) y `metrics.api` (`MetricsQueryApi`; `ServiceMetricsSnapshot`,
  `OffererMetricsSnapshot`, `ClientMetricsSnapshot`, `TagMetricSnapshot`). Fachadas en
  `<módulo>.application.api`; tests `RequestApiFacadeTest` (8), `FeedbackApiFacadeTest` (7),
  `MetricsApiFacadeTest` (5). Las APIs no exponen vistas compuestas; el BFF compone nombres,
  servicio y categoría. Baseline ArchUnit sin cambios (**316**). Suite: 429 tests, 0 fallos,
  14 skipped. Siguiente: migrar `feedback` → `requests.api`, `services` → `metrics.api`, etc.
- **2026-11-08** — **Migraciones de consumidores + módulo `statistics`.** (1) `feedback` pasó de
  `ServiceRequestReadPort`/`ServiceRequest` a `RequestQueryApi`/`RequestSnapshot`; se añadieron
  `ServiceFeedbackServiceTest` (5) y `ClientFeedbackServiceTest` (3); baseline **316 → 294**.
  (2) `AccountController` pasó de `UserProfileRepository` a `ProfileQueryApi`; baseline
  **294 → 287**. (3) `PlatformStatsRepository`/`StatisticsController` salieron de `shared` a un
  nuevo módulo `statistics` que compone con `users.api`, `requests.api`, `feedback.api` y
  `services.api`; se añadieron `RequestQueryApi.countByStatus`,
  `FeedbackQueryApi.averageServiceFeedbackRating` y `PlatformStatsServiceTest` (3); baseline
  **287 → 272** (domain 234, persistence 8, infrastructure 30, shared 0). La regla de pureza de
  `shared` ya es absoluta (sin freeze). Suite: 442 tests, 0 fallos, 14 skipped. Commits:
  `6100302`, `25b2544`, `0db13ab`. Siguiente: Incremento 4 (`reports.api`) y migración de
  `services`/`admin`/`reports`.
- **2026-11-08** — **Incremento 4 + gate completo de tests.** Añadido `reports.api`
  (`ReportQueryApi`, `ReportCommandApi`; `ReportSnapshot`, `ReportSummarySnapshot`,
  `ReportActionSnapshot`) con fachada y `ReportApiFacadeTest` (8). Se añadió `RequestLookupApi`
  (lectura mínima de requests solo con `ServiceRequestReadPort`) para romper el ciclo de beans
  `feedback → RequestApiFacade → requests query → services.api → marketplace → feedback`.
  Se añadió H2 como dependencia de test y `ENCRYPTION_KEY` en `PiiAttributeConverterTest`.
  Resultado: **454 tests, 0 fallos, 14 skipped** sin exclusiones. Baseline ArchUnit sin cambios
  (**272**). Commits: `e253b5a`, `c2ec693`. Siguiente: migrar `services`, `admin` y `reports`.
- **2026-11-08** — **Migración de consumidores a las APIs públicas.** Se eliminaron las últimas
  dependencias cruzadas de `reports`, `services`, `metrics`, `notifications`, `users` y `profiles`
  hacia `domain`, `infrastructure` y puertos internos ajenos. Se añadieron `RequestCountApi`
  (conteo mínimo para metrics) y `UserContactFacade` (contacto mínimo para notifications) para
  romper sendos ciclos de beans. `ServiceDetail`/`FeedbackUser` pasan a contener snapshots de API;
  el filtro por rating se resuelve con `MetricsQueryApi.findServiceIdsByAverageRating`; los tags de
  metrics se enriquecen con `FeedbackQueryApi`. Baseline ArchUnit: **272 → 136** (domain 100,
  persistence 8, infrastructure 28, shared 0). Suite completa: **455 tests, 0 fallos, 0 errores,
  14 skipped**. Commits: `fefd78a`, `e9b0e54`, `8f9e56e`, `9cb35b4`, `9e8722a`. Después,
  `ProfileQueryApi` expuso búsqueda por nombre y geolocalización para que `services` no importe
  `profiles.infrastructure`: baseline **136 → 130**; suite **459 tests**. Commit: `a250185`.
- **2026-11-08** — **Migración `admin` y fin del baseline ArchUnit.** `AdminService`,
  `ModerationService` y `AdminActionGuard` pasan a `UserQueryApi`/`UserCommandApi`,
  `ProfileQueryApi`/`ProfileCommandApi`, `MetricsQueryApi`, `ReportQueryApi`/`ReportCommandApi`,
  `RequestQueryApi`/`RequestCommandApi`, `ServiceQueryApi`/`ServiceCommandApi`,
  `FeedbackQueryApi`/`FeedbackCommandApi` y `NotificationCommandApi`. Se ampliaron los contratos
  (`getAllRoles`, `patchProfile`, búsqueda de feedback y creación de reportes de subtipo) y se
  añadieron `ReportTypes`/`ReportActions` a `shared.contract`. Baseline ArchUnit: **130 → 0**; se
  eliminó `FreezingArchRule` y `archunit_store`, dejando las reglas absolutas. Suite completa:
  **465 tests, 0 fallos, 0 errores, 14 skipped**. Commits: `c8e190a`, `993de9e`. No queda deuda de
  acoplamiento entre módulos; siguiente: test determinista de ciclos.
- **2026-11-08** — **BFF-first y grafo de módulos acíclico.** Se creó el módulo `bff` y se movieron
  las lecturas compuestas fuera de los módulos de datos: vitrina/resumen público de oferente,
  búsqueda/detalle/listado de servicios, plantilla de disponibilidad, tag-metrics, métricas de
  cliente y métricas propias. `metrics`, `notifications`, `profiles` y `services` quedaron como
  módulos hoja; el adaptador de correo de notifications vive ahora en `config.integration` y
  `services` dejó de depender de profiles/metrics/feedback. `ModuleBoundaryTest` añade una matriz
  determinista de dependencias (Tarjan) y una regla de hojas: el grafo es acíclico. Suite completa:
  **470 tests, 0 fallos, 0 errores, 14 skipped**. Commits: `31aff3e`, `c28ade0`, `cd4a831`,
  `0143949`, `0abdfaf`.
- **2026-11-09** — **Infraestructura compartida del chat (fase 0/1/3).** Se documentaron las
  decisiones en `documents/microservicios/chat/decisiones-infraestructura-implementacion.md`:
  reutilizar `redis-coord` como instancia A, vhost `/`, puerto interno 8000, rutas
  `/api/chat/**` + WebSocket, ES256/JWKS vía gateway, topología RabbitMQ, envelope común y MinIO
  local. Implementado: usuario ACL `chat` en `redis-coord`; exchanges `serviya.requests`,
  `serviya.users`, `serviya.chat` y `serviya.chat.dlx` + usuario RabbitMQ `chat`; rutas y filtros
  de correlación/`Origin` en el gateway; MinIO/Silo con bucket privado `chat-attachments` y CORS;
  y outbox transaccional `domain_event_outbox` con publicación de eventos de `requests` y `users`
  al bus. Verificado: ACL de Redis, topología Rabbit, evento `users.user.registered` con envelope,
  bucket privado y arranque del gateway. Suite del monolito: **472 tests, 0 fallos, 14 skipped**.
  Pendiente: prueba end-to-end con `chat-service` real, backfill de proyecciones y ES256 en el
  entorno desplegado.
- **2026-10-12** — **Extraído `notifications` como microservicio** (§7.4 paso 1) en la rama
  `feature/notifications-microservice`. Análisis de dependencias: hoja con una sola dependencia de negocio
  (`users`, para el correo) + kernel `shared` (CurrentUser, DistributedLock, CoordinationAvailability, eventos,
  excepciones); entrantes solo por `notify()` desde users/requests/reports/admin, siempre dentro de la
  transacción del llamador. Decisiones (con el equipo): **RabbitMQ + Transactional Outbox** (M3, acotado a
  notificaciones), **correo en el mensaje** (sellado AES-GCM junto con `protectedData`), **API gateway** ya.
  Resultado: `backend/notifications-service` (BD propia + Flyway `validate` (M25), consumidor idempotente por
  `eventId`, DLQ, reintento con `SKIP LOCKED` en vez de lock en Redis, JWT verificado con el mismo secreto,
  `denyAll` por defecto); `backend/api-gateway`; en el monolito queda la fachada cliente (misma firma de
  `notify`, ningún llamador cambió) + outbox + relay con publisher confirms. `shared/coordination` se movió al
  servicio (era su único consumidor). Usuario ACL `svc-notifications-coord` (solo PING). Pruebas: servicio 30
  unitarias + 4 de integración (MySQL+RabbitMQ reales); gateway 4 de enrutado; monolito igual que `main`.
  Hallazgo: bug sistémico de `@Version` confirmado en runtime (§8). Verificado E2E en Docker (registro →
  bienvenida en la bandeja vía gateway; RabbitMQ caído → la notificación espera en el outbox y llega al volver).

- **2026-10-03** — Sesión de diagnóstico (sin tocar código). Backend barrido módulo por módulo
  (estructura + config + 9 módulos). Creado este documento con los hallazgos del backend y un backlog
  preliminar de mejoras.
- **2026-10-03** — Frontend diagnosticado (wiring, routing, capa de API, layout/estado) y
  **`estado-frontend-pendientes.md` consolidado aquí** (§2.4.1, §3.6, §4, §5, §6.4, §8) y **borrado**.
- **2026-10-03** — Auditoría de documentación (§9.1) y memoria (§9.2). **Eliminado**
  `planificacion-recuperacion-contrasena.md` (feature ya implementada). **Unificado y eliminado
  `documents/Workshop-2/`** (era duplicado byte-a-byte de `diagrams/`; su índice + el enlace de
  mockups preservados en `diagrams/README.md`). Pares ES/EN **conservados** por decisión del equipo.
- **2026-10-03** — Redactado el **plan de migración a microservicios** (§7).
- **2026-10-03** — Cierre: verificado el chain de contexto (CLAUDE.md→doc, MEMORY.md→puntero, sin refs
  colgantes). Anotados en CLAUDE.md + NOTAS.txt tres known-unknowns operativos: build/tests no
  verificados esta sesión (primer paso: `./mvnw clean test`), 3 archivos de frontend sin commitear
  ajenos al diagnóstico, y el flujo de trabajo en `main`. M35 (doble reserva) marcado "verificar en código".
- **2026-10-11** — Implementada en la rama `redis` la **Fase 3 (rate limiting distribuido, #6/M13)** en
  5 sub-commits (`1ad4436` núcleo, `682db9e` auth, `1e0d52d` techo global, `89f5909` @RateLimit, `067dca5`
  modo degradado notif): interfaz `RateLimiter` + `RedisRateLimiter` sobre `redis-coord` con dos algoritmos
  Lua (token bucket + ventana deslizante), **Bucket4j eliminado**; dos niveles (filtro global `api-default`
  + `@RateLimit`/interceptor en endpoints 🔴 + stats); auth/reset migrados con sujeto estandarizado **D-09**;
  **D-06/D-07/D-09 cerradas**; compensación 1a (notificaciones externas diferidas si Redis cae). **Deuda #6
  resuelta.** Verificado e2e (login/stats → 429, claves `rl:*`). Hallazgos (en NOTAS.txt): ACL necesitaba
  `+time`+comandos ZSET; YAML flow-map exige espacio tras `:`; regresión de slice `@WebMvcTest` por
  componentes no cargados (interceptor y `RateLimiter`) → resuelta con construcción desde config/ObjectProvider;
  el `up` parcial de Docker vuelve a soltar una red (usar `down`+`up`). Suite: 328 tests, 0 fallos, 1 error
  ambiental preexistente (contextLoads/BD). Rama `redis` aún sin pushear. Antes: refactor de constantes de
  recurso de los locks (`b31a280`). Siguiente: Fase 4 (resiliencia) o pendientes menores de Fase 3.
- **2026-10-10** — Elegido el **sustrato Redis** para la deuda #1 (lock distribuido de los `@Scheduled`).
  Leída y adoptada `documents/redis/guia-redis-implementacion.md` en modalidad **Vía B (slice mínimo)**.
  Decisiones cerradas: **D-04** = protocolo propio (ShedLock descartado), **D-02** = Redis 8.2-alpine
  (patch pendiente), **D-14** = `.env` local (gestor de prod pendiente); fencing no usado en schedulers.
  Aplazamientos registrados en §6.6 (resumen) y en la guía §2.1 (detalle por fase). Siguiente:
  implementar Fase 0 + Fase 1 reducida (`redis-coord`) + Fase 2 (`DistributedLock`) sobre los 6 schedulers.
- **2026-10-10** — Implementadas en la rama `redis`: **Fase 0** (fundamentos, commit `68f130c`), **Fase 1**
  (entorno local seguro: `redis-coord` + ACL mínimo privilegio + health por PING; verificada en runtime con
  Docker — contenedor healthy, ACL denegando mantenimiento, `/actuator/health`=UP) y **Fase 2** (lock
  distribuido: `DistributedLock`/`LockHandle` + `RedisDistributedLock`, scripts Lua, los 6 `@Scheduled`
  envueltos, prueba de exclusión mutua con Testcontainers, `protocolo-lock.md`). **Deuda #1 resuelta.**
  Hallazgos corregidos (en NOTAS.txt): comentarios no admitidos en `redis.conf`/`aclfile`, health por `INFO`
  vs usuario de mínimo privilegio, y la fuga de detalles del Actuator por el 8080 (grupo `redis` →
  `when_authorized`). Siguiente: Fase 3 (rate limiting distribuido, #6/M13).
- **2026-10-03** — Dos insumos del equipo incorporados: **(1)** el split a microservicios con **API
  gateway** es **requisito de entrega** (no opcional) → §7.0 y §7.7 reencuadrados a "split completo, el
  cómo es lo que importa"; **(2)** diagnóstico de **testing** (§3.7): cobertura casi nula de integración,
  `feedback`/`metrics` con 0 tests → nueva mejora **M24** (estrategia de pruebas como red de seguridad
  de la migración). Siguiente: reescritura de CLAUDE.md (§9.3), correcciones de memoria (§9.2), NOTAS.txt
  y §1 resumen ejecutivo.
</content>
</invoke>
