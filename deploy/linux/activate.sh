#!/usr/bin/env bash
set -euo pipefail
release="${1:?usage: activate.sh integrity-REV}"
[[ "$release" =~ ^integrity-[a-f0-9]{7,40}$ ]]
home=/opt/integrity
target="$home/releases/$release"
test -f "$target/service.jar"
test -f "$target/web/index.html"
old="$(readlink "$home/current" 2>/dev/null || true)"
printf 'previous=%s next=%s\n' "${old:-none}" "$target"
systemctl stop integrity.service
next="$home/.current.$$"
trap 'rm -f "$next"' EXIT
ln -s "$target" "$next"
mv -Tf "$next" "$home/current"
systemctl start integrity.service
for ((attempt=0; attempt<45; attempt++)); do
  if curl -fsS --max-time 2 http://127.0.0.1:4181/internal/health/ready >/dev/null; then
    printf 'Release ready: %s\n' "$release"
    exit 0
  fi
  sleep 1
done
printf 'Release did not become ready. Review the journal and schema compatibility before explicit rollback.\n' >&2
exit 1
