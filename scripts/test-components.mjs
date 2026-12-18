// Node 22+, disposable localhost database only. This rotates the test user's token.
// Seed catalogtest and other with legacy components 1 and 2 (quantity 7) before V24.
import { execFileSync } from 'node:child_process'
import assert from 'node:assert/strict'

const password = process.env.MORETHING_TEST_PASSWORD
assert.ok(password)
const root = 'http://127.0.0.1:18761/api/v1'
let cookie
let csrf
async function request(path, status, method = 'GET', body, token) {
  const headers = {}
  if (token !== undefined) {
    if (token) headers.Authorization = 'Bearer ' + token
  } else {
    if (cookie) headers.Cookie = cookie
    if (csrf) headers[csrf.headerName] = csrf.token
  }
  if (body && !(body instanceof URLSearchParams)) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(body)
  }
  const response = await fetch(root + path, { method, body, headers, redirect: 'error' })
  if (token === undefined && response.headers.has('set-cookie')) cookie = response.headers.get('set-cookie').split(';')[0]
  assert.equal(response.status, status, method + ' ' + path + ' returned ' + response.status)
  if (status < 300 && status !== 204) return response.json()
}

csrf = await request('/auth/csrf', 200)
await request('/auth/login', 204, 'POST', new URLSearchParams({ username: 'catalogtest', password }))
csrf = await request('/auth/csrf', 200)
const legacy = await request('/components?keyword=legacy', 200)
assert.deepEqual(legacy.map(c => [c.id, c.quantity, c.parameters]), [['1', 7, []]])
const profile = { name: '稳压器', model: 'TEST-33', manufacturer: 'TestCo', packageType: 'SOT-23',
  minimumQuantity: 5, parameters: [{ name: '输出电压', value: '3.3', unit: 'V' }] }
await request('/components', 400, 'POST', { ...profile, parameters: [null] })
await request('/components', 400, 'POST', { ...profile, parameters: Array(41).fill(profile.parameters[0]) })
const { id } = await request('/components', 201, 'POST', profile)
await request('/components/' + id, 200, 'PUT', { ...profile, storageLocation: 'A1' })
const movement = { requestKey: crypto.randomUUID(), kind: 'RECEIPT', quantity: 3 }
for (let i = 0; i < 2; i++) await request('/components/' + id + '/movements', 200, 'POST', movement)
const resource = { title: '引脚', kind: 'PINOUT', content: '1 GND' }
const linked = await request('/resources', 201, 'POST', resource)
await request('/resources', 201, 'POST', { ...resource, title: 'private' })
await request('/resources/' + linked.id + '/components/' + id, 204, 'PUT')
const api = '/codex/components'
const read = (path, token, status = 200) => request(api + path, status, 'GET', undefined, token)
await read('', '', 401)
await request(api, 401)
const issue = async () => (await request('/component-access', 200, 'POST')).token
const first = await issue()
const token = await issue()
await read('', first, 401)
await read('/2', token, 404)
await request('/components', 401, 'POST', profile, token)
await request('/components', 401, 'GET', undefined, token)
for (const term of ['testco', 'sot-23', '输出电压']) {
  const results = await read('?lowStock=true&keyword=' + encodeURIComponent(term), token)
  assert.equal(results.items[0].id, id)
}
const detail = await read('/' + id, token)
assert.equal(detail.component.quantity, 3)
assert.equal(detail.component.storageLocation, 'A1')
assert.deepEqual(detail.component.parameters, profile.parameters)
assert.deepEqual(detail.resources.items, [linked])
const cli = (...args) => JSON.parse(execFileSync(process.execPath, ['scripts/components.mjs', ...args], {
  env: { ...process.env, MORETHING_URL: new URL(root).origin, MORETHING_TOKEN: token },
}))
assert.equal(cli('search', 'TEST-33').items[0].id, id)
assert.deepEqual(cli('detail', id), detail)
await request('/component-access', 204, 'DELETE')
await read('/' + id, token, 401)
console.log('Component API checks passed')
