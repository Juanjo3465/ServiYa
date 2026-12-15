#!/usr/bin/env sh
# infra/gen-dev-secrets.sh
#
# Genera valores de secretos FUERTES para desarrollo local y los imprime en formato KEY=value,
# listos para pegar/añadir a tu `.env` (NO versionado). Pensado para cerrar la fricción del guard B6:
# la app falla al arrancar si un secreto es débil (contiene dev-/change-me/example/default o < 32 chars).
# Todos los valores que genera son aleatorios de 64 hex (≥ 32 chars, sin subcadenas prohibidas).
#
# Uso:
#   ./infra/gen-dev-secrets.sh            # imprime el bloque por stdout (revísalo y pégalo en .env)
#   ./infra/gen-dev-secrets.sh >> .env    # lo añade directamente a .env (revisa que no dupliques claves)
#
# Requisitos: openssl.
#
# PRODUCCIÓN: NO uses esto para prod. Los secretos de prod van en un gestor de secretos
# (ver ESTADO-ACTUAL-Y-PLAN-FUTURO.md, D-14 / Fase 7), nunca en un .env plano ni versionados.
set -eu

command -v openssl >/dev/null || { echo "openssl es requerido" >&2; exit 1; }

# Passphrase/клave fuerte: 64 hex (256 bits). Vale para passwords, para las passphrases que la app
# deriva por SHA-256 (ENCRYPTION_KEY, NOTIFICATIONS_*_KEY, JWT_SECRET) y para las ACL de redis.
gen() { openssl rand -hex 32; }

echo "# ---- Secretos de DEV generados por infra/gen-dev-secrets.sh ($(date +%Y-%m-%d)) ----"
echo "# Revisa y pega en tu .env (local, NO versionado). Para prod: gestor de secretos (ESTADO D-14)."
echo

echo "# Bases de datos (MySQL)"
for k in DB_PASSWORD MYSQL_ROOT_PASSWORD \
         NOTIFICATIONS_DB_PASSWORD NOTIFICATIONS_MYSQL_ROOT_PASSWORD \
         CHAT_DB_PASSWORD CHAT_DB_ROOT_PASSWORD; do
  echo "$k=$(gen)"
done
echo

echo "# RabbitMQ"
for k in RABBITMQ_PASSWORD CHAT_RABBITMQ_PASSWORD; do
  echo "$k=$(gen)"
done
echo

echo "# Redis (redis-coord): tras cambiarlos, re-renderiza el ACL con infra/redis/acl/render-acl.sh"
# ACOPLE OBLIGATORIO: el backend/monolito conecta como usuario ACL svc-serviya-coord usando la env
# REDIS_COORD_PASSWORD (docker-compose.yml), pero el hash de ese usuario en el ACL se deriva de
# REDIS_SVC_SERVIYA_COORD_PASSWORD. Ambas DEBEN ser idénticas o el backend no autentica contra redis.
SVC_SERVIYA="$(gen)"
echo "REDIS_SVC_SERVIYA_COORD_PASSWORD=$SVC_SERVIYA"
echo "REDIS_COORD_PASSWORD=$SVC_SERVIYA"
SVC_SERVIYA_CACHE="$(gen)"
echo "REDIS_SVC_SERVIYA_CACHE_PASSWORD=$SVC_SERVIYA_CACHE"
echo "REDIS_CACHE_PASSWORD=$SVC_SERVIYA_CACHE"
for k in REDIS_ADMIN_PASSWORD REDIS_HEALTHCHECK_PASSWORD REDIS_MONITOR_PASSWORD \
         REDIS_SVC_NOTIFICATIONS_COORD_PASSWORD REDIS_SVC_GATEWAY_COORD_PASSWORD \
         REDIS_SVC_IDENTITY_COORD_PASSWORD REDIS_CHAT_PASSWORD; do
  echo "$k=$(gen)"
done
echo

echo "# Passphrases de cifrado (la app deriva la clave AES-256 por SHA-256 de estas)"
for k in ENCRYPTION_KEY JWT_SECRET NOTIFICATIONS_ENCRYPTION_KEY NOTIFICATIONS_PAYLOAD_KEY INTERNAL_SERVICE_SECRET; do
  echo "$k=$(gen)"
done
echo

echo "# MinIO (adjuntos del chat)"
for k in MINIO_ROOT_PASSWORD MINIO_CHAT_SECRET_KEY; do
  echo "$k=$(gen)"
done
echo

echo "# JWT ES256: par de claves EC P-256 (base64 del DER, una línea, sin cabeceras PEM)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
openssl ecparam -name prime256v1 -genkey -noout -out "$TMP/priv.pem" 2>/dev/null
openssl pkcs8 -topk8 -nocrypt -in "$TMP/priv.pem" -out "$TMP/priv-pkcs8.pem" 2>/dev/null
openssl ec -in "$TMP/priv.pem" -pubout -out "$TMP/pub.pem" 2>/dev/null
echo "JWT_PRIVATE_KEY=$(grep -v -- '-----' "$TMP/priv-pkcs8.pem" | tr -d '\n')"
echo "JWT_PUBLIC_KEY=$(grep -v -- '-----' "$TMP/pub.pem" | tr -d '\n')"
echo
echo "# ---- fin ----"
