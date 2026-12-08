#!/usr/bin/env bash
# Lab 06 Part B - Warm Spare failover watcher.
#
# Normal state:
#   gateway-active  (role=active) is the only role in the Service endpoints.
#   gateway-spare   (role=spare)  is Running/Ready but receives no traffic.
#
# This script probes the public path through the Service. After 3 consecutive
# failures it patches the Service selector to role=spare and logs the exact
# fault / detection / promotion / first-success timestamps.
#
# Terminal A:
#   ./scripts/failover-watch.sh
# Terminal B (inject the fault):
#   kubectl -n serviya scale deployment gateway-active --replicas=0
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

NS="${NS:-serviya}"
SVC="${SVC:-gateway}"
URL="${URL:-http://$(minikube ip):30080/.well-known/jwks.json}"
MAX_FAILURES="${MAX_FAILURES:-3}"
OUT_DIR="documents/software-architecture/labs/Lab6/evidence/raw"
mkdir -p "$OUT_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
LOG="$OUT_DIR/failover-${STAMP}.log"

exec > >(tee -a "$LOG") 2>&1

echo "### warm-spare failover watcher"
echo "### probe: ${URL}"
echo "### selector before: $(kubectl -n "$NS" get svc "$SVC" -o jsonpath='{.spec.selector}')"
echo "### started at $(date -Is)"
echo

failures=0
promoted=0
fault_seen=0

while true; do
  TS="$(date -Is)"
  CODE="$(curl -s -o /dev/null -w '%{http_code}' --max-time 2 "$URL" || echo 000)"
  echo "${TS} http=${CODE}"

  if [ "$CODE" != "200" ]; then
    failures=$((failures + 1))
  else
    failures=0
  fi

  if [ "$promoted" -eq 0 ] && [ "$failures" -ge "$MAX_FAILURES" ]; then
    fault_seen=1
    echo ""
    echo "### DETECTED: ${failures} consecutive failures at $(date -Is)"
    echo "### endpoints before promotion:"
    kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${SVC}" -o wide || true
    kubectl -n "$NS" patch svc "$SVC" --type=merge \
      -p '{"spec":{"selector":{"app":"gateway","role":"spare"}}}'
    echo "### PROMOTED to role=spare at $(date -Is)"
    echo "### selector now: $(kubectl -n "$NS" get svc "$SVC" -o jsonpath='{.spec.selector}')"
    echo "### endpoints after promotion:"
    kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${SVC}" -o wide || true
    promoted=1
    echo ""
  fi

  if [ "$promoted" -eq 1 ] && [ "$CODE" = "200" ]; then
    echo ""
    echo "### FIRST SUCCESS after promotion at $(date -Is)"
    break
  fi

  if [ "$fault_seen" -eq 0 ] && [ "$failures" -eq 0 ]; then
    # Nothing to do yet; keep waiting for the operator to inject the fault.
    :
  fi

  sleep 1
done

echo
echo "### final selector: $(kubectl -n "$NS" get svc "$SVC" -o jsonpath='{.spec.selector}')"
echo "### log: ${LOG}"
echo "### failback: ./scripts/failback.sh"
