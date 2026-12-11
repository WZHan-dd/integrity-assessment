#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
set -a
source "$root/.local/runtime.env"
set +a
runtime="$(mktemp -d "$root/.local/service-run.XXXXXX")"
pid=''
cleanup(){
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; fi
  rm -f "$runtime/service.jar"
  rmdir "$runtime"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
cp "$root/backend/target-local/integrity-service-local-dev-0.1.0-SNAPSHOT.jar" "$runtime/service.jar"
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -jar "$runtime/service.jar" --spring.profiles.active=local "$@" &
pid=$!
wait "$pid"
