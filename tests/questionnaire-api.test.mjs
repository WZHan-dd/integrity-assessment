import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { test } from 'node:test'

const config = Object.fromEntries((await readFile(new URL('../.local/runtime.env', import.meta.url), 'utf8'))
  .trim().split('\n').map(line => line.split(/=(.*)/s, 2)))
const base = 'http://127.0.0.1:4181/admin-api/integrity/questionnaires'

async function request(method, path = '', body, identity = 'writer', origin) {
  const token = identity === 'writer' ? config.INTEGRITY_LOCAL_WRITER : identity === 'reader' ? config.INTEGRITY_LOCAL_READER : ''
  const headers = { ...(token && { Authorization: 'Bearer ' + token }), ...(body !== undefined && { 'Content-Type': 'application/json' }) }
  if (origin) headers.Origin = origin
  const host = origin ? 'http://127.0.0.1:4173/admin-api/integrity/questionnaires' : base
  const response = await fetch(host + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(5000) })
  return { status: response.status, ...(await response.json()) }
}
function specimen() {
  return {
    name: '合成问卷 API 验收', description: '合成数据',
    questions: [
      { id: 'gate', title: '是否需要说明', type: '判断题', required: true, options: [], rows: [], optionIds: ['yes', 'no'] },
      { id: 'details', title: '说明', type: '多行文本', required: true, options: [], rows: [] },
      { id: 'rating', title: '满意度', type: '评分题', required: true, scoreMin: 0, scoreMax: 7, options: [], rows: [] }
    ],
    rules: [{
      id: 'follow', action: '显示', anchor: '', target: 'details', relation: '且',
      conditions: [{ questionId: 'gate', optionId: 'yes', operator: '选择了' }]
    }]
  }
}

test('HTTP authorizes and persists questionnaire definitions, versions, copies and soft deletes', async () => {
  const payload = specimen()
  assert.equal((await request('POST', '/validate', payload, 'reader')).status, 200)
  const created = await request('POST', '', payload)
  assert.equal(created.status, 200)
  const { id } = created.data
  const path = '/' + id
  assert.equal(created.data.version, 1)
  try {
    assert.deepEqual((await request('GET', path, undefined, 'reader')).data.rules, payload.rules)
    for (const [method, suffix, body] of [
      ['GET', path, undefined], ['POST', '', payload], ['PUT', path, { ...payload, version: 1 }],
      ['POST', path + '/copy', { version: 1 }], ['DELETE', path + '?version=1', undefined]
    ]) {
      assert.equal((await request(method, suffix, body, 'none')).status, 401)
      if (method !== 'GET') assert.equal((await request(method, suffix, body, 'reader')).status, 403)
    }
    assert.equal((await request('POST', '', payload, 'none', 'https://example.invalid')).status, 403)

    const changed = { ...payload, name: payload.name + '修订版', version: 1 }
    assert.equal((await request('PUT', path, changed)).data.version, 2)
    assert.equal((await request('PUT', path, changed)).status, 409)
    const history = (await request('GET', path + '/versions')).data
    assert.deepEqual(history.map(q => q.version), [2, 1])
    assert.equal(history[1].name, payload.name)

    const copied = await request('POST', path + '/copy', { version: 2 })
    assert.equal(copied.status, 200)
    assert.notEqual(copied.data.id, id)
    const copyPath = '/' + copied.data.id
    assert.equal(copied.data.version, 1)
    assert.equal((await request('PUT', copyPath, { ...payload, name: '只改副本', version: 1 })).status, 200)
    assert.equal((await request('GET', path)).data.name, changed.name)
    assert.equal((await request('DELETE', copyPath + '?version=2')).status, 200)
    assert.equal((await request('GET', copyPath)).status, 404)
  } finally {
    const current = await request('GET', path)
    if (current.data?.version) await request('DELETE', path + '?version=' + current.data.version)
  }
})

test('HTTP validation rejects invalid type, option references, backward jumps and overlapping actions', async () => {
  for (const [expected, change] of [
    ['questions.0.type', q => { q.questions[0].type = '非法题型' }],
    ['rules.0', q => { q.rules[0].conditions[0].optionId = 'missing' }],
    ['rules.0', q => { Object.assign(q.rules[0], { action: '跳转', anchor: 'details', target: 'gate' }) }],
    ['rules.2', q => { q.rules.push(
      { ...q.rules[0], id: 'skip', action: '跳转', anchor: 'gate', target: 'rating' },
      { ...q.rules[0], id: 'end', action: '结束', anchor: 'gate', target: '' }
    ) }]
  ]) {
    const payload = specimen()
    change(payload)
    const rejected = await request('POST', '', payload)
    assert.equal(rejected.status, 422)
    assert.equal(rejected.data.field, expected)
  }
})
