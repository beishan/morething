import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { conflicts } from '../src/visionReview.ts'
import { compare, compareSpecs, modelKey, validateSelection } from '../src/merge.ts'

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

if (process.argv.includes('--rules')) {
  const rules = JSON.parse(readFileSync(0, 'utf8'))
  const row = (name, value, unit, extra = {}) => ({ name, value, unit, ...extra })
  const volts = row('输出电压', '3.3', 'V')
  const milli = row('VOUT', '3300', 'mV')
  const status = (a, b) => compare({ ...old, parameters: [a] }, { ...old, parameters: [b] }, rules)[0].status
  assert.equal(status(volts, milli), '相同')
  assert.equal(status(volts, row('Output Voltage', '3.30e3 mV', '')), '相同')
  assert.equal(status(volts, row('VOUT', '3301', 'mV')), '变更')
  assert.equal(status(volts, row('VIN', '3300', 'mV')), '新增')
  assert.equal(status(volts, { ...milli, conditions: '25°C' }), '新增')
  assert.equal(status(volts, { ...milli, nom: '3300' }), '变更')
  assert.equal(status(row('VOUT', '−1.2 – 3.3', 'V'), { ...milli, min: '-1200', max: '3300' }), '相同')
  assert.equal(status(row('VOUT', '±3.3', 'V'), milli), '变更')
  assert.equal(status(row('VOUT', '约3.3', 'V'), milli), '变更')
  assert.equal(status(row('R', '1', 'mΩ'), row('R', '1', 'MΩ')), '变更')
  assert.equal(status(row('C', '0.1', 'pF'), row('C', '1e-13', 'F')), '相同')
  assert.equal(status(row('IQ', '25', 'μA'), row('静态电流', '0.025', 'mA')), '相同')
  assert.equal(status(row('IQ', '25', 'μA'), row('静态电流', '25', 'uA')), '相同')
  assert.deepEqual(conflicts(volts, [milli], compareSpecs(rules)), [])
  assert.equal(conflicts(volts, [{ ...milli, value: '3200' }], compareSpecs(rules)).length, 1)
  console.log('Server aliases, decimal scales, ranges and draft conflicts passed')
}
