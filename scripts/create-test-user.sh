#!/usr/bin/env bash
# Register (idempotently) and log in a real project user, then print the access token.
#
#   BASE=http://$(minikube ip):30080 ./scripts/create-test-user.sh
#
# The token is used by the manual curl evidence and can be copied into JMeter if needed.
set -euo pipefail

BASE="${BASE:-http://$(minikube ip):30080}"
EMAIL="${EMAIL:-lab5.user@example.com}"
PASSWORD="${PASSWORD:-Password123!}"
FULL_NAME="${FULL_NAME:-Lab Five User}"

PAYLOAD=$(cat <<JSON
{
  "email": "${EMAIL}",
  "password": "${PASSWORD}",
  "fullName": "${FULL_NAME}",
  "role": "CLIENT",
  "documentType": "CC",
  "documentNumber": "123456789",
  "phone": "3001234567",
  "acceptedTerms": true
}
JSON
)

echo "==> registering ${EMAIL}"
CODE=$(curl -sS -o /tmp/serviya-register.json -w '%{http_code}' \
  -X POST "${BASE}/api/v1/auth/register" \
  -H 'Content-Type: application/json' \
  -d "${PAYLOAD}" || true)
echo "register HTTP ${CODE} (409 = already exists, fine)"
if [ "${CODE}" != "201" ] && [ "${CODE}" != "409" ] && [ "${CODE}" != "200" ]; then
  cat /tmp/serviya-register.json >&2 || true
  exit 1
fi

echo "==> logging in"
LOGIN=$(curl -sS -X POST "${BASE}/api/v1/auth/login" \
  -H 'Content-Type: application/json' \
  -d "{\"email\":\"${EMAIL}\",\"password\":\"${PASSWORD}\"}")

TOKEN=$(printf '%s' "${LOGIN}" | jq -r '.token // empty')
if [ -z "${TOKEN}" ]; then
  echo "login failed:" >&2
  printf '%s\n' "${LOGIN}" >&2
  exit 1
fi

echo "==> token (export TOKEN=... to reuse)"
printf '%s\n' "${TOKEN}"
