#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root="$PWD"
mysql_bin=${INTEGRITY_MYSQL_BIN:-/opt/homebrew/opt/mysql@8.4/bin}
export INTEGRITY_TEST_MYSQL="$mysql_bin/mysql"
export INTEGRITY_TEST_CNF="$root/.local/mysql-admin.cnf"
export INTEGRITY_TEST_DB="integrity_delivery_probe_$(date +%s)_$$"
admin=("$INTEGRITY_TEST_MYSQL" "--defaults-file=$INTEGRITY_TEST_CNF" -Nse)
probe_dir="$(mktemp -d "$root/.local/delivery-probe.XXXXXX")"
export INTEGRITY_TEST_RECORD="$probe_dir/record.json"
set -a
source .local/runtime.env
set +a
export INTEGRITY_DB_URL="jdbc:mysql://127.0.0.1:43306/$INTEGRITY_TEST_DB" INTEGRITY_API_PORT=4185
export INTEGRITY_OTP_ENABLED=true INTEGRITY_OTP_KEY="$(openssl rand -hex 32)" INTEGRITY_SMS_TEST_RECIPIENTS=19960000001
export INTEGRITY_SMS_MODE=mock INTEGRITY_EMAIL_MODE=mock
pid=''
stop_probe(){
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; pid=''; fi
}
cleanup(){
  stop_probe
  "${admin[@]}" "REVOKE ALL ON $INTEGRITY_TEST_DB.* FROM 'integrity_app'@'127.0.0.1'; DROP DATABASE $INTEGRITY_TEST_DB;" >/dev/null
  rm -f "$INTEGRITY_TEST_RECORD"
}
"${admin[@]}" "CREATE DATABASE $INTEGRITY_TEST_DB CHARACTER SET utf8mb4; GRANT ALL ON $INTEGRITY_TEST_DB.* TO 'integrity_app'@'127.0.0.1';"
trap cleanup EXIT
start_probe(){
  java -jar backend/target-local/integrity-service-local-dev-0.1.0-SNAPSHOT.jar --spring.profiles.active=local >"$probe_dir/service.log" 2>&1 &
  pid=$!
  for _ in {1..30}; do
    if curl -fsS http://127.0.0.1:4185/internal/health/ready >/dev/null 2>&1; then return; fi
    kill -0 "$pid" 2>/dev/null || break
    sleep 1
  done
  printf '恢复探针未启动，请检查 %s\n' "$probe_dir/service.log" >&2
  exit 1
}
start_probe
node tests/delivery-recovery.mjs before
stop_probe
# Deterministic crash fixture: reconstruct the last committed SENDING state with an expired lease.
batch="$(node -e 'console.log(require(process.argv[1]).batch)' "$INTEGRITY_TEST_RECORD")"
[[ "$batch" =~ ^[0-9a-f-]{36}$ ]]
"${admin[@]}" "UPDATE $INTEGRITY_TEST_DB.activity_message_task SET state='SENDING',due_at=TIMESTAMPADD(SECOND,-1,CURRENT_TIMESTAMP(6)) WHERE batch_id='$batch';"
start_probe
node tests/delivery-recovery.mjs after
