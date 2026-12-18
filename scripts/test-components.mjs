// Node 22+, disposable localhost database only. This rotates the test user's token.
// Seed catalogtest and other with legacy components 1 and 2 (quantity 7) before V24.
import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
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
  if (body && !(body instanceof FormData) && !(body instanceof URLSearchParams)) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(body)
  }
  const response = await fetch(root + path, { method, body, headers, redirect: 'error' })
  if (token === undefined && response.headers.has('set-cookie')) cookie = response.headers.get('set-cookie').split(';')[0]
  if (Array.isArray(status)) {
    assert.ok(status.includes(response.status), method + ' ' + path + ' returned ' + response.status)
    await response.text()
    return response.status
  }
  assert.equal(response.status, status, method + ' ' + path + ' returned ' + response.status)
  if (status < 300 && status !== 204) return response.json()
}

csrf = await request('/auth/csrf', 200)
await request('/auth/login', 204, 'POST', new URLSearchParams({ username: 'catalogtest', password }))
csrf = await request('/auth/csrf', 200)
const legacy = await request('/components?keyword=legacy', 200)
assert.deepEqual(legacy.map(c => [c.id, c.quantity, c.parameters]), [['1', 7, []]])
if (process.env.MORETHING_TEST_LEGACY_SHEET === '1') {
  const legacySheet = await request('/datasheets/1/baseline', 200)
  assert.equal(legacySheet.sheet.pins[0].name, 'GND')
  assert.equal(legacySheet.component.quantity, 7)
  assert.ok(legacySheet.sheet.pins[0].sourceId)
  assert.deepEqual(await request('/datasheets/1/history', 200), [])
}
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
// Optionally exercise the confirm endpoint with a local, non-sensitive sample PDF.
if (process.env.MORETHING_TEST_PDF) {
  const file = readFileSync(process.env.MORETHING_TEST_PDF)
  const sheet = { model: 'REG-33-' + crypto.randomUUID().slice(0, 8), modelPage: 1, packageType: 'SOT-223', packagePage: 1,
    parameters: [{ name: '输出电压', value: '3.3', unit: 'V', page: 1 }],
    pins: [{ number: '1', name: 'GND', description: '接地', page: 2 }] }
  const draft = { confirmed: true, requestKey: crypto.randomUUID(), name: '稳压器', title: '手册', sheet }
  const submit = (fields, status, data = file) => {
    const form = new FormData()
    form.append('file', new Blob([data], { type: 'application/pdf' }), 'test.pdf')
    form.append('draft', new Blob([JSON.stringify({ ...draft, ...fields })], { type: 'application/json' }))
    return request('/datasheets', status, 'POST', form)
  }
  const vision = { ...sheet, parameters: [{ name: 'THRES', value: 'Min 2 · Typ 3 · Max 4', min: '2',
    typ: '3', max: '4', conditions: 'VCC=5V', variant: 'REG-33', unit: 'V', page: 1 },
    { name: 'V+', nom: '3.3', value: 'Nom 3.3', unit: 'V', page: 1 }],
    pins: [{ ...sheet.pins[0], packageType: 'D' }, { ...sheet.pins[0], packageType: 'DCN', number: '3' }] }
  await submit({ sheet: { ...vision, parameters: [{ ...vision.parameters[0], conditions: 'x'.repeat(501) }] } }, 400)
  const before = await read('?keyword=REG-33', token)
  await submit({ confirmed: false }, 400)
  await submit({ componentId: '2' }, 404)
  await submit({}, 415, 'invalid')
  await submit({ sheet: { ...sheet, pins: [null] } }, 400)
  assert.deepEqual(await read('?keyword=REG-33', token), before)
  const saved = await submit({}, 201)
  await submit({}, 409)
  const result = cli('detail', saved.componentId)
  assert.equal(result.component.quantity, 0)
  assert.deepEqual(result.resources.items[0].datasheet, sheet)
  assert.equal(result.resources.items[0].kind, 'DATASHEET')
  const files = await request('/resources/' + saved.resourceId + '/files', 200)
  assert.equal(files[0].sizeBytes, file.length)
  const download = await fetch(root + '/resources/' + saved.resourceId + '/files/' + files[0].id,
    { headers: { Cookie: cookie } })
  assert.equal(download.status, 200)
  assert.ok(file.equals(Buffer.from(await download.arrayBuffer())))
  const linked = await submit({ componentId: id, requestKey: crypto.randomUUID(), sheet: vision }, 201)
  assert.equal(linked.componentId, id)
  const after = await read('/' + id, token)
  assert.deepEqual(after.component, detail.component)
  assert.deepEqual(after.resources.items[0].datasheet, vision)
  const path = '/datasheets/' + saved.componentId
  const history = () => request(path + '/history', 200)
  const state = () => request(path + '/baseline', 200)
  const firstState = await state()
  assert.equal(firstState.sheet.pins[0].sourceId, saved.resourceId)
  await request('/datasheets/2/baseline', 404)
  assert.deepEqual(await request('/datasheets/2/history', 200), [])
  const matches = async value => (await request('/datasheets/matches?model=' + encodeURIComponent(value), 200)).items
  assert.deepEqual((await matches('OLD-1')).map(m => m.id), ['1'])
  assert.equal((await matches('reg -33' + sheet.model.slice(6)))[0].id, saved.componentId)
  assert.deepEqual(await matches(sheet.model + 'A'), [])
  await submit({ requestKey: crypto.randomUUID() }, 409)
  await submit({ requestKey: crypto.randomUUID(), allowDuplicate: true }, 201)
  assert.equal((await matches(sheet.model)).length, 2)

  const moves = '/components/' + saved.componentId + '/movements'
  await request(moves, 200, 'POST', { ...movement, requestKey: crypto.randomUUID(), quantity: 7 })
  const ledger = await request(moves, 200)
  const update = { ...sheet, parameters: [{ ...sheet.parameters[0], value: '5' }, vision.parameters[0]],
    pins: [{ ...sheet.pins[0], name: 'VCC' }, { ...sheet.pins[0], number: '2' }] }
  const fields = { componentId: saved.componentId, sheet: update, requestKey: crypto.randomUUID() }
  const merge = { revision: firstState.revision, parameters: [0], pins: [1] }
  await submit({ ...fields, merge, confirmed: false }, 400)
  await submit({ ...fields, merge, componentId: '2' }, 404)
  await submit({ ...fields, merge, sheet: { ...update, packageType: 'D' } }, 400)
  await submit({ ...fields, merge: { ...merge, pins: [2] } }, 400)
  await submit({ ...fields, merge: { ...merge, pins: [0, 0] } }, 400)
  assert.equal((await history()).length, 1)
  assert.deepEqual((await state()).sheet, firstState.sheet)
  const updated = await submit({ ...fields, merge }, 201)
  await submit({ ...fields, merge }, 409)
  await submit({ ...fields, merge, requestKey: crypto.randomUUID() }, 409)
  const next = await state()
  assert.equal(next.component.quantity, 7)
  assert.deepEqual(await request(moves, 200), ledger)
  assert.equal(next.sheet.parameters.length, 1)
  assert.equal(next.sheet.parameters[0].value, '5')
  assert.deepEqual(next.sheet.pins.map(p => [p.name, p.sourceId]), [['GND', saved.resourceId], ['GND', updated.resourceId]])
  const versions = await history()
  assert.equal(versions.length, 2)
  assert.deepEqual(versions[0].previous, firstState.sheet)
  assert.deepEqual(versions[0].current, next.sheet)
  const view = cli('detail', saved.componentId)
  assert.deepEqual(view.currentSheet, next.sheet)
  assert.equal(view.component.parameters[0].value, '5')
  assert.deepEqual(view.resources.items.map(r => r.datasheet), [update, sheet])
  assert.equal((await request('/resources/' + saved.resourceId + '/files', 200))[0].id, files[0].id)
  await submit({ ...fields, requestKey: crypto.randomUUID() }, 201)
  assert.deepEqual(await state(), next)
  const concurrent = await Promise.all(['6', '7'].map(value => submit({
    ...fields, requestKey: crypto.randomUUID(), merge: { ...merge, revision: next.revision, pins: [] },
    sheet: { ...update, parameters: [{ ...sheet.parameters[0], value }] },
  }, [201, 409])))
  assert.deepEqual(concurrent.sort(), [201, 409])
  assert.equal((await history()).length, 3)
  assert.deepEqual(await request(moves, 200), ledger)
  const series = 'UNIT-' + crypto.randomUUID().slice(0, 8)
  const spec = (name, value, unit, columns = {}) => ({ name, value, unit, page: 1, ...columns })
  const add = async (suffix, parameters, pins = sheet.pins, packageType = 'QFN-8') => {
    const record = await submit({ requestKey: crypto.randomUUID(),
      sheet: { ...sheet, model: series + suffix, parameters, pins, packageType } }, 201)
    return record.componentId
  }
  const reference = await add('-A', [spec('输出电压', '3.3', 'V'), spec('输出电流', '500', 'mA'),
    spec('参考电压', '1', 'V')])
  const alt = await add('-B', [spec('VOUT', '3300', 'mV'), spec('Output Current', '0.8', 'A'),
    spec('静态电流', '25', 'μA'), spec('电阻', '1', 'MΩ'), spec('电容', '100', 'nF'),
    spec('VIN', '1.8 – 3.6', 'V'),
    spec('VREF', 'Nom 1', 'V', { nom: '1' }),
    spec('FSW', '', 'kHz', { min: '100', max: '300', conditions: '25°C' }),
    spec('开关频率', '', 'kHz', { min: '200', max: '400', conditions: '80°C' })],
    [{ ...sheet.pins[0], name: 'VCC' }])
  await request('/components/' + alt + '/movements', 200, 'POST', { ...movement, requestKey: crypto.randomUUID() })
  await add('-C', [spec('VOUT', '3.3', 'V')], [], 'SOIC')
  const filtered = (...conditions) => cli('filter', '--keyword', series, '--package', 'qfn -8', '--min-stock', '2',
    ...conditions.flatMap(c => ['--param', c])).items.map(r => r.component.id)
  assert.deepEqual(filtered('输出电压=3.30V', 'IOUT>=800mA', 'IQ<0.026mA', 'Resistance=1000kΩ',
    '容值=0.1µF', '输入电压.min<=1800mV', '输入电压.max>=3.6V', '参考电压.nom=1000mV'), [alt])
  assert.deepEqual(filtered('IQ=25µA', 'IQ=25uA', 'IQ=2.5e-5A'), [alt])
  assert.deepEqual(filtered('VREF.typ=1V'), [])
  assert.deepEqual(filtered('VREF=1V'), [])
  assert.deepEqual(filtered('阻值=1mΩ'), [])
  assert.deepEqual(filtered('电容=100nH'), [])
  assert.deepEqual(filtered('开关频率.min<=100kHz', 'FSW.max>=400kHz'), [])
  assert.deepEqual(filtered('FSW.min<=0.1MHz', 'FSW.max>=300kHz'), [alt])
  const refComponent = cli('detail', reference).component
  await request('/components/' + reference, 200, 'PUT', { ...refComponent, category: 'regulator' })
  const differentCategory = await request('/components', 201, 'POST', { ...profile, model: series + '-D',
    category: 'sensor', packageType: 'QFN-8' })
  await request('/components/' + differentCategory.id + '/movements', 200, 'POST',
    { ...movement, requestKey: crypto.randomUUID() })
  const hits = cli('alternatives', reference, '--keyword', series, '--min-stock', '1').items
  assert.deepEqual(hits.map(h => h.component.id), [alt])
  assert.deepEqual(hits[0].comparison.pinDifferences, ['1'])
  assert.deepEqual(hits[0].comparison.parameters.map(p => p.status), ['相同', '不同', '不同'])
  await read('/filter?source=2', token, 404)
  await read('/filter?param=VOUT%3D3.3bad', token, 400)
  await read('/filter?minStock=-1', token, 400)
  await read('/filter', '', 401)
  assert.deepEqual(cli('filter', '--keyword', 'OLD-1').items.map(x => x.component.id), ['1'])
  const aliasBase = await request('/datasheets/' + reference + '/baseline', 200)
  console.log(execFileSync(process.execPath, ['--experimental-strip-types', 'frontend/scripts/test-merge.mjs', '--rules'],
    { input: JSON.stringify(aliasBase.rules), encoding: 'utf8' }).trim())
  const aliasMerge = { revision: aliasBase.revision, parameters: [0], pins: [] }
  await submit({ componentId: reference, requestKey: crypto.randomUUID(), merge: aliasMerge,
    sheet: { ...aliasBase.sheet, parameters: [spec('Vout', '5000', 'mV')] } }, 201)
  const replaced = cli('detail', reference).currentSheet
  assert.equal(replaced.parameters.length, 3)
  assert.equal(replaced.parameters[0].value, '5000')
  assert.deepEqual(cli('filter', '--keyword', series, '--param', '输出电压=5V').items.map(h => h.component.id), [reference])
  const batch = 'PAGER-' + crypto.randomUUID().slice(0, 8)
  const oldest = await request('/components', 201, 'POST', { ...profile, model: batch + '-0' })
  for (let i = 1; i <= 50; i++) {
    await request('/components', 201, 'POST', { ...profile, model: batch + '-' + i, parameters: [] })
  }
  const pageOne = cli('filter', '--keyword', batch)
  assert.equal(pageOne.items.length, 20)
  assert.equal(pageOne.nextBefore, pageOne.items.at(-1).component.id)
  const sparse = cli('filter', '--keyword', batch, '--param', 'VOUT=3300mV')
  assert.deepEqual(sparse.items, [])
  assert.ok(sparse.nextBefore)
  const end = cli('filter', '--keyword', batch, '--param', 'VOUT=3300mV', '--before', sparse.nextBefore)
  assert.equal(end.items[0].component.id, oldest.id)
  assert.equal(end.nextBefore, null)
  console.log('Unit conversions, strict columns, combined filters, alternatives and alias merge passed')
  const manual = '/datasheets/' + id + '/baseline'
  const original = await request(manual, 200)
  await submit({ componentId: id, requestKey: crypto.randomUUID(), sheet: { ...sheet, model: profile.model,
    packageType: profile.packageType } }, 201)
  assert.deepEqual(await request(manual, 200), original)
  const manualUpdate = { ...fields, componentId: id, sheet: { ...update, model: profile.model,
    packageType: profile.packageType }, merge: { ...merge, revision: original.revision }, requestKey: crypto.randomUUID() }
  await request('/components/' + id, 200, 'PUT', { ...profile, parameters: [{ ...profile.parameters[0], value: '9' }] })
  await submit(manualUpdate, 409)
  assert.equal((await request(manual, 200)).sheet.parameters[0].value, '9')
  await request('/components/' + id, 200, 'PUT', { ...profile, storageLocation: 'A1' })
  console.log('Datasheet merge, selection, history, isolation, concurrency and inventory checks passed')
}
await request('/component-access', 204, 'DELETE')
await read('/' + id, token, 401)
await read('/filter', token, 401)
console.log('Component API checks passed')
