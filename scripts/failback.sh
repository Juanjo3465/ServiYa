#!/usr/bin/env bash
# Lab 06 Part B - manual failback.
#
# Restores the normal active role after a Warm Spare drill.
# There is intentionally no automatic failback: the operator decides when the
# primary is healthy again.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

NS="${NS:-serviya}"
SVC="${SVC:-gateway}"

echo "### restoring gateway-active"
kubectl -n "$NS" scale deployment gateway-active --replicas=1
kubectl -n "$NS" rollout status deployment gateway-active --timeout=240s
kubectl -n "$NS" get pods -l app=gateway -o wide

echo "### switching Service selector back to role=active at $(date -Is)"
kubectl -n "$NS" patch svc "$SVC" --type=merge \
  -p '{"spec":{"selector":{"app":"gateway","role":"active"}}}'
kubectl -n "$NS" get svc "$SVC" -o wide
kubectl -n "$NS" get endpointslice -l "kubernetes.io/service-name=${SVC}" -o wide || true
