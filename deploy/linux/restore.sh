#!/usr/bin/env bash
set -euo pipefail
settings="${1:?usage: restore.sh client.cnf empty_database input.sql.gz --confirm-empty-target}"
database="${2:?empty database}"
source="${3:?source}"
[[ "$database" =~ ^[a-zA-Z0-9_]+$ && "${4:-}" == --confirm-empty-target ]]
gzip -t "$source"
mysql=("${INTEGRITY_MYSQL:-mysql}" "--defaults-file=$settings")
count="$("${mysql[@]}" -Nse "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$database'")"
[[ "$count" == 0 ]] || { printf 'Restore target must be empty.\n' >&2; exit 1; }
gzip -dc "$source" | "${mysql[@]}" "$database"
