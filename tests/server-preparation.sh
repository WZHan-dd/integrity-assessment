#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root="$PWD"
mysql_bin=${INTEGRITY_MYSQL_BIN:-/opt/homebrew/opt/mysql@8.4/bin}
admin=("$mysql_bin/mysql" "--defaults-file=$root/.local/mysql-admin.cnf" -Nse)
source_db="integrity_backup_probe_$(date +%s)_$$"
restore_db="${source_db}_restored"
temporary="$(mktemp -d "$root/.local/server-probe.XXXXXX")"
umask 077
pid=''
cleanup(){
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; fi
  "${admin[@]}" "DROP DATABASE IF EXISTS $source_db; DROP DATABASE IF EXISTS $restore_db;" >/dev/null
  rm -f "$temporary/operators" "$temporary/fixture.sql.gz"
}
trap cleanup EXIT
"${admin[@]}" "CREATE DATABASE $source_db; CREATE DATABASE $restore_db; CREATE TABLE $source_db.fixture (id INT PRIMARY KEY); INSERT INTO $source_db.fixture VALUES(42);"
INTEGRITY_MYSQLDUMP="$mysql_bin/mysqldump" bash deploy/linux/backup.sh "$root/.local/mysql-admin.cnf" "$source_db" "$temporary/fixture.sql.gz"
INTEGRITY_MYSQL="$mysql_bin/mysql" bash deploy/linux/restore.sh "$root/.local/mysql-admin.cnf" "$restore_db" "$temporary/fixture.sql.gz" --confirm-empty-target
[[ "$("${admin[@]}" "SELECT id FROM $restore_db.fixture")" == 42 ]]
if INTEGRITY_MYSQL="$mysql_bin/mysql" bash deploy/linux/restore.sh "$root/.local/mysql-admin.cnf" "$restore_db" "$temporary/fixture.sql.gz" --confirm-empty-target 2>/dev/null; then
  printf '恢复脚本接受了非空库\n' >&2
  exit 1
fi
printf 'MySQL 压缩备份、恢复到空库、非空库保护通过\n'
set -a
source .local/runtime.env
set +a
export INTEGRITY_API_PORT=4186 INTEGRITY_STANDALONE_ENABLED=true INTEGRITY_STANDALONE_ORIGIN=https://admin-fixture.example.invalid INTEGRITY_STANDALONE_HTPASSWD="$temporary/operators"
printf '%s\n' 'fixture-password-123!' | htpasswd -nBi -C 12 fixture >"$temporary/operators"
java -jar backend/target/integrity-service-0.1.0-SNAPSHOT.jar --spring.profiles.active=independent >"$temporary/service.log" 2>&1 &
pid=$!
for _ in {1..30}; do
  if curl -fsS http://127.0.0.1:4186/internal/health/ready >/dev/null 2>&1; then break; fi
  if ! kill -0 "$pid" 2>/dev/null; then printf '检查 %s\n' "$temporary/service.log" >&2; exit 1; fi
  sleep 1
done
node --input-type=module - <<'JS'
import assert from 'node:assert/strict'
const path='http://127.0.0.1:4186/admin-api/integrity/questionnaires'
const headers={Authorization:'Basic '+Buffer.from('fixture:fixture-password-123!').toString('base64')}
assert.equal((await fetch(path)).status,401)
assert.equal((await fetch(path,{headers})).status,200)
assert.equal((await fetch(path,{method:'POST',headers:{...headers,Origin:'https://wrong.example.invalid','Content-Type':'application/json'},body:'{}'})).status,401)
const valid=await fetch(path,{method:'POST',headers:{...headers,Origin:'https://admin-fixture.example.invalid','Content-Type':'application/json'},body:'{}'})
assert.equal(valid.status,422)
console.log('默认制品独立账号：回环 HTTP 管理 API 认证、Origin 防跨站、同源写入校验通过')
JS
