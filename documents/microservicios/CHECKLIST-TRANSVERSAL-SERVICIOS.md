# Checklist transversal de servicios — Definición de «Listo» (M42)

Todo microservicio existente o nuevo que se extraiga del monolito (Fase 8+) **debe** cumplir este checklist
antes de pasar a producción o cerrarse como extracción completa. El objetivo es impedir la deriva silenciosa
de decisiones transversales (auth, errores, correlación, métricas, CI).

## 1. Invariantes obligatorias por servicio

| # | Área | Requisito | Verificación |
|---|------|-----------|--------------|
| 1 | **Auth ES256 / JWKS** | Resource server valida JWT con algoritmo `ES256` contra el JWKS privado del emisor (`jws-algorithms: ES256`, `issuer`, `audience`). Nunca HS256 ni secreto compartido. | Test de rechazo de token (`JwtDecoderTokenContractTest` o equivalente) |
| 2 | **Contrato de error** | Respuesta 4.4 (`{status, error, code, message, correlationId}`) o RFC 9457 (`{type, title, status, code, trace_id}`, `application/problem+json`). **Códigos transversales estándar**: `UNAUTHORIZED` (401), `FORBIDDEN` (403), `NOT_FOUND` (404), `CONFLICT` (409), `VALIDATION_FAILED` (400), `BUSINESS_RULE` (422), `RATE_LIMITED` (429 + `Retry-After`), `INTERNAL_ERROR` (500). Subcódigos de dominio permitidos cuando el frontend ramifica por ellos (p. ej. `EMAIL_NOT_VERIFIED`, `CHAT_NOT_PARTICIPANT`, `CHAT_USER_SUSPENDED`). | Contract test (`ErrorResponseContractTest` / `ChatErrorContractTest`) |
| 3 | **Correlación y MDC** | Propaga cabecera `X-Request-Id` (reutiliza la del gateway o genera UUID) y la publica en el MDC bajo la **clave unificada `correlationId`**. Patrón de log en texto: `logging.pattern.level: "%5p [%X{correlationId:-}]"`. | Filtro de correlación + test |
| 4 | **Observabilidad (`/prometheus`)** | Dependencia `micrometer-registry-prometheus`, puerto de gestión **separado y privado** (`management.server.port: ${MANAGEMENT_PORT:9090}`), exposición `health,prometheus` sin publicar al host. | `application.yaml` + scrape Prometheus |
| 5 | **Higiene HTTP y BD** | `server.error.include-stacktrace: never`, `include-message: never`, `forward-headers-strategy: native`. Si tiene BD propia: Flyway + `ddl-auto: validate` (nunca `update`). | `application.yaml` + test de esquema |
| 6 | **Gate de CI** | Módulo registrado en `.github/workflows/ci.yml` (`jobs.backend-test.strategy.matrix.module`). Si consume JWKS, verificación de contrato actualizada. | `.github/workflows/ci.yml` |
| 7 | **Auditoría (si aplica)** | Servicios con acciones sensibles de identidad/seguridad/administración registran auditoría con actor, sujeto, recurso objetivo, IP y `correlationId` (sin PII ni secretos). | Tests unitarios del flujo |

## 2. Estado de cumplimiento actual

| Servicio | ES256/JWKS | Error + `code` estándar | MDC `correlationId` | `/prometheus` `:9090` | Flyway/`validate` | En CI |
|---|---|---|---|---|---|---|
| `serviya` (monolito) | RS puro vía JWKS (`withJwkSetUri`, sin `JWT_PRIVATE_KEY` ni `jjwt` en runtime) | 4.4 (`BUSINESS_RULE` 422) | `correlationId` | Sí (`:9090`) | Sí (V1–V5) | Sí |
| `api-gateway` | Sí (JWKS + `min_iat`) | 4.4 (`GatewayErrorWriter`) | `X-Request-Id` (WebFlux) | Sí (`:9090`) | N/A | Sí |
| `notifications-service` | Sí | 4.4 | `correlationId` | Sí (`:9090`) | Sí | Sí |
| `chat-service` | Sí | RFC 9457 (`RATE_LIMITED`, `BAD_REQUEST`, `INTERNAL_ERROR` alineados) | `correlationId` | Sí (`:9090`) | Sí | Sí |
| `identity-service` | Emisor + JWKS + RS (ES256) | 4.4 (`ErrorResponseContractTest` + `RestAccessErrorHandler`) | `correlationId` (`CorrelationIdMdcFilter` + test) | Sí (`:9090`) | `validate` (comparte Flyway V1–V5 del monolito) | Sí (+ SCC JWKS & Auth) |

> **Nota sobre M44 (convergencia futura a RFC 9457):** hoy conviven 4.4 y RFC 9457 (ambos soportados por `api.js`);
> la convergencia total a RFC 9457 se sigue aparte en M44.
