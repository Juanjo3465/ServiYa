#!/usr/bin/env bash
# Lab 06 Part A - self-healing evidence.
#
# Deletes one live notifications-service Pod and records how the Deployment
# controller recreates it until the desired ready replica count is restored.
# It also runs the availability probe loop that the lab asks for, so the
# "service usable during replacement" numbers are measured, not estimated.
#
#   ./scripts/evidence-selfhealing.sh
#
# Environment overrides:
#   NS, APP, DESIRED, NODE_HOST, TOKEN, BASE, PROBE_INTERVAL_MS
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

NS="${NS:-serviya}"
APP="${APP:-notifications-service}"
DESIRED="${DESIRED:-2}"
NODE_HOST="${NODE_HOST:-$(minikube ip 2>/dev/null || echo 127.0.0.1)}"
BASE="${BASE:-http://${NODE_HOST}:30080}"
NODE_URL="${NODE_URL:-http://${NODE_HOST}:30082/api/v1/notifications?page=0&size=20}"
PROBE_INTERVAL_MS="${PROBE_INTERVAL_MS:-200}"
OUT_DIR="documents/software-architecture/labs/Lab6/evidence/raw"
mkdir -p "$OUT_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
LOG="$OUT_DIR/selfhealing-${STAMP}.log"
PROBE_LOG="$OUT_DIR/selfhealing-probes-${STAMP}.log"
STOP_FILE="$OUT_DIR/.selfhealing-stop-${STAMP}"

exec > >(tee -a "$LOG") 2>&1

pct() { awk -v o="${1:-0}" -v t="${2:-0}" 'BEGIN { if (t > 0) printf "%.2f", 100.0 * o / t; else printf "0.00" }'; }

PROBE_PID=""
cleanup() {
  touch "$STOP_FILE" 2>/dev/null || true
  if [ -n "$PROBE_PID" ]; then kill "$PROBE_PID" 2>/dev/null || true; wait "$PROBE_PID" 2>/dev/null || true; fi
  rm -f "$STOP_FILE" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

echo "### self-healing drill: ${APP} (desired=${DESIRED})"
echo "### node: ${NODE_HOST} | probe: ${NODE_URL}"
echo "### started at $(date -Is)"
echo ""

echo "== nodes =="
kubectl get nodes -o wide
echo

echo "== before =="
kubectl -n "$NS" get deployment "$APP" -o wide
kubectl -n "$NS" get pods -l "app=${APP}" -o wide
kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${APP}" -o wide || true
echo

# ---- availability probe (real authenticated endpoint) ----------------------
TOKEN="${TOKEN:-}"
if [ -z "$TOKEN" ]; then
  if command -v jq >/dev/null 2>&1; then
    TOKEN="$(BASE="$BASE" bash scripts/create-test-user.sh 2>/dev/null | tail -1 || true)"
  else
    echo "!! jq not found: cannot create the test token; probe loop will be skipped" >&2
  fi
fi

HTTP_NOAUTH="$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 "$NODE_URL" || true)"
if [ "${HTTP_NOAUTH:-000}" = "000" ]; then
  echo "!! cannot reach ${NODE_URL}." >&2
  echo "!! On Windows/Docker use NODE_HOST=127.0.0.1 and start minikube with --ports=30082:30082." >&2
  exit 1
fi

if [ -n "$TOKEN" ]; then
  rm -f "$STOP_FILE"
  : > "$PROBE_LOG"
  (
    while [ ! -f "$STOP_FILE" ]; do
      C="$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 \
        -H "Authorization: Bearer ${TOKEN}" "$NODE_URL" || true)"
      printf '%s http=%s\n' "$(date -Is)" "${C:-000}" >> "$PROBE_LOG"
      sleep "$(awk -v ms="$PROBE_INTERVAL_MS" 'BEGIN { printf "%.3f", ms / 1000 }')"
    done
  ) &
  PROBE_PID=$!
  echo "== availability probe started (pid ${PROBE_PID}, ${PROBE_INTERVAL_MS} ms, ${PROBE_LOG}) =="
else
  echo "!! no token: availability probe skipped (pod timings are still measured)" >&2
fi
echo

# ---- delete one live pod ---------------------------------------------------
BEFORE_PODS="$(kubectl -n "$NS" get pods -l "app=${APP}" -o jsonpath='{range .items[*]}{.metadata.name}{"\n"}{end}')"
POD="$(printf '%s\n' "$BEFORE_PODS" | sed '/^$/d' | head -1)"
if [ -z "$POD" ]; then
  echo "no pod found for app=${APP}" >&2
  exit 1
fi

echo "== deleting pod ${POD} =="
DELETED_AT="$(date -Is)"
START_EPOCH="$(date +%s)"
kubectl -n "$NS" delete pod "$POD"
echo

echo "== watching reconciliation =="
RESTORED_AT=""
for _ in $(seq 1 90); do
  READY="$(kubectl -n "$NS" get deployment "$APP" -o jsonpath='{.status.readyReplicas}' 2>/dev/null || true)"
  [ -z "$READY" ] && READY=0
  echo "$(date -Is) readyReplicas=${READY}/${DESIRED}"
  if [ "$READY" -ge "$DESIRED" ]; then
    RESTORED_AT="$(date -Is)"
    break
  fi
  sleep 2
done
END_EPOCH="$(date +%s)"
ELAPSED=$((END_EPOCH - START_EPOCH))
echo

# ---- stop probe ------------------------------------------------------------
if [ -n "$PROBE_PID" ]; then
  sleep 2
  touch "$STOP_FILE"
  wait "$PROBE_PID" 2>/dev/null || true
  PROBE_PID=""
fi

echo "== after =="
kubectl -n "$NS" get deployment "$APP" -o wide
AFTER_PODS="$(kubectl -n "$NS" get pods -l "app=${APP}" -o jsonpath='{range .items[*]}{.metadata.name}{"\n"}{end}')"
printf '%s\n' "$AFTER_PODS"
kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${APP}" -o wide || true
echo

REPLACEMENT=""
for p in $AFTER_PODS; do
  if ! printf '%s\n' "$BEFORE_PODS" | grep -qx "$p"; then
    REPLACEMENT="$p"
    break
  fi
done
REPLACEMENT_READY_AT="n/a"
if [ -n "$REPLACEMENT" ]; then
  REPLACEMENT_READY_AT="$(kubectl -n "$NS" get pod "$REPLACEMENT" \
    -o jsonpath='{range .status.conditions[?(@.type=="Ready")]}{.lastTransitionTime}{end}' 2>/dev/null || true)"
  [ -z "$REPLACEMENT_READY_AT" ] && REPLACEMENT_READY_AT="n/a"
fi

# ---- measured summary ------------------------------------------------------
read -r P_TOTAL P_OK <<< "$(awk '/ http=/{t++; if ($2=="http=200") o++} END{printf "%d %d", t+0, o+0}' "$PROBE_LOG" 2>/dev/null || echo "0 0")"
P_FAILED=$((P_TOTAL - P_OK))

echo "== summary =="
echo "deleted_pod=${POD}"
echo "deleted_at=${DELETED_AT}"
echo "replacement_pod=${REPLACEMENT:-n/a}"
echo "replacement_ready_at=${REPLACEMENT_READY_AT}"
echo "ready_replicas_restored_at=${RESTORED_AT:-n/a}"
echo "elapsed_to_${DESIRED}_ready_s=${ELAPSED}"
echo "probe_interval_ms=${PROBE_INTERVAL_MS}"
echo "probes_total=${P_TOTAL}"
echo "probes_ok=${P_OK}"
echo "probes_failed=${P_FAILED}"
echo "availability_pct=$(pct "$P_OK" "$P_TOTAL")"
echo ""
echo "### EVIDENCE ROWS (paste into part-a-selfhealing.md)"
echo "| Pod deleted | ${POD} |"
echo "| Deletion timestamp | ${DELETED_AT} |"
echo "| Replacement Pod | ${REPLACEMENT:-n/a} |"
echo "| Replacement Ready timestamp | ${REPLACEMENT_READY_AT} |"
echo "| Elapsed to readyReplicas=${DESIRED} | ${ELAPSED} s |"
echo "| Requests during the drill | ${P_TOTAL} |"
echo "| Non-200 responses | ${P_FAILED} |"
echo "| Availability | $(pct "$P_OK" "$P_TOTAL") % |"
echo ""
echo "### DRILL END"
echo "### log: ${LOG}"
