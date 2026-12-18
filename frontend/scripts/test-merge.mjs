import assert from 'node:assert/strict'
import { compare, modelKey, validateSelection } from '../src/merge.ts'

assert.equal(modelKey('ina 226 '), 'INA226')
assert.notEqual(modelKey('INA226A'), modelKey('INA226'))
const pin = { number: '1', name: 'GND', description: 'ground' }
const spec = { name: 'VS', value: 'Min 2', min: '2', conditions: '25 °C', variant: 'A', unit: 'V' }
const old = { packageType: 'DGS', pins: [pin], parameters: [spec] }
const update = { packageType: 'dgs', pins: [{ ...pin, name: 'IN' }, { ...pin, packageType: 'SOIC' }],
  parameters: [{ ...spec, value: 'Min 3', min: '3' }, { ...spec, conditions: '80 °C' }, { ...spec, variant: 'B' }] }
const rows = compare(old, update)
assert.deepEqual(rows.map(c => c.status), ['变更', '新增', '新增', '变更', '新增'])
assert.equal(validateSelection(old, rows), '')
assert.ok(validateSelection(old, [rows[0], rows[0]]))
assert.ok(validateSelection({ ...old, pins: Array(256).fill(pin) }, rows))
assert.deepEqual(compare(old, old).map(c => c.status), ['相同', '相同'])
assert.deepEqual(compare(old, { ...old, pins: [], parameters: [] }).map(c => c.status), ['保留', '保留'])
assert.equal(compare({ ...old, pins: [pin, pin] }, update)[3].status, '多条匹配')
assert.equal(compare(old, { ...old, parameters: [{ ...spec, unit: 'mV' }] })[0].status, '变更')
console.log('Archive comparison and selection checks passed')
