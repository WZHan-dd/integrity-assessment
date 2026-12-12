#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
jar_path=backend/target/integrity-service-0.1.0-SNAPSHOT.jar
contents=$(jar tf "$jar_path")
if [[ "$contents" == *LocalDevelopmentIdentity.class* || "$contents" == *LocalMockMessageTransport.class* || "$contents" == *LocalBallotController.class* || "$contents" == *LocalBallots.class* || "$contents" == *LocalMockInbox.class* || "$contents" == *LocalSmsCanary.class* ]]; then
  printf '默认制品含本地身份或消息适配器\n' >&2
  exit 1
fi
set -a
source .local/runtime.env
export INTEGRITY_API_PORT=4183
set +a
java -jar "$jar_path" --spring.profiles.active=local > .local/default-artifact.log 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true' EXIT
for _ in {1..30}; do
  if curl -fsS http://127.0.0.1:4183/internal/health/live >/dev/null 2>&1; then break; fi
  if ! kill -0 "$pid" 2>/dev/null; then printf '检查 .local/default-artifact.log\n' >&2; exit 1; fi
  sleep 1
done
node --input-type=module - <<'JS'
import assert from 'node:assert/strict'
const response=await fetch('http://127.0.0.1:4183/admin-api/integrity/questionnaires',{
  headers:{Authorization:'Bearer '+process.env.INTEGRITY_LOCAL_WRITER},signal:AbortSignal.timeout(5000)
})
assert.equal(response.status,401)
assert.equal((await response.json()).code,401)
const synthetic=await fetch('http://127.0.0.1:4183/public-api/integrity/activities/00000000-0000-0000-0000-000000000000/synthetic/submit',{
  method:'POST',headers:{'Content-Type':'application/json'},body:'{}',signal:AbortSignal.timeout(5000)
})
assert.ok([401,403,404].includes(synthetic.status),String(synthetic.status))
console.log('默认制品不含开发身份、合成作答入口和 Mock 消息适配器，即使传入本地 profile 和有效开发凭证，仍返回 401')
JS
