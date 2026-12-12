#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root="$PWD"
export INTEGRITY_TEST_MYSQL="${INTEGRITY_MYSQL_BIN:-/opt/homebrew/opt/mysql@8.4/bin}/mysql"
export INTEGRITY_TEST_CNF="$root/.local/mysql-admin.cnf"
export INTEGRITY_TEST_DB="integrity_ballot_test_$(date +%s)_$$"
export INTEGRITY_TEST_RECORD="$(mktemp -d "$root/.local/ballot-test.XXXXXX")/record.json"
admin=("$INTEGRITY_TEST_MYSQL" "--defaults-file=$INTEGRITY_TEST_CNF" -Nse)
set -a
source .local/runtime.env
set +a
export INTEGRITY_DB_URL="jdbc:mysql://127.0.0.1:43306/$INTEGRITY_TEST_DB" INTEGRITY_API_PORT="${INTEGRITY_BALLOT_API_PORT:-4191}" INTEGRITY_WEB_PORT="${INTEGRITY_BALLOT_WEB_PORT:-4192}"
export INTEGRITY_OTP_ENABLED=true INTEGRITY_OTP_KEY="$(openssl rand -hex 32)" INTEGRITY_SMS_TEST_RECIPIENTS=19960000001,19960000002,19960000003,19960000004,19960000005,19960000006
export INTEGRITY_PUBLIC_ORIGIN="http://127.0.0.1:$INTEGRITY_WEB_PORT"
export INTEGRITY_SMS_MODE=mock INTEGRITY_EMAIL_MODE=mock VITE_SYNTHETIC_BALLOTS=true
built=backend/target-local/integrity-service-local-dev-0.1.0-SNAPSHOT.jar
pid='' web=''
stop(){
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; pid=''; fi
}
cleanup(){
  stop
  if [[ -n "$web" ]]; then kill "$web" 2>/dev/null || true; wait "$web" 2>/dev/null || true; fi
  "${admin[@]}" "REVOKE ALL ON $INTEGRITY_TEST_DB.* FROM 'integrity_app'@'127.0.0.1'; DROP DATABASE $INTEGRITY_TEST_DB;"
}
"${admin[@]}" "CREATE DATABASE $INTEGRITY_TEST_DB CHARACTER SET utf8mb4; GRANT ALL ON $INTEGRITY_TEST_DB.* TO 'integrity_app'@'127.0.0.1';"
trap cleanup EXIT
start(){
  java -jar "$built" --spring.profiles.active=local --integrity.synthetic-ballots.enabled="${1:-true}" >"${INTEGRITY_TEST_RECORD%/*}/service.log" 2>&1 &
  pid=$!
  for _ in {1..30}; do
    if curl -fsS http://127.0.0.1:$INTEGRITY_API_PORT/internal/health/ready >/dev/null 2>&1; then return; fi
    kill -0 "$pid" 2>/dev/null || break
    sleep 1
  done
  tail -45 "${INTEGRITY_TEST_RECORD%/*}/service.log" >&2
  exit 1
}
start false
stop
"$INTEGRITY_TEST_MYSQL" "--defaults-file=$INTEGRITY_TEST_CNF" "$INTEGRITY_TEST_DB" < tests/fixtures/local-ballots.sql
start
node tests/synthetic-ballots.mjs run
stop
start
node tests/synthetic-ballots.mjs restart
if [[ "${1:-}" == --browser ]]; then
  ./node_modules/.bin/vite --host 127.0.0.1 --port "$INTEGRITY_WEB_PORT" --strictPort >"${INTEGRITY_TEST_RECORD%/*}/web.log" 2>&1 &
  web=$!
  for _ in {1..30}; do
    if curl -fsS http://127.0.0.1:$INTEGRITY_WEB_PORT/ >/dev/null 2>&1; then break; fi
    kill -0 "$web"
    sleep 1
  done
  node tests/synthetic-ballots.mjs browser
  printf '保持此进程运行。输入 restart 可重启测试后端并保留隔离库，Ctrl+C 退出并清理库。\n'
  while IFS= read -r command; do
    if [[ "$command" == restart ]]; then stop; start; fi
  done
fi
