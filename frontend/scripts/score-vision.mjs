// Score the selected TI tables, using the same page-specific OCR rows given to the model.
// node --experimental-strip-types frontend/scripts/score-vision.mjs <fixture directory>
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { candidates, applyRows } from '../src/vision.ts'
import { extract } from '../src/datasheet.ts'

const dir = process.argv[2]
const json = file => JSON.parse(readFileSync(join(dir, file + '.json'), 'utf8'))
const answers = JSON.parse(readFileSync(process.argv[3] || new URL('./vision-sample.json', import.meta.url), 'utf8'))
const metrics = {}
function mark(field, ok) {
  const count = metrics[field] ??= [0, 0]
  count[1]++
  if (ok) count[0]++
}

const pins = {
  ina219: [['DCN (SOT-23)', 'IN+ IN- GND VS SCL SDA A0 A1'], ['D (SOIC)', 'A1 A0 SDA SCL VS GND IN- IN+']],
  tmp102: [['DRL (SOT563)', 'SCL GND ALERT ADD0 V+ SDA']],
  ne555: [['NE555 D/P/PS/PW', 'GND TRIG OUT RESET CONT THRES DISCH VCC'],
    ['SE555 FK (LCCC)', '- GND - - TRIG - OUT - - RESET - CONT - - THRES - DISCH - - VCC']],
}
const roles = {
  ina219: ['positive', 'negative', 'ground', 'supply', 'clock', 'data', 'address', 'address'],
  tmp102: ['clock', 'ground', 'alert', 'address', 'supply', 'data'],
  ne555: ['ground', 'start', 'timer output', 'reset', 'comparator', 'end of timing', 'discharge', 'supply'],
}
const sample = {}
for (const chip of Object.keys(pins)) {
  let draft = extract([])
  for (const page of [3, 4, 5]) {
    const rows = answers[chip + page]
    if (!rows) continue
    const lines = json('ocr-' + chip).lines.filter(l => l.page === page).map(l => l.text)
    const observed = candidates(JSON.stringify({ page, rows }), { page, lines })
    observed.forEach(r => { r.selected = true })
    Object.assign(draft, applyRows(draft, observed))
  }
  sample[chip] = draft.parameters
  for (const [column, [pkg, names]] of pins[chip].entries()) {
    names.split(' ').forEach((name, i) => {
      if (name === '-') return
      const pin = draft.pins.find(p => p.page === 3 && p.packageType === pkg && p.number === String(i + 1))
      const ok = pin?.name === name
      mark('allPins', ok)
      if (column === 0) {
        mark('originalPins', ok)
        mark('roles', ok && pin.description.toLowerCase().includes(roles[chip][i]))
      }
    })
  }
}

const bothGrades = new Map()
function verify(chip, page, name, variant, cells, unit, conditions, original = false) {
  const p = sample[chip].find(p => p.page === page && name.test(p.name) && p.variant === variant &&
    conditions.every(s => p.conditions.includes(s)))
  mark('conditionAndVariant', !!p)
  for (const [i, key] of ['min', 'typ', 'max'].entries()) {
    if (cells[i]) mark(key, p?.[key] === cells[i])
  }
  const correct = p?.unit === unit && [p.min, p.typ, p.max].join('|') === cells.join('|')
  mark('complete', correct)
  if (chip === 'ina219' && original) {
    const previous = bothGrades.get(name.source)
    if (previous === undefined) bothGrades.set(name.source, correct)
    else mark('originalParams', previous && correct)
  } else if (original) mark('originalParams', correct)
}
for (const v of ['INA219A', 'INA219B']) {
  const c = ['25°C', '3.3V', '12V', '32mV', 'PGA=/1', 'BRNG=1']
  verify('ina219', 5, /resolution/i, v, ['', '12', ''], 'bits', c, true)
  verify('ina219', 5, /shunt.*LSB/i, v, ['', '10', ''], 'μV', c, true)
  verify('ina219', 5, /bus.*LSB/i, v, ['', '4', ''], 'mV', c, true)
  verify('ina219', 5, /offset/i, v, ['', '±10', v === 'INA219A' ? '±100' : '±50'], 'μV', c)
}
const t = ['25°C', '1.4–3.6V']
verify('tmp102', 5, /resolution/i, 'TMP102', ['', '12', ''], 'Bit', t, true)
verify('tmp102', 5, /conversion/i, 'TMP102', ['', '10', '15'], 'ms', t, true)
verify('tmp102', 5, /supply/i, 'TMP102', ['1.4', '', '3.6'], 'V', ['25°C'], true)
verify('tmp102', 5, /error/i, 'TMP102', ['', '±0.5', '±2'], '°C', ['-25°C to 85°C', '1.4–3.6V'])
verify('tmp102', 5, /error/i, 'TMP102', ['', '±1', '±3'], '°C', ['-40°C to 125°C', '1.4–3.6V'])
verify('ne555', 4, /output current/i, 'NE555', ['', '', '±200'], 'mA', ['Recommended', '0–70°C'], true)
verify('ne555', 5, /THRES current/i, 'NE555', ['', '30', '250'], 'nA', ['5–15V', '25°C'], true)
verify('ne555', 5, /off-state/i, 'NE555', ['', '20', '100'], 'nA', ['5–15V', '25°C'], true)
verify('ne555', 5, /THRES voltage/i, 'NE555', ['8.8', '10', '11.2'], 'V', ['VCC=15V', '25°C'])
verify('ne555', 5, /THRES voltage/i, 'NE555', ['2.4', '3.3', '4.2'], 'V', ['VCC=5V', '25°C'])
verify('ne555', 5, /on-state/i, 'NE555', ['', '0.15', '0.4'], 'V', ['VCC=5V', '8mA', '25°C'])
console.log(metrics)
