#!/usr/bin/env bash
# One-shot bootstrap for the Lab 05 / Lab 06 minimal stack on minikube.
#
#   ./scripts/apply-minikube.sh
#
# Requires: docker, minikube, kubectl, python3 (PyYAML).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

need() { command -v "$1" >/dev/null 2>&1 || { echo "missing: $1"; exit 1; }; }
need docker
need minikube
need kubectl
need python3

echo "==> starting minikube (single node, 7 GB, NodePorts published on 127.0.0.1)"
# --ports publishes the NodePorts on the host. Required on Windows/macOS with
# the Docker driver (the node IP is not reachable there); harmless on Linux
# because the same NodePorts are also reachable through $(minikube ip).
minikube start --driver=docker --cpus=4 --memory=7168 \
  --ports=30080:30080 --ports=30082:30082
kubectl config use-context minikube

echo "==> building the three images"
docker build -t serviya-backend:latest backend/serviya
docker build -t serviya-gateway:latest backend/api-gateway
docker build -t serviya-notifications-service:latest backend/notifications-service

echo "==> loading images into minikube"
minikube image load serviya-backend:latest
minikube image load serviya-gateway:latest
minikube image load serviya-notifications-service:latest

echo "==> namespace + secret"
kubectl apply -f k8s/namespace.yaml
python3 scripts/generate-secrets.py
kubectl apply -f k8s/secrets.yaml

echo "==> manifests"
kubectl apply -k k8s/

echo "==> waiting for backing services"
kubectl -n serviya rollout status deploy/mysql-serviya --timeout=300s
kubectl -n serviya rollout status deploy/mysql-notifications --timeout=300s
kubectl -n serviya rollout status deploy/rabbitmq --timeout=300s

echo "==> waiting for the application tier"
kubectl -n serviya rollout status deploy/backend --timeout=420s
kubectl -n serviya rollout status deploy/notifications-service --timeout=300s
kubectl -n serviya rollout status deploy/gateway-active --timeout=300s
kubectl -n serviya rollout status deploy/gateway-spare --timeout=300s

MINIKUBE_IP="$(minikube ip)"
cat <<EOF

Ready.
  Gateway (active):          http://${MINIKUBE_IP}:30080
  Notifications (NodePort):  http://${MINIKUBE_IP}:30082
  Gateway pod management:    kubectl -n serviya port-forward svc/backend 9090:9090

Create a test user + token:
  BASE=http://${MINIKUBE_IP}:30080 ./scripts/create-test-user.sh

If the images were rebuilt, a rollout is needed:
  kubectl -n serviya rollout restart deploy/backend deploy/gateway-active deploy/gateway-spare deploy/notifications-service
EOF
