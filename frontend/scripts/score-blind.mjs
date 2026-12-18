// Frozen first read, compared with separately transcribed TI tables.
// Optional argument: directory with <chip>-<page>.json OCR string arrays.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { candidates, applyRows } from '../src/vision.ts'

const first = JSON.parse(readFileSync(new URL('./blind-first.json', import.meta.url)))
const references = {
  'ina226-3': ['DGS', 'A1 A0 ALERT SDA SCL VS GND VBUS'],
  'tmp117-4': ['DRV WSON', 'SCL GND ALERT ADD0 V+ SDA'],
  'ads1115-3': ['ADS1115 RUG', 'ADDR ALERT/RDY GND AIN0 AIN1 AIN2 AIN3 VDD'],
}
// Parameter | MIN | NOM | TYP | MAX | unit | required row conditions
const specs = {
  'ina226-4': ['VCM||12|||V', 'VS||3.3|||V', 'TA|-40|||125|°C|free air'],
  'ina226-5': ['Shunt voltage range|-81.9175|||81.92|mV', 'Bus voltage range|0|||36|V',
    'CMRR|126||140||dB|0≤VIN+≤36V'],
  'tmp117-5': ['V+|1.8|3.3||5.5|V|-55 to 150°C', 'V+|1.7|||5.5|V|-55 to 70°C',
    'VIO|0|||5.5|V|SCL SDA ALERT ADD0'],
  'tmp117-6': ['-0.1||±0.05|0.1', '-0.15||±0.05|0.15', '-0.2||±0.1|0.2'].map((range, i) =>
    'Temperature accuracy|' + range +
    '|°C|' + ['-20 to 50°C', '-40 to 70°C', '-40 to 100°C'][i] +
    '|8 averages|1Hz|DRV pad unsoldered|VIL≤0.05V+|VIH≥0.95V+'),
  'ads1115-4': ['Power supply|2|||5.5|V|VDD to GND', 'FSR|±0.256|||±6.144|V|AINP - AINN',
    'Digital input voltage|GND|||5.5|V'],
  'ads1115-5': ['10||MΩ|FSR=±6.144V', '6||MΩ|FSR=±4.096V|or ±2.048V',
    '3||MΩ|FSR=±1.024V'].map(row => 'Common mode input impedance|||' + row),
}

for (const [key, [pkg, signals]] of Object.entries(references)) {
  const names = signals.split(' ')
  const hits = names.filter((name, i) => first[key]?.some(r =>
    r[1] === 'pin' && r[2] === pkg && r[3] === String(i + 1) && r[4].toUpperCase() === name))
  console.log(key, 'pins', hits.length, '/', names.length)
}
let total = 0, values = 0, columns = 0, strict = 0
for (const [key, expected] of Object.entries(specs)) {
  expected.forEach((line, i) => {
    total++
    const [name, min, nom, typ, max, unit, ...conditions] = line.split('|')
    const r = first[key]?.[i]
    if (!r || r[1] !== 'spec' || r[2] !== name || r[6] !== unit) return
    const actual = [r[3], r[9] ?? '', r[4], r[5]]
    const target = [min, nom, typ, max]
    if (actual.filter(Boolean).join('|') === target.filter(Boolean).join('|')) values++
    if (actual.join('|') !== target.join('|')) {
      console.log(key, 'column mismatch', name)
      return
    }
    columns++
    if (conditions.every(c => r[7].includes(c))) strict++
  })
}
console.log({ total, values, columns, strict })
if (process.argv[2]) {
  const counts = {}
  for (const [key, rows] of Object.entries(first)) {
    const page = Number(key.split('-')[1])
    const lines = JSON.parse(readFileSync(join(process.argv[2], key + '.json')))
    const result = candidates(JSON.stringify({ page, rows }), { page, lines })
    applyRows({ pins: [], parameters: [] }, result.map(r => ({ ...r, selected: true })))
    for (const warning of result.flatMap(r => r.warnings)) counts[warning] = (counts[warning] ?? 0) + 1
    console.log(key, 'rows needing review', result.filter(r => r.warnings.length).length, '/', rows.length)
  }
  console.log(counts)
}
