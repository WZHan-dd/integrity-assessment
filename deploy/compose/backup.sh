#!/usr/bin/env bash
set -euo pipefail
umask 077
directory="$(cd "$(dirname "$0")" && pwd)"
target="${1:?Usage: backup.sh /absolute/path/integrity.sql.gz}"
[[ "$target" == /*.sql.gz && ! -e "$target" ]]
temporary="$(mktemp "${target}.XXXXXX")"
trap 'rm -f "$temporary"' EXIT
cd "$directory"
docker compose exec -T db sh -ec '
    export MYSQL_PWD="$MYSQL_PASSWORD"
    exec mysqldump -h127.0.0.1 -u"$MYSQL_USER" --single-transaction --quick --no-tablespaces --set-gtid-purged=OFF --hex-blob "$MYSQL_DATABASE"
' | gzip -c > "$temporary"
gzip -t "$temporary"
mv -n "$temporary" "$target"
sha256sum "$target"
