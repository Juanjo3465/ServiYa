#!/usr/bin/env bash
# Lab 06 Part A - self-healing evidence.
#
# Deletes one live notifications-service Pod and records how the Deployment
# controller recreates it until the desired ready replica count is restored.
#
#   ./scripts/evidence-selfhealing.sh
#
# Output is appended to documents/software-architecture/labs/Lab6/evidence/raw/selfhealing-<timestamp>.log
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

NS="${NS:-serviya}"
APP="${APP:-notifications-service}"
DESIRED="${DESIRED:-2}"
OUT_DIR="documents/software-architecture/labs/Lab6/evidence/raw"
mkdir -p "$OUT_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
LOG="$OUT_DIR/selfhealing-${STAMP}.log"

exec > >(tee -a "$LOG") 2>&1

echo "### self-healing drill: ${APP} (desired=${DESIRED})"
echo "### started at $(date -Is)"
echo

echo "== nodes =="
kubectl get nodes -o wide
echo

echo "== before =="
kubectl -n "$NS" get deployment "$APP" -o wide
kubectl -n "$NS" get pods -l "app=${APP}" -o wide
kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${APP}" -o wide || true
echo

POD="$(kubectl -n "$NS" get pods -l "app=${APP}" -o jsonpath='{.items[0].metadata.name}')"
if [ -z "$POD" ]; then
  echo "no pod found for app=${APP}" >&2
  exit 1
fi

echo "== deleting pod ${POD} at $(date -Is) =="
START_EPOCH="$(date +%s)"
kubectl -n "$NS" delete pod "$POD"
echo

echo "== watching reconciliation =="
for _ in $(seq 1 90); do
  READY="$(kubectl -n "$NS" get deployment "$APP" -o jsonpath='{.status.readyReplicas}' 2>/dev/null || true)"
  [ -z "$READY" ] && READY=0
  echo "$(date -Is) readyReplicas=${READY}/${DESIRED}"
  if [ "$READY" -ge "$DESIRED" ]; then
    break
  fi
  sleep 2
done

END_EPOCH="$(date +%s)"
echo
echo "== after =="
kubectl -n "$NS" get deployment "$APP" -o wide
kubectl -n "$NS" get pods -l "app=${APP}" -o wide
kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${APP}" -o wide || true
echo
echo "== elapsed to restore ${DESIRED} ready replicas: $((END_EPOCH - START_EPOCH)) s =="
echo "### log: ${LOG}"
