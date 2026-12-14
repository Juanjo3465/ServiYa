#!/usr/bin/env bash
# Lab 06 Part B - Warm Spare failover watcher.
#
# Normal state:
#   gateway-active  (role=active) is the only role in the Service endpoints.
#   gateway-spare   (role=spare)  is Running/Ready but receives no traffic.
#
# This script probes the public path through the Service. After MAX_FAILURES
# consecutive failures it patches the Service selector to role=spare and logs
# the exact fault / detection / promotion / first-success timestamps.
#
# Unlike the first version, ALL counts are measured by this script: the
# deployment replica count is polled to time the fault, and the probe stream is
# tallied for availability. Nothing has to be counted by hand.
#
# Terminal A:
#   ./scripts/failover-watch.sh
# Terminal B (inject the fault):
#   kubectl -n serviya scale deployment gateway-active --replicas=0
#
# Environment overrides:
#   NS, SVC, URL, MAX_FAILURES, PROBE_INTERVAL, POST_SUCCESS_SECONDS,
#   FAULT_DEPLOY, NO_FAULT_TIMEOUT
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

NS="${NS:-serviya}"
SVC="${SVC:-gateway}"
FAULT_DEPLOY="${FAULT_DEPLOY:-gateway-active}"
URL="${URL:-http://$(minikube ip):30080/api/v1/services}"
MAX_FAILURES="${MAX_FAILURES:-3}"
PROBE_INTERVAL="${PROBE_INTERVAL:-1}"
POST_SUCCESS_SECONDS="${POST_SUCCESS_SECONDS:-600}"
NO_FAULT_TIMEOUT="${NO_FAULT_TIMEOUT:-900}"
OUT_DIR="documents/software-architecture/labs/Lab6/evidence/raw"
mkdir -p "$OUT_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
LOG="$OUT_DIR/failover-${STAMP}.log"

exec > >(tee -a "$LOG") 2>&1

pct() { # ok total -> "97.33"
  awk -v o="${1:-0}" -v t="${2:-0}" 'BEGIN { if (t > 0) printf "%.2f", 100.0 * o / t; else printf "0.00" }'
}

T_SESSION_START=""
T_FAULT=""
T_FIRST_FAIL=""
T_FIRST_FAIL_EVER=""
T_LAST_OK=""
T_LAST_OK_BEFORE_FAIL=""
T_DETECTED=""
T_PROMOTED=""
T_FIRST_SUCCESS=""
T_SESSION_END=""

TOTAL=0
OK=0
FAILED=0
FAILURES=0
W_TOTAL=0   # probes from first failure of the final streak to first success
W_OK=0
PROMOTED=0

summary() {
  local fault_ref="${T_FAULT:-$T_FIRST_FAIL}"
  local ended
  ended="$(date -Is)"
  echo ""
  echo "### SUMMARY"
  echo "session_start=${T_SESSION_START}"
  echo "session_end=${ended}"
  echo "fault_observed_at=${T_FAULT:-n/a}"
  echo "last_ok_before_fault=${T_LAST_OK_BEFORE_FAIL:-n/a}"
  echo "first_failed_probe_at=${T_FIRST_FAIL_EVER:-n/a}"
  echo "detected_at=${T_DETECTED:-n/a}"
  echo "promoted_at=${T_PROMOTED:-n/a}"
  echo "first_success_at=${T_FIRST_SUCCESS:-n/a}"
  if [ -n "$fault_ref" ] && [ -n "$T_DETECTED" ]; then
    echo "detect_delta_s=$(( $(date -d "$T_DETECTED" +%s) - $(date -d "$fault_ref" +%s) ))"
  fi
  if [ -n "$fault_ref" ] && [ -n "$T_PROMOTED" ]; then
    echo "promote_delta_s=$(( $(date -d "$T_PROMOTED" +%s) - $(date -d "$fault_ref" +%s) ))"
  fi
  if [ -n "$fault_ref" ] && [ -n "$T_FIRST_SUCCESS" ]; then
    echo "rto_s=$(( $(date -d "$T_FIRST_SUCCESS" +%s) - $(date -d "$fault_ref" +%s) ))"
  fi
  echo "probes_session=${TOTAL}"
  echo "probes_session_ok=${OK}"
  echo "probes_session_failed=${FAILED}"
  echo "availability_session_pct=$(pct "$OK" "$TOTAL")"
  echo "probes_outage_window=${W_TOTAL}"
  echo "probes_outage_window_ok=${W_OK}"
  echo "availability_outage_window_pct=$(pct "$W_OK" "$W_TOTAL")"
  echo "selector_before=${SELECTOR_BEFORE:-n/a}"
  echo "selector_after=$(kubectl -n "$NS" get svc "$SVC" -o jsonpath='{.spec.selector}' 2>/dev/null || echo n/a)"
  echo ""
  echo "### EVIDENCE ROWS (paste into part-b-failover.md)"
  if [ -n "$fault_ref" ]; then
    echo "| Fault injected (${FAULT_DEPLOY} replicas=0) | ${fault_ref} | 0 s |"
  fi
  if [ -n "$T_DETECTED" ]; then
    echo "| Detection (${MAX_FAILURES} failed probes) | ${T_DETECTED} | $(( $(date -d "$T_DETECTED" +%s) - $(date -d "$fault_ref" +%s) )) s |"
  fi
  if [ -n "$T_PROMOTED" ]; then
    echo "| Promotion (kubectl patch svc) | ${T_PROMOTED} | $(( $(date -d "$T_PROMOTED" +%s) - $(date -d "$fault_ref" +%s) )) s |"
  fi
  if [ -n "$T_FIRST_SUCCESS" ]; then
    echo "| First HTTP 200 from the spare | ${T_FIRST_SUCCESS} | $(( $(date -d "$T_FIRST_SUCCESS" +%s) - $(date -d "$fault_ref" +%s) )) s |"
  fi
  echo "| RTO | ${T_FIRST_SUCCESS:-n/a} - ${fault_ref:-n/a} | $([ -n "$fault_ref" ] && [ -n "$T_FIRST_SUCCESS" ] && echo $(( $(date -d "$T_FIRST_SUCCESS" +%s) - $(date -d "$fault_ref" +%s) )) || echo n/a) s |"
  echo "| Probes during the drill | session=${TOTAL}, outage-window=${W_TOTAL} | |"
  echo "| Non-200 responses | session=${FAILED}, outage-window=$((W_TOTAL - W_OK)) | |"
  echo "| Availability | session=$(pct "$OK" "$TOTAL") %, outage-window=$(pct "$W_OK" "$W_TOTAL") % | |"
  echo ""
  echo "### DRILL END"
  echo "### log: ${LOG}"
  echo "### failback: ./scripts/failback.sh"
}

trap 'summary; exit 130' INT TERM

echo "### warm-spare failover watcher"
echo "### probe: ${URL}"
echo "### probe interval: ${PROBE_INTERVAL}s | max consecutive failures: ${MAX_FAILURES}"
echo "### post-success observation window: ${POST_SUCCESS_SECONDS}s"
echo "### fault source of truth: deployment/${FAULT_DEPLOY} .spec.replicas == 0"
SELECTOR_BEFORE="$(kubectl -n "$NS" get svc "$SVC" -o jsonpath='{.spec.selector}')"
echo "### selector before: ${SELECTOR_BEFORE}"
echo "### endpoints before:"
kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${SVC}" -o wide || true
T_SESSION_START="$(date -Is)"
echo "### started at ${T_SESSION_START}"
echo ""

while true; do
  # 1) Probe the public path.
  TS="$(date -Is)"
  CODE="$(curl -s -o /dev/null -w '%{http_code}' --max-time 2 "$URL" || true)"
  CODE="${CODE:-000}"
  echo "${TS} http=${CODE}"

  # 2) Poll the deployment so the fault instant is measured, not guessed.
  if [ -z "$T_FAULT" ]; then
    REPLICAS="$(kubectl -n "$NS" get deployment "$FAULT_DEPLOY" \
      -o jsonpath='{.spec.replicas}' --request-timeout=3s 2>/dev/null || true)"
    if [ "$REPLICAS" = "0" ]; then
      T_FAULT="$(date -Is)"
      echo ""
      echo "### FAULT OBSERVED: deployment/${FAULT_DEPLOY} replicas=0 at ${T_FAULT}"
      echo ""
    fi
  fi

  # 3) Tally the session and the failure window.
  TOTAL=$((TOTAL + 1))
  if [ "$CODE" = "200" ]; then
    OK=$((OK + 1))
    T_LAST_OK="$TS"
    FAILURES=0
    if [ "$PROMOTED" -eq 1 ] && [ -z "$T_FIRST_SUCCESS" ]; then
      T_FIRST_SUCCESS="$TS"
      echo ""
      echo "### FIRST SUCCESS after promotion at ${T_FIRST_SUCCESS}"
      echo ""
    fi
  else
    FAILED=$((FAILED + 1))
    FAILURES=$((FAILURES + 1))
    if [ -z "$T_FIRST_FAIL" ]; then
      T_FIRST_FAIL="$TS"
      T_FIRST_FAIL_EVER="$TS"
      T_LAST_OK_BEFORE_FAIL="$T_LAST_OK"
      echo ""
      echo "### FIRST FAILED PROBE at ${T_FIRST_FAIL}"
      echo ""
    fi
  fi
  # The window spans the first failed probe through the recovery probe.
  if [ -n "$T_FIRST_FAIL" ]; then
    W_TOTAL=$((W_TOTAL + 1))
    [ "$CODE" = "200" ] && W_OK=$((W_OK + 1))
  fi
  if [ "$CODE" = "200" ]; then
    T_FIRST_FAIL=""
  fi

  # 4) Detect and promote exactly once.
  if [ "$PROMOTED" -eq 0 ] && [ "$FAILURES" -ge "$MAX_FAILURES" ]; then
    T_FAULT="${T_FAULT:-$T_FIRST_FAIL}"
    T_DETECTED="$(date -Is)"
    echo ""
    echo "### DETECTED: ${FAILURES} consecutive failures at ${T_DETECTED}"
    echo "### endpoints before promotion:"
    kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${SVC}" -o wide || true
    kubectl -n "$NS" patch svc "$SVC" --type=merge \
      -p '{"spec":{"selector":{"app":"gateway","role":"spare"}}}'
    T_PROMOTED="$(date -Is)"
    echo "### PROMOTED to role=spare at ${T_PROMOTED}"
    echo "### selector now: $(kubectl -n "$NS" get svc "$SVC" -o jsonpath='{.spec.selector}')"
    echo "### endpoints after promotion:"
    kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${SVC}" -o wide || true
    PROMOTED=1
    echo ""
  fi

  # 5) Finish after the configured post-success window.
  if [ -n "$T_FIRST_SUCCESS" ]; then
    NOW="$(date +%s)"
    FS="$(date -d "$T_FIRST_SUCCESS" +%s)"
    if [ $((NOW - FS)) -ge "$POST_SUCCESS_SECONDS" ]; then
      break
    fi
  fi

  # 6) Never wait forever if the fault is not injected.
  if [ "$PROMOTED" -eq 0 ]; then
    NOW="$(date +%s)"
    STARTED="$(date -d "$T_SESSION_START" +%s)"
    if [ $((NOW - STARTED)) -ge "$NO_FAULT_TIMEOUT" ]; then
      echo ""
      echo "### ABORT: no fault observed within ${NO_FAULT_TIMEOUT}s"
      break
    fi
  fi

  sleep "$PROBE_INTERVAL"
done

T_SESSION_END="$(date -Is)"
summary
