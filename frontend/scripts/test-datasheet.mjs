// node --experimental-strip-types frontend/scripts/test-datasheet.mjs
import assert from 'node:assert/strict'
import { organize, parseProduct } from '../src/product.ts'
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

const tables = extract([
  'Table 3-1. Pin Functions', 'V DD 3 6 Power supply', 'DATA 2 5 Digital signal',
  '3 Electrical characteristics', 'ADC resolution 12 12 bits', 'Input voltage 25 50 μ V',
  'Conversion time 10 15 ms', 'Output current ±100 mA',
].map(text => ({ page: 3, text })))
assert.deepEqual(tables.pins.map(p => [p.number, p.name]), [['3', 'VDD'], ['2', 'DATA']])
assert.match(tables.pins[0].description, /第 2 列脚号 6/)
assert.deepEqual(tables.parameters.map(p => [p.value, p.unit]),
  [['12 12', 'bits'], ['25 50', 'μV'], ['10 15', 'ms'], ['±100', 'mA']])
assert.equal(extract([{ page: 3, text: 'Pin Functions' },
  { page: 4, text: '5 Recommended Operating Conditions' }]).pins.length, 0)

const products = text => {
  const input = [{ text, page: 1 }]
  return organize(input, extract(input), true)
}
const lcd = products('名称：彩色显示屏，型号：LCD-28，屏幕尺寸：2.8 英寸，分辨率：240×320，接口：SPI，驱动芯片：ILI9341，工作电压：3.3 V')
assert.equal(lcd.name, '彩色显示屏')
assert.equal(lcd.sheet.model, 'LCD-28')
assert.deepEqual(lcd.sheet.parameters.map(p => [p.name, p.value, p.unit]), [
  ['屏幕尺寸', '2.8', '英寸'], ['分辨率', '240 × 320', ''], ['接口', 'SPI', ''],
  ['驱动芯片', 'ILI9341', ''], ['工作电压', '3.3', 'V'],
])
const driver = products('驱动芯片型号：ST7789')
assert.equal(driver.sheet.model, '')
assert.equal(driver.sheet.parameters[0].value, 'ST7789')
const imported = parseProduct('```json\n{"name":"屏幕","componentId":3,"stock":99,"confirmed":true}\n```')
assert.equal(imported.name, '屏幕')
for (const key of ['componentId', 'stock', 'confirmed']) assert.equal(key in imported, false)
for (const bad of ['{', '[]', '{}', '{"parameters":[{"value":3}]}', JSON.stringify({ pins: Array(257).fill({}) })]) {
  assert.throws(() => parseProduct(bad))
}
console.log('Datasheet, product draft, pin tables and simulated AI checks passed')
