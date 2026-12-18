import assert from 'node:assert/strict'
import { applyRows, candidates, limits, recognizeImage } from '../src/vision.ts'
import { extract } from '../src/datasheet.ts'
import { choosePages } from '../src/visionPages.ts'

const headings = ['Pin functions ... 3', '电气特性', 'Pin functions', 'Recommended operating conditions',
  'Min Typ Max'].map((text, i) => ({ page: i + 1, text }))
assert.deepEqual(choosePages(headings, 3), [3, 4, 2])
assert.deepEqual(choosePages(headings, 2, 4, 5), [4, 5])
assert.deepEqual(choosePages([], 1, 9), [9])
const page = { page: 3, lines: ['AO 7 2 Address', 'Output current +200 mA', 'Supply 5 3.3 2 V'],
  image: new Blob(['image'], { type: 'image/png' }) }
const rows = [
  [0, 'pin', 'SOT', '7', 'A0', 'address'],
  [0, 'pin', 'SOIC', '2', 'A0', 'address'],
  [1, 'spec', 'Output current', '', '', '±200', 'mA', 'TA=25°C', 'X'],
  [2, 'spec', 'Supply', '5', '3.3', '2', 'V', '', ''],
  [-1, 'spec', 'Power', '', '1', '', 'W', '', ''],
]
const parse = rows => candidates(JSON.stringify({ page: 3, rows }), page)
assert.deepEqual(parse([]), [])
const nominal = parse([[2, 'spec', 'Supply', '', '', '', 'V', '', '', '3.3']])[0].item
assert.equal(nominal.nom, '3.3')
assert.equal(nominal.value, 'Nom 3.3')
const header = { ...page, lines: ['MIN NOM MAX', 'Supply 3.3 V'] }
const ambiguous = candidates(JSON.stringify({ page: 3, rows: [[1, 'spec', 'Supply', '', '3.3', '', 'V', '', '']] }), header)
assert.ok(ambiguous[0].warnings.some(w => w.includes('NOM')))
const result = parse(rows)
assert.ok(result[0].warnings.includes('脚名不符'))
assert.ok(result[2].warnings.includes('数值或符号不符'))
assert.ok(result[3].warnings.includes('数值次序异常'))
assert.ok(result[4].warnings.includes('无对应 OCR 行'))
assert.ok(parse([[1, 'spec', 'Output current', '', '20', '', 'mA', '', '']])[0].warnings.includes('数值或符号不符'))
assert.equal(limits(result[2].item), 'Max ±200')
assert.throws(() => parse([[3, 'pin', '', '1', 'GND', '']]))
assert.throws(() => parse([[0, 'spec', 'Power', '', '', '', 'W', '', '']]))
assert.throws(() => candidates(JSON.stringify({ page: 5, rows }), page))
const draft = extract([{ page: 3, text: 'Pin Functions' }, { page: 3, text: page.lines[0] }])
assert.equal(draft.pins.length, 1)
assert.deepEqual(applyRows(draft, result).pins, draft.pins)
result.slice(0, 3).forEach(row => row.selected = true)
const applied = applyRows(draft, result)
assert.equal(applied.pins.length, 2)
assert.equal(applied.parameters.length, 1)
assert.equal(draft.pins.length, 1)
assert.throws(() => applyRows(applied, result))
let closed = false
const signal = new AbortController().signal
globalThis.LanguageModel = {
  availability: async opts => opts.expectedInputs.some(i => i.type === 'image') ? 'available' : 'unavailable',
  create: async () => ({
    prompt: async ([message]) => {
      assert.equal(message.content[1].value, page.image)
      assert.ok(message.content[0].value.includes(page.lines[1]))
      return JSON.stringify({ page: 3, rows })
    },
    destroy: () => { closed = true },
  }),
}
assert.equal((await recognizeImage(page, signal)).length, 5)
assert.ok(closed)
delete globalThis.LanguageModel
assert.equal(await recognizeImage(page, signal), null)
console.log('Vision checks passed, including simulated local multimodal input')
