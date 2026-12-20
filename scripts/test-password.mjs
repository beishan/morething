// Run only against an isolated local test DB with pwtester and pwother initialized to 123456.
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

const base = 'http://127.0.0.1:18972/api/v1'
const initial = '123456'
const replacement = randomUUID()

function session() {
  let cookie = ''
  async function request(path, options = {}) {
    const response = await fetch(base + path, {
      ...options, headers: { cookie, ...options.headers },
    })
    const value = response.headers.get('set-cookie')
    if (value) cookie = value.split(';')[0]
    return response
  }
  async function csrf() {
    const { headerName, token } = await (await request('/auth/csrf')).json()
    return { [headerName]: token }
  }
  return {
    async login(username, password) {
      return (await request('/auth/login', {
        method: 'POST', headers: await csrf(), body: new URLSearchParams({ username, password }),
      })).status
    },
    async change(currentPassword, newPassword, withToken = true) {
      return (await request('/me/password', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json', ...withToken ? await csrf() : {} },
        body: JSON.stringify({ username: 'pwother', currentPassword, newPassword }),
      })).status
    },
  }
}

const user = session()
assert.equal(await session().change(initial, replacement), 401)
assert.equal(await user.login('pwtester', initial), 204)
assert.equal(await user.change(initial, replacement, false), 403)
assert.equal(await user.change('incorrect', replacement), 409)
for (const invalid of ['12345', '      ', '汉'.repeat(25), '😀'.repeat(3)]) {
  assert.equal(await user.change(initial, invalid), 400)
}
assert.equal(await user.change(initial, replacement), 204)
assert.equal(await session().login('pwtester', initial), 401)
assert.equal(await session().login('pwother', initial), 204)
const fresh = session()
assert.equal(await fresh.login('pwtester', replacement), 204)
assert.equal(await fresh.change(replacement, initial), 204)
assert.equal(await session().login('pwtester', initial), 204)
console.log('Password change checks passed')
