// node --experimental-strip-types frontend/scripts/test-datasheet.mjs
import assert from 'node:assert/strict'
import { assist, extract, mergeCandidates } from '../src/datasheet.ts'

const lines = [
  '型号：AMS1117-3.3', 'Package: SOT-223', '输出电压：3.3V', 'Input Voltage 4.5 V to 12 V',
  '引脚定义', '1 GND 接地', '2:VOUT 输出', 'PSRR 65 dB',
].map((text, i) => ({ text, page: i < 4 ? 1 : 2 }))
const sheet = extract(lines)
assert.equal(sheet.model, 'AMS1117-3.3')
assert.equal(sheet.packageType, 'SOT-223')
assert.deepEqual(sheet.parameters.map(p => [p.name, p.value, p.unit]), [
  ['输出电压', '3.3', 'V'], ['Input Voltage', '4.5 – 12', 'V'],
])
assert.deepEqual(sheet.pins.map(p => [p.number, p.name, p.description, p.page]), [
  ['1', 'GND', '接地', 2], ['2', 'VOUT', '输出', 2],
])
assert.equal(extract([]).model, '')
assert.throws(() => mergeCandidates(sheet, lines, 'not JSON'))
const response = JSON.stringify([
  [7, 'parameter', 'PSRR', '650', 'dB'],
  [99, 'pin', '3', 'VIN', ''],
  [5, 'pin', '1', 'GND', '接地'],
  [7, 'parameter', 'PSRR', '65', 'dB'],
])
let destroyed = false
globalThis.LanguageModel = {
  availability: async () => 'available',
  create: async () => ({
    prompt: async input => {
      assert.ok(input.includes('[7,"PSRR 65 dB"]'))
      return response
    },
    destroy() { destroyed = true },
  }),
}
assert.match(await assist(sheet, lines, new AbortController().signal), /补充 1 项/)
assert.ok(destroyed)
assert.equal(sheet.parameters.at(-1).value, '65')
assert.equal(sheet.parameters.at(-1).page, 2)
assert.equal(mergeCandidates(sheet, lines, response), 0)
globalThis.LanguageModel.availability = async () => 'downloadable'
assert.match(await assist(sheet, lines, new AbortController().signal), /文本规则/)
console.log('Datasheet extraction and simulated AI checks passed')
