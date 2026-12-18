// Run with Node 22.6+ --experimental-strip-types and a directory of local {lines} JSON exports.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { extract, mergeCandidates } from '../src/datasheet.ts'

// Pin names follow package order (SOT-23, SOT563, 8-pin D).
// Each parameter checks the whole numeric column sequence, not just one matching number.
const references = {
  ina219: {
    names: 'IN+ IN- GND VS SCL SDA A0 A1',
    functions: ['positive', 'negative', 'ground', 'supply', 'clock', 'data', 'address', 'address'],
    specs: [[5, /ADC basic resolution/i, '12 12', 'bits'], [5, /shunt voltage.*LSB/i, '10 10', 'μV'],
      [5, /bus voltage.*LSB/i, '4 4', 'mV']],
  },
  tmp102: {
    names: 'SCL GND ALERT ADD0 V+ SDA',
    functions: ['clock', 'ground', 'alert', 'address', 'supply', 'data'],
    specs: [[5, /resolution/i, '12', 'Bit'], [5, /conversion time/i, '10 15', 'ms'],
      [5, /operating supply range/i, '1.4 3.6', 'V']],
  },
  ne555: {
    names: 'GND TRIG OUT RESET CONT THRES DISCH VCC',
    functions: ['ground', 'start', 'timer output', 'reset', 'comparator', 'end of timing', 'discharge', 'supply'],
    specs: [[4, /output current/i, '±200', 'mA'], [5, /THRES current/i, '30 250', 'nA'],
      [5, /off-state current/i, '20 100', 'nA']],
  },
}

function score(chip, sheet) {
  const { names, functions, specs } = references[chip]
  let pins = 0
  let roles = 0
  for (const [i, name] of names.split(' ').entries()) {
    const matches = sheet.pins.filter(p => p.page === 3 && p.number === String(i + 1))
    if (matches.length !== 1 || matches[0].name.toUpperCase().replace(/[–—−]/g, '-') !== name) continue
    pins++
    if (matches[0].description.toLowerCase().includes(functions[i])) roles++
  }
  const parameters = specs.filter(([page, pattern, value, unit]) =>
    sheet.parameters.some(p => p.page === page && pattern.test(p.name) && p.value === value &&
      p.unit.replace(/^[uµ]V$/, 'μV') === unit)).length
  return { chip, pins, roles, parameters }
}

const directory = process.argv[2]
if (!directory) throw new Error('Supply the local fixture directory')
const read = name => JSON.parse(readFileSync(join(directory, name + '.json'), 'utf8'))
for (const chip of Object.keys(references)) {
  for (const prefix of ['', 'ocr-', 'both-']) {
    const lines = read(prefix + chip).lines.filter(l => l.page >= 3 && l.page <= 5)
    console.log(prefix || 'text', score(chip, extract(lines)))
    if (prefix === 'ocr-' && process.argv.includes('--codex')) {
      const sheet = extract([])
      const accepted = mergeCandidates(sheet, lines, JSON.stringify(read('codex-' + chip)))
      console.log('Codex only', accepted, score(chip, sheet))
    }
  }
}
