#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
test_db="integrity_migration_probe_$(date +%s)_$$"
mysql_bin=${INTEGRITY_MYSQL_BIN:-/opt/homebrew/opt/mysql@8.4/bin}
admin=("$mysql_bin/mysql" "--defaults-file=$root/.local/mysql-admin.cnf" -Nse)
set -a
source .local/runtime.env
set +a
export INTEGRITY_DB_URL="jdbc:mysql://127.0.0.1:43306/$test_db" INTEGRITY_API_PORT=4182
pid=''
stop_probe(){
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; pid=''; fi
}
cleanup(){
  stop_probe
  "${admin[@]}" "REVOKE ALL ON $test_db.* FROM 'integrity_app'@'127.0.0.1'; DROP DATABASE $test_db;" >/dev/null
}
"${admin[@]}" "CREATE DATABASE $test_db CHARACTER SET utf8mb4; GRANT ALL ON $test_db.* TO 'integrity_app'@'127.0.0.1';"
trap cleanup EXIT
start_probe(){
  java -jar "$root/backend/target-local/integrity-service-local-dev-0.1.0-SNAPSHOT.jar" --spring.profiles.active=local "$@" > .local/migration-probe.log 2>&1 &
  pid=$!
  for _ in {1..30}; do
    if curl -fsS http://127.0.0.1:4182/internal/health/live >/dev/null 2>&1; then return; fi
    kill -0 "$pid" 2>/dev/null || break
    sleep 1
  done
  printf '迁移探针未启动，请检查 .local/migration-probe.log\n' >&2
  exit 1
}
start_probe --spring.flyway.target=2 --integrity.messages.worker-enabled=false
[[ "$("${admin[@]}" "SELECT GROUP_CONCAT(version ORDER BY installed_rank) FROM $test_db.flyway_schema_history WHERE success=1;")" == "1,2" ]]
"${admin[@]}" "INSERT INTO $test_db.questionnaire (tenant_id,id,current_version) VALUES ('local','00000000-0000-4000-8000-000000000001',1);
INSERT INTO $test_db.questionnaire_version (tenant_id,questionnaire_id,version_no,definition) VALUES ('local','00000000-0000-4000-8000-000000000001',1,JSON_OBJECT('name','升级探针','description','','questions',JSON_ARRAY(),'rules',JSON_ARRAY()));"
stop_probe
start_probe
[[ "$("${admin[@]}" "SELECT GROUP_CONCAT(version ORDER BY installed_rank) FROM $test_db.flyway_schema_history WHERE success=1;")" == "1,2,3,4,5,6,7,8" ]]
[[ "$("${admin[@]}" "SELECT COUNT(*) FROM $test_db.questionnaire q JOIN $test_db.questionnaire_version v ON v.questionnaire_id=q.id AND v.tenant_id=q.tenant_id AND q.current_version=v.version_no WHERE q.deleted_at IS NULL AND JSON_UNQUOTE(JSON_EXTRACT(v.definition,'$.name'))='升级探针';")" == "1" ]]
printf 'MySQL 空库 V1/V2 初始化、V2→V8 增量迁移及原问卷记录保留通过\n'
