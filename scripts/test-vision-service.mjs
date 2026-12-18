// Only run with the disposable loopback setup documented in docs/vision-service.md.
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { once } from 'node:events'
import { readFileSync } from 'node:fs'

const password = process.env.MORETHING_TEST_PASSWORD
assert.ok(password)
const picture = readFileSync(process.env.MORETHING_TEST_PNG)
const calls = []
const server = createServer(async (req, res) => {
  const chunks = []
  for await (const chunk of req) chunks.push(chunk)
  const body = JSON.parse(Buffer.concat(chunks))
  const [image, prompt] = body.messages[0].content
  const anthropic = image.type === 'image'
  assert.equal(req.headers[anthropic ? 'x-api-key' : 'authorization'],
    (anthropic ? '' : 'Bearer ') + 'local-fixture-only')
  if (prompt.text === 'Count the black squares. Reply with one digit only.') {
    assert.equal(body.max_tokens, 128)
    const png = Buffer.from(anthropic ? image.source.data : image.image_url.url.split(',')[1], 'base64')
    assert.equal(png.readUInt32BE(16), 240)
    assert.equal(png.readUInt32BE(20), 100)
    if (body.model === 'local-error') return res.writeHead(401).end('private upstream details')
    return res.end(JSON.stringify(anthropic ? { content: [{ type: 'text', text: '3' }] }
      : { choices: [{ message: { content: '3' } }] }))
  }
  assert.equal(anthropic ? image.source.data : image.image_url.url.split(',')[1], picture.toString('base64'))
  assert.ok(prompt.text.includes('3.3 V'))
  calls.push(body.model)
  if (body.model === 'local-error') {
    res.writeHead(503).end('private upstream details')
    return
  }
  const result = JSON.stringify({ page: 4, rows: [[0, 'spec', 'VS', '', '', '', 'V', '', '', '3.3']] })
  res.end(JSON.stringify(anthropic ? { content: [{ type: 'text', text: result }] }
    : { choices: [{ message: { content: result } }] }))
})
server.listen(18789, '127.0.0.1')
await once(server, 'listening')

async function login(port, username) {
  let cookie, csrf
  async function request(path, status = 200, method = 'GET', body) {
    const headers = {}
    if (cookie) headers.Cookie = cookie
    if (csrf) headers[csrf.headerName] = csrf.token
    if (body && !(body instanceof FormData) && !(body instanceof URLSearchParams)) {
      headers['Content-Type'] = 'application/json'
      body = JSON.stringify(body)
    }
    const res = await fetch('http://127.0.0.1:' + port + '/api/v1/' + path, { headers, method, body, redirect: 'error' })
    if (res.headers.has('set-cookie')) cookie = res.headers.get('set-cookie').split(';')[0]
    assert.equal(res.status, status, method + ' ' + path)
    const text = await res.text()
    assert.ok(!text.includes('local-fixture-only') && !text.includes('private upstream details'))
    return text && res.ok ? JSON.parse(text) : null
  }
  csrf = await request('auth/csrf')
  await request('auth/login', 204, 'POST', new URLSearchParams({ username, password }))
  csrf = await request('auth/csrf')
  return request
}
function send(user, revision, status, ordinal = 1, file = picture) {
  const form = new FormData()
  form.append('input', new Blob([JSON.stringify({ revision, page: 4, ordinal, lines: ['VS 3.3 V'] })],
    { type: 'application/json' }))
  form.append('image', new Blob([file], { type: 'image/png' }), 'page.png')
  return user('vision/page', status, 'POST', form)
}
try {
  for (const port of [18761, 18762]) {
    const use = await login(port, 'catalogtest')
    const defaults = await use('vision', 200, 'DELETE')
    assert.equal(defaults.enabled, false)
    assert.equal(defaults.destination, (port === 18761 ? 'openai' : 'anthropic') + ' · http://127.0.0.1:18789/v1/chat/completions')
    const settings = { destination: defaults.destination, enabled: true, model: 'local-fixture', pageLimit: 1 }
    await use('vision', 400, 'PUT', { ...settings, model: 'unknown' })
    await use('vision', 400, 'PUT', { ...settings, destination: 'different' })
    await use('vision', 400, 'PUT', { ...settings, pageLimit: 11 })
    const probe = { destination: defaults.destination, model: 'local-fixture' }
    await use('vision/test', 400, 'POST', { ...probe, destination: 'different' })
    await use('vision/test', 400, 'POST', { ...probe, model: 'unknown' })
    await use('vision/test', 424, 'POST', { ...probe, model: 'local-error' })
    const test = await use('vision/test', 200, 'POST', probe)
    assert.ok(test.matched && test.elapsedMs >= 0)
    assert.deepEqual(await use('vision'), defaults)
    const saved = await use('vision', 200, 'PUT', settings)
    const second = await login(port, 'catalogtest')
    assert.deepEqual(await second('vision'), saved)
    await send(second, saved.revision, 400, 2)
    await send(second, saved.revision, 400, 1, 'not a PNG')
    if (port === 18761) {
      const other = await login(port, 'other')
      assert.equal((await other('vision')).enabled, false)
      await send(other, saved.revision, 409)
    }
    const result = await send(second, saved.revision, 200)
    assert.equal(JSON.parse(result.result).rows[0][9], '3.3')
    const changed = await use('vision', 200, 'PUT', { ...settings, model: 'local-error' })
    await send(second, saved.revision, 409)
    await send(second, changed.revision, 502)
    assert.deepEqual(await use('vision', 200, 'DELETE'), defaults)
    await send(second, changed.revision, 409)
  }
  assert.deepEqual(calls, ['local-fixture', 'local-error', 'local-fixture', 'local-error'])
  console.log('Both local protocol fixtures, account scope, revocation, limits and failure redaction passed')
} finally {
  server.close()
}
