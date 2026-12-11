#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
scripts/local-db.sh
scripts/build-service.sh -Plocal-dev package
scripts/run-service.sh &
backend_pid=$!
trap 'kill "$backend_pid" 2>/dev/null || true' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
for attempt in {1..45}; do
  if curl -fsS http://127.0.0.1:4181/internal/health/live >/dev/null 2>&1; then break; fi
  if ! kill -0 "$backend_pid" 2>/dev/null; then wait "$backend_pid"; exit 1; fi
  sleep 1
done
curl -fsS http://127.0.0.1:4181/internal/health/live >/dev/null
scripts/run-web.sh
