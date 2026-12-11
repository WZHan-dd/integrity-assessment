import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { readFile } from 'node:fs/promises'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createInterface } from 'node:readline'
import { fileURLToPath } from 'node:url'

test('local process serves the operational contract and rejects unknown routes', { timeout: 15000 }, async (t) => {
  const root = fileURLToPath(new URL('../', import.meta.url))
  const contract = JSON.parse(await readFile(new URL('../contracts/operations.openapi.json', import.meta.url)))
  const [healthPath] = Object.keys(contract.paths)
  const statusSchema = contract.paths[healthPath].get.responses['200'].content['application/json'].schema
  const process = spawn('sh', ['backend/run-local.sh'], {
    cwd: root,
    env: { ...globalThis.process.env, INTEGRITY_LOCAL_PORT: '0' },
    stdio: ['ignore', 'pipe', 'pipe']
  })
  const stopped = once(process, 'exit')
  t.after(async () => {
    process.kill()
    await stopped
  })
  const diagnostics = []
  process.stderr.on('data', (data) => diagnostics.push(String(data)))
  const lines = createInterface({ input: process.stdout })
  t.after(() => lines.close())
  const origin = await Promise.race([
    once(lines, 'line').then(([line]) => line.match(/http:\/\/127\.0\.0\.1:\d+/)?.[0]),
    stopped.then(([code]) => { throw Error('Backend exited (' + code + '): ' + diagnostics.join('')) })
  ])
  assert.ok(origin)
  const live = await fetch(origin + healthPath, { signal: AbortSignal.timeout(4000) })
  assert.equal(live.status, 200)
  assert.equal(live.headers.get('Cache-Control'), 'no-store')
  assert.equal(live.headers.get('Content-Type'), 'application/json')
  assert.equal((await live.json()).status, statusSchema.properties.status.const)

  for (const [path, method, status] of [
    [healthPath, 'POST', 405],
    [healthPath + '/extra', 'GET', 404],
    ['/admin-api/integrity/activities', 'GET', 404]
  ]) {
    const response = await fetch(origin + path, { method, signal: AbortSignal.timeout(4000) })
    assert.equal(response.status, status)
    assert.equal(response.headers.get('Content-Type'), 'application/problem+json')
    if (status === 405) assert.equal(response.headers.get('Allow'), 'GET')
    const problem = await response.json()
    assert.equal(problem.status, status)
    assert.equal(problem.requestId, response.headers.get('X-Request-ID'))
    assert.match(problem.requestId, /^[0-9a-f-]{36}$/)
  }
})
