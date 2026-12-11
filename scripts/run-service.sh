#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
set -a
source "$root/.local/runtime.env"
set +a
exec "${JAVA_HOME:+$JAVA_HOME/bin/}java" -jar "$root/backend/target-local/integrity-service-local-dev-0.1.0-SNAPSHOT.jar" --spring.profiles.active=local "$@"
