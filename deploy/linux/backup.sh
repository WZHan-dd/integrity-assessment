#!/usr/bin/env bash
set -euo pipefail
umask 077
settings="${1:?usage: backup.sh client.cnf database output.sql.gz}"
database="${2:?database}"
target="${3:?output}"
[[ "$database" =~ ^[a-zA-Z0-9_]+$ && "$target" == *.sql.gz && ! -e "$target" ]]
temporary="$(mktemp "${target}.XXXXXX")"
trap 'rm -f "$temporary"' EXIT
"${INTEGRITY_MYSQLDUMP:-mysqldump}" --defaults-file="$settings" --single-transaction --quick     --no-tablespaces --set-gtid-purged=OFF --hex-blob "$database" | gzip -c > "$temporary"
gzip -t "$temporary"
mv -n "$temporary" "$target"
