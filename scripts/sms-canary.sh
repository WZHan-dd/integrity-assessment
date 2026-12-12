#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
config="${INTEGRITY_SMS_CANARY_CONFIG:-$PWD/.local/mengwang-canary.env}"
[[ -f "$config" && ! -L "$config" && "$(stat -f '%Lp' "$config")" == 600 ]] || { echo '短信配置必须为本地普通文件，权限 600。' >&2; exit 1; }
mode="${1:---check}"
[[ "$mode" == --check || "$mode" == --start || "$mode" == --start-empty ]] || { echo '用法：bash scripts/sms-canary.sh --check | --start | --start-empty'; exit 2; }

# Load the existing database and development identity, then read the private file as data.
set -a
source .local/runtime.env
set +a
for key in INTEGRITY_SMS_LIVE_ENABLED INTEGRITY_SMS_CANARY_INVITE_ENABLED INTEGRITY_SMS_ACCEPTANCE_INVITE_ENABLED INTEGRITY_SMS_USER INTEGRITY_SMS_PASSWORD INTEGRITY_SMS_SINGLE_URL INTEGRITY_SMS_BATCH_URL INTEGRITY_SMS_SIGNATURE INTEGRITY_SMS_TEST_RECIPIENTS INTEGRITY_SMS_ENCODING INTEGRITY_SMS_SERVICE INTEGRITY_SMS_EXTENSION INTEGRITY_OTP_TEMPLATE; do
  unset "$key"
done
while IFS= read -r line || [[ -n "$line" ]]; do
  line="${line%$'\r'}"
  [[ -z "$line" || "$line" == \#* ]] && continue
  [[ "$line" == *=* ]] || { echo '短信配置含格式错误行。' >&2; exit 2; }
  key="${line%%=*}"
  case "$key" in
    INTEGRITY_SMS_LIVE_ENABLED|INTEGRITY_SMS_CANARY_INVITE_ENABLED|INTEGRITY_SMS_ACCEPTANCE_INVITE_ENABLED|INTEGRITY_SMS_USER|INTEGRITY_SMS_PASSWORD|INTEGRITY_SMS_SINGLE_URL|INTEGRITY_SMS_BATCH_URL|INTEGRITY_SMS_SIGNATURE|INTEGRITY_SMS_TEST_RECIPIENTS|INTEGRITY_SMS_ENCODING|INTEGRITY_SMS_SERVICE|INTEGRITY_SMS_EXTENSION|INTEGRITY_OTP_TEMPLATE)
      export "$key=${line#*=}" ;;
    *) echo '短信配置包含未知配置项。' >&2; exit 2 ;;
  esac
done < "$config"

node --input-type=module - <<'JS'
const env=process.env
const missing=['INTEGRITY_SMS_USER','INTEGRITY_SMS_PASSWORD','INTEGRITY_SMS_SINGLE_URL','INTEGRITY_SMS_BATCH_URL',
 'INTEGRITY_SMS_SIGNATURE','INTEGRITY_SMS_TEST_RECIPIENTS','INTEGRITY_OTP_TEMPLATE'].filter(k=>!env[k]?.trim())
const invalid=[]
for(const [key,name] of [['INTEGRITY_SMS_SINGLE_URL','send_single'],['INTEGRITY_SMS_BATCH_URL','send_batch']]){
  if(missing.includes(key))continue
  try{
    const u=new URL(env[key])
    if(u.protocol!=='https:'||u.username||u.password||u.search||u.hash||!u.pathname.endsWith('/'+name))invalid.push(key)
  }catch{invalid.push(key)}
}
if(env.INTEGRITY_SMS_SIGNATURE&&!/^【[^【】\r\n]{1,30}】$/.test(env.INTEGRITY_SMS_SIGNATURE))invalid.push('INTEGRITY_SMS_SIGNATURE')
const phones=(env.INTEGRITY_SMS_TEST_RECIPIENTS??'').split(',').map(x=>x.trim())
if(phones.length>20||new Set(phones).size!==phones.length||phones.some(x=>!/^1[3-9][0-9]{9}$/.test(x)))invalid.push('INTEGRITY_SMS_TEST_RECIPIENTS')
if(env.INTEGRITY_OTP_TEMPLATE&&!/^[^{}]*\{code\}[^{}]*$/.test(env.INTEGRITY_OTP_TEMPLATE))invalid.push('INTEGRITY_OTP_TEMPLATE')
if(!['UTF-8','GBK','GB18030'].includes(env.INTEGRITY_SMS_ENCODING??'UTF-8'))invalid.push('INTEGRITY_SMS_ENCODING')
console.log('真实验证码联调开关 '+(env.INTEGRITY_SMS_LIVE_ENABLED==='true'?'已打开':'已关闭'))
if(missing.length)console.log('待填写 '+missing.join(', '))
if(invalid.length)console.log('格式需检查 '+invalid.join(', '))
if(!missing.length&&!invalid.length)console.log('配置静态检查通过，尚未连接供应商')
if(missing.length||invalid.length)process.exitCode=1
JS
[[ "$mode" == --check ]] && exit 0
[[ "${INTEGRITY_SMS_LIVE_ENABLED:-false}" == true ]] || { echo '真实验证码发送开关未开启。' >&2; exit 2; }

mysql="${INTEGRITY_MYSQL_BIN:-/opt/homebrew/opt/mysql@8.4/bin}/mysql"
db="integrity_sms_canary_$(date +%s)_$$"
admin=("$mysql" "--defaults-file=$PWD/.local/mysql-admin.cnf" -Nse)
export INTEGRITY_API_PORT=4241 INTEGRITY_WEB_PORT=4242 INTEGRITY_PUBLIC_ORIGIN=http://127.0.0.1:4242
export INTEGRITY_DB_URL="jdbc:mysql://127.0.0.1:43306/$db"
export INTEGRITY_SMS_MODE=mengwang INTEGRITY_SMS_LOCAL_CANARY=true INTEGRITY_OTP_ENABLED=true
export INTEGRITY_SMS_CANARY_INVITE_ENABLED="${INTEGRITY_SMS_CANARY_INVITE_ENABLED:-false}"
export VITE_SMS_CANARY=true
export VITE_SMS_CANARY_INVITE_ENABLED="$INTEGRITY_SMS_CANARY_INVITE_ENABLED"
export INTEGRITY_OTP_KEY="$(openssl rand -hex 32)" INTEGRITY_SMS_PULL_REPORTS=false
export INTEGRITY_BALLOTS_ENABLED=true
export INTEGRITY_STANDALONE_ENABLED=true INTEGRITY_STANDALONE_TENANT=local
export INTEGRITY_STANDALONE_ORIGIN=http://127.0.0.1:4242 INTEGRITY_ADMIN_COOKIE_SECURE=false
export INTEGRITY_STANDALONE_HTPASSWD="${INTEGRITY_STANDALONE_HTPASSWD:-$PWD/.local/admin.htpasswd}"
[[ -f "$INTEGRITY_STANDALONE_HTPASSWD" ]] || { echo '请先按交接文档配置管理端账号。' >&2; exit 1; }
export INTEGRITY_EMAIL_MODE=off INTEGRITY_MESSAGES_FORMAL_ENABLED=false
# VerificationService uses the dispatcher's existing per-channel throttle.
export INTEGRITY_MESSAGES_WORKER_ENABLED=true
export INTEGRITY_SYNTHETIC_BALLOTS_ENABLED=false VITE_SYNTHETIC_BALLOTS=false
unset SPRING_APPLICATION_JSON
artifact=backend/target-local/integrity-service-local-dev-0.1.0-SNAPSHOT.jar
[[ -f "$artifact" ]] || { echo '请先用本地 profile 构建后端制品。' >&2; exit 1; }
runtime="$(mktemp -d "$PWD/.local/sms-canary.XXXXXX")"
api_pid='' web_pid=''
cleanup(){
  for pid in "$web_pid" "$api_pid"; do
    if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; fi
  done
  "${admin[@]}" "REVOKE ALL ON $db.* FROM 'integrity_app'@'127.0.0.1'; DROP DATABASE $db;" >/dev/null
}
"${admin[@]}" "CREATE DATABASE $db CHARACTER SET utf8mb4; GRANT ALL ON $db.* TO 'integrity_app'@'127.0.0.1';"
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
java -jar "$artifact" --spring.profiles.active=local --spring.datasource.url="$INTEGRITY_DB_URL" >"$runtime/service.log" 2>&1 &
api_pid=$!
ready=false
for _ in {1..30}; do
  kill -0 "$api_pid" 2>/dev/null || break
  if curl -fsS http://127.0.0.1:4241/internal/health/ready >/dev/null 2>&1; then ready=true;break;fi
  sleep 1
done
[[ "$ready" == true ]] || { echo '短信联调后端未启动，请核对配置及 4241 端口。' >&2; exit 1; }
printf '%s\n' '管理端 http://127.0.0.1:4242/' '此实例使用独立数据库。可通过管理端发布联调活动，验证码仅发送到获准号码。'

(
  unset INTEGRITY_SMS_USER INTEGRITY_SMS_PASSWORD INTEGRITY_SMS_SINGLE_URL INTEGRITY_SMS_BATCH_URL
  unset INTEGRITY_SMS_SIGNATURE INTEGRITY_SMS_TEST_RECIPIENTS INTEGRITY_SMS_LIVE_ENABLED
  unset INTEGRITY_SMS_ENCODING INTEGRITY_SMS_SERVICE INTEGRITY_SMS_EXTENSION INTEGRITY_OTP_TEMPLATE
  unset INTEGRITY_OTP_KEY INTEGRITY_DB_USER INTEGRITY_DB_PASSWORD INTEGRITY_DB_URL INTEGRITY_LOCAL_READER INTEGRITY_LOCAL_WRITER INTEGRITY_STANDALONE_HTPASSWD
  exec ./node_modules/.bin/vite --host 127.0.0.1 --port "$INTEGRITY_WEB_PORT" --strictPort
) >"$runtime/web.log" 2>&1 &
web_pid=$!
wait "$web_pid"
