#!/usr/bin/env bash
# Lab 06 Part A - scaling evidence.
#
# Changes the desired replica count and records the time until the Deployment
# reaches the requested ready count, then restores the normal state.
#
#   ./scripts/evidence-scaling.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

NS="${NS:-serviya}"
APP="${APP:-notifications-service}"
NORMAL="${NORMAL:-2}"
TARGET="${TARGET:-4}"
OUT_DIR="documents/software-architecture/labs/Lab6/evidence/raw"
mkdir -p "$OUT_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
LOG="$OUT_DIR/scaling-${STAMP}.log"

exec > >(tee -a "$LOG") 2>&1

echo "### scaling drill: ${APP} ${NORMAL} -> ${TARGET} -> ${NORMAL}"
echo "### started at $(date -Is)"
echo

echo "== before =="
kubectl -n "$NS" get deployment "$APP" -o wide
kubectl -n "$NS" get pods -l "app=${APP}" -o wide
kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${APP}" -o wide || true
echo

echo "== scale to ${TARGET} at $(date -Is) =="
START_EPOCH="$(date +%s)"
kubectl -n "$NS" scale deployment "$APP" --replicas="$TARGET"
kubectl -n "$NS" rollout status deployment "$APP" --timeout=240s
END_EPOCH="$(date +%s)"
echo "ready in $((END_EPOCH - START_EPOCH)) s"
echo "readyReplicas=$(kubectl -n "$NS" get deployment "$APP" -o jsonpath='{.status.readyReplicas}')"
kubectl -n "$NS" get deployment "$APP" -o wide
kubectl -n "$NS" get pods -l "app=${APP}" -o wide
kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${APP}" -o wide || true
echo

echo "== restore to ${NORMAL} at $(date -Is) =="
RESTORE_START="$(date +%s)"
kubectl -n "$NS" scale deployment "$APP" --replicas="$NORMAL"
kubectl -n "$NS" rollout status deployment "$APP" --timeout=240s
RESTORE_END="$(date +%s)"
echo "restored in $((RESTORE_END - RESTORE_START)) s"
echo "readyReplicas=$(kubectl -n "$NS" get deployment "$APP" -o jsonpath='{.status.readyReplicas}')"
kubectl -n "$NS" get deployment "$APP" -o wide
kubectl -n "$NS" get pods -l "app=${APP}" -o wide
kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${APP}" -o wide || true
echo
echo "### log: ${LOG}"
