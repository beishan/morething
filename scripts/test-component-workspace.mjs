// Isolated PostgreSQL fixture only. Create invtester and invother with the same test password.
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

async function login(username) {
  const base = 'http://127.0.0.1:18973/api/v1'
  let cookie = ''
  async function request(path, method = 'GET', data, expected = 200) {
    const headers = { cookie }
    if (method !== 'GET') {
      const csrf = await request('/auth/csrf')
      headers.cookie = cookie
      headers[csrf.headerName] = csrf.token
    }
    let body = data
    if (data && !(data instanceof URLSearchParams || data instanceof FormData)) {
      headers['Content-Type'] = 'application/json'
      body = JSON.stringify(data)
    }
    const response = await fetch(base + path, { method, headers, body })
    const value = response.headers.get('set-cookie')
    if (value) cookie = value.split(';')[0]
    assert.equal(response.status, expected, method + ' ' + path + ' returned ' + response.status)
    return expected < 300 && expected !== 204 ? response.json() : null
  }
  await request('/auth/login', 'POST', new URLSearchParams({ username, password: '123456' }), 204)
  return request
}
const a = await login('invtester')
const b = await login('invother')
const ws = '/component-workspace'
const fresh = await a(ws)
const category = { name: randomUUID(), parent: 'OLED 屏幕', unit: '块', fields: [{ name: '颜色范围', type: '文本' }] }
const payload = { revision: fresh.settings.revision, category }
await a(ws + '/categories', 'PUT', payload)
await a(ws + '/categories', 'PUT', payload, 409)
await a(ws + '/view?cards=false', 'PUT', null, 204)
assert.equal((await a(ws)).settings.cards, false)
assert.equal((await b(ws)).settings.cards, true)
assert(!(await b(ws)).settings.categories.some(c => c.name === category.name))
const profile = {
  name: 'OLED 回归', category: category.name, requestKey: randomUUID(), unit: '块',
  locations: [{ name: 'A', quantity: 3 }, { name: 'B', quantity: 2 }],
  purchase: { shop: '示例', price: 3.2, date: '2026-12-20' },
  parameters: [{ name: '驱动芯片', value: 'SSD1306' }, { name: '容量', value: '0.1', unit: 'µF' }],
}
await a('/components', 'POST', { ...profile, locations: [{ name: 'A', quantity: 1.5 }] }, 400)
const created = await a('/components', 'POST', profile, 201)
assert.equal(created.quantity, 5)
assert.equal(created.purchase.date, profile.purchase.date)
assert.equal((await a('/components', 'POST', profile, 201)).id, created.id)
const path = '/components/' + created.id
const move = path + '/movements'
await b(path, 'GET', null, 404)
await b(path, 'PUT', profile, 404)
await b(move, 'GET', null, 404)
const entry = { kind: 'USE', quantity: 2, location: 'B', requestKey: randomUUID() }
await b(move, 'POST', entry, 404)
await Promise.all([a(move, 'POST', entry), a(move, 'POST', entry)])
assert.equal((await a(path)).quantity, 3)
await a(move, 'POST', { ...entry, requestKey: randomUUID() }, 422)
await a(path, 'PUT', { ...profile, expectedLocations: profile.locations }, 409)
const count = { kind: 'COUNT', quantity: 1, location: 'A', expectedBalance: 3, expectedLocal: 3, requestKey: randomUUID() }
await a(move, 'POST', { ...count, expectedLocal: 2 }, 409)
await a(move, 'POST', count)
assert.equal((await a(path)).quantity, 1)
assert.equal((await a(move)).length, 3)
const edit = { ...profile, expectedLocations: (await a(path)).locations }
await a(path, 'PUT', edit)
await a(path, 'PUT', edit)
assert.equal((await a(move)).length, 4)
assert.equal((await a('/components?keyword=SSD1306&category=' + category.name)).length, 1)
assert((await a('/components?keyword=' + encodeURIComponent('容量=100nF') + '&category=' + encodeURIComponent('显示器件'))).some(r => r.id === created.id))
const note = { title: '接线记录', kind: 'NOTE', content: 'SDA' }
await b('/resources?componentId=' + created.id, 'POST', note, 404)
const resource = await a('/resources?componentId=' + created.id, 'POST', note, 201)
const files = '/resources/' + resource.id + '/files'
const upload = new FormData()
upload.append('file', new Blob(['notes']), 'notes.md')
await a(files, 'POST', upload, 201)
await b(files, 'GET', null, 404)
const image = new FormData()
image.append('file', new Blob([Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=', 'base64')]), 'view.png')
const photo = await a(files, 'POST', image, 201)
await b(path + '/cover/' + photo.id, 'PUT', null, 404)
const saved = await a(path + '/cover/' + photo.id, 'PUT')
assert.equal(saved.cover, '/api/v1' + files + '/' + photo.id)
await b(files + '/' + photo.id, 'GET', null, 404)
const order = await a(path + '/purchases', 'POST', { purchasedOn: '2026-12-20', orderedQuantity: 10 }, 201)
const receipt = path + '/purchases/' + order.id + '/receipts'
const delivery = { requestKey: randomUUID(), quantity: 2, location: 'B' }
await a(receipt, 'POST', delivery)
await a(receipt, 'POST', delivery)
await a(receipt, 'POST', { ...delivery, location: 'A' }, 409)
assert.equal((await a(path)).locations[1].quantity, 4)
const revision = (await a(ws)).settings.revision
await a(ws + '/categories', 'PUT', { revision, original: category.name, category: null }, 409)
const renamed = { ...category, name: randomUUID() }
await a(ws + '/categories', 'PUT', { revision, original: category.name, category: renamed })
assert.equal((await a(path)).category, renamed.name)
const legacy = await a('/components', 'POST', { name: '旧版录入', storageLocation: '旧位置' }, 201)
const legacyPath = '/components/' + legacy.id + '/movements'
await a(legacyPath, 'POST', { kind: 'RECEIPT', requestKey: randomUUID(), quantity: 7 })
await a(legacyPath, 'POST', { kind: 'COUNT', requestKey: randomUUID(), quantity: 6, expectedBalance: 7 })
assert.equal((await a('/components/' + legacy.id)).locations[0].quantity, 6)
// Rich notes use the existing attachment store, and must never reference another resource's images.
function rich(blocks, id, pictures = []) {
  const body = new FormData()
  body.append('document', new Blob([JSON.stringify({ title: '接线记录', kind: 'NOTE', blocks, id })],
    { type: 'application/json' }))
  for (const picture of pictures) body.append('images', picture, 'clipboard.png')
  return body
}
const picture = image.get('file')
const blocks = [
  { type: 'heading', runs: [{ text: '接线步骤', bold: true }] },
  { type: 'image', text: '板卡', fileId: 'new:0' },
  { type: 'paragraph', runs: [{ text: '电源', underline: true }, { text: '3.3 V', italic: true }] },
  { type: 'code', text: '  start();\n    loop();', language: 'C++' },
  { type: 'table', rows: [['引脚', '信号'], ['GPIO22', 'SCL']] },
]
const richPath = '/resources/rich'
const list = '/resources?componentId=' + created.id
const doc = await a(richPath + '?componentId=' + created.id, 'POST', rich(blocks, undefined, [picture]))
assert.equal(doc.blocks[3].text, blocks[3].text)
assert.equal(doc.blocks[2].runs[1].italic, true)
assert.equal(doc.blocks[4].rows[1][1], 'SCL')
assert.equal((await a(list + '&keyword=GPIO22'))[0].id, doc.id)
const fileId = doc.blocks[1].fileId
const richFiles = '/resources/' + doc.id + '/files'
await b(richFiles + '/' + fileId, 'GET', null, 404)
await b(richPath, 'POST', rich(doc.blocks, doc.id), 404)
await a(richPath, 'POST', rich(doc.blocks, resource.id), 404)
await a(richPath, 'POST', rich([{ type: 'html', text: '<script>' }], doc.id), 400)
await a(richPath, 'POST', rich([{ type: 'table', rows: [['a'], []] }], doc.id), 400)
await a(richPath, 'POST', rich([blocks[1], { ...blocks[1], fileId: 'new:1' }], doc.id,
  [picture, new Blob(['not an image'])]), 415)
assert.equal((await a(richFiles)).length, 1)
assert.deepEqual((await a(list)).find(d => d.id === doc.id).blocks, doc.blocks)
assert.equal((await a(list)).find(d => d.id === resource.id).content, 'SDA')
const changed = await a(richPath, 'POST', rich(doc.blocks.slice(1), doc.id))
assert.equal(changed.blocks[0].fileId, fileId)
assert.equal((await a(richFiles)).length, 1)
// Removing photos affects the current component only, even for shared resources.
const gallery = path + '/photos'
const otherPath = '/components/' + legacy.id
await b(gallery, 'GET', null, 404)
await b(gallery, 'PUT', { removed: [photo.id] }, 404)
await a(otherPath + '/photos', 'PUT', { removed: [photo.id] }, 404)
await a('/resources/' + resource.id + '/components/' + legacy.id, 'PUT', null, 204)
assert.deepEqual((await a(gallery)).map(p => p.id), [photo.id, fileId])
assert.deepEqual((await a(gallery + '?after=' + photo.id)).map(p => p.id), [fileId])
await a(gallery, 'PUT', { removed: [photo.id], coverId: photo.id }, 404)
assert.equal((await a(path)).cover, saved.cover)
const changes = { removed: [photo.id], coverId: fileId }
for (let i = 0; i < 2; i++) {
  assert.equal((await a(gallery, 'PUT', changes)).cover, '/api/v1' + richFiles + '/' + fileId)
}
await a(path + '/cover/' + photo.id, 'PUT', null, 404)
assert.equal((await a(files + '?componentId=' + created.id)).length, 1)
assert.equal((await a(files + '?componentId=' + legacy.id)).length, 2)
assert.equal((await a(otherPath)).cover, saved.cover)
assert.equal((await a(gallery, 'PUT', { removed: [fileId] })).cover, null)
assert.deepEqual(await a(gallery), [])
assert.equal((await a(richFiles)).length, 1)
assert.equal((await a(list)).find(d => d.id === doc.id).blocks[0].fileId, fileId)
console.log('Component workspace, photo and rich note checks passed')
