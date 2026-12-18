import type { Pin, Spec, Sheet } from './datasheet'
import type { Candidate } from './vision'

function clean(value?: string) {
  return (value ?? '').replace(/[−–—]/g, '-').replace(/μ/g, 'µ').replace(/\s+/g, ' ').trim()
}

const columns = ['min', 'nom', 'typ', 'max'] as const
const labels = { min: '最小', nom: '标称', typ: '典型', max: '最大' }
function describe(p: Spec) {
  if (p.min === undefined) return clean(p.value)
  return columns.filter(k => clean(p[k])).map(k => labels[k] + ' ' + clean(p[k])).join(' · ')
}

function comparable(value?: string) {
  return clean(value).replace(/(\.\d*?)0+(?=$|\s)/g, '$1').replace(/(\d)\.(?=$|\s)/g, '$1')
}

function different(a: Spec, b: Spec) {
  if (a.min === undefined && b.min === undefined) return comparable(a.value) !== comparable(b.value)
  if (a.min !== undefined && b.min !== undefined) return columns.some(k => comparable(a[k]) !== comparable(b[k]))
  const [raw, split] = a.min === undefined ? [a, b] : [b, a]
  const values = columns.map(k => comparable(split[k])).filter(Boolean)
  return values.length === 1 && /^[±+-]?[\d.]+$/.test(clean(raw.value)) && comparable(raw.value) !== values[0]
}

export type SpecComparison = (a: Spec, b: Spec) => 'equal' | 'different' | 'unknown' | 'separate'

export function conflicts(item: Spec | Pin, others: (Spec | Pin)[], compare?: SpecComparison) {
  const issues = new Set<string>()
  if (!clean(item.name)) return []
  if (!('number' in item)) {
    const values = columns.map(k => clean(item[k])).filter(Boolean).map(Number)
    if (values.every(Number.isFinite) && values.some((v, i) => i && v < values[i - 1])) issues.add('数值次序异常')
  }
  for (const other of others) {
    if (other === item) continue
    const origin = other.page ? '第 ' + other.page + ' 页' : '草稿'
    if ('number' in item) {
      if ('number' in other && clean(item.number) && clean(item.number) === clean(other.number) &&
          clean(item.packageType) === clean(other.packageType) && clean(item.name) !== clean(other.name)) {
        issues.add(origin + ' 同一脚号对应 ' + other.name)
      }
    } else if (!('number' in other) &&
        clean(item.variant) === clean(other.variant) && clean(item.conditions) === clean(other.conditions)) {
      const result = compare?.(item, other)
      if (result === 'separate' || result === 'equal' || (!compare && clean(item.name) !== clean(other.name))) continue
      if (result === 'different') {
        issues.add(origin + ' 同条件数值或列位不同 · ' + describe(other) + ' ' + other.unit)
      } else if (clean(item.unit) && clean(other.unit) && clean(item.unit) !== clean(other.unit)) {
        issues.add(origin + ' 单位不同 ' + other.unit)
      } else if (different(item, other)) {
        issues.add(origin + ' 同条件数值不同 · ' + describe(other) + ' ' + other.unit)
      }
    }
  }
  return [...issues]
}

export function assess(rows: Candidate[], sheet: Pick<Sheet, 'pins' | 'parameters'>, peers: Candidate[] = [], compare?: SpecComparison) {
  const all = [...rows, ...peers].map(row => row.item)
  const specs = [...sheet.parameters, ...all.filter((item): item is Spec => !('number' in item))]
  const pins = [...sheet.pins, ...all.filter((item): item is Pin => 'number' in item)]
  return rows.map(({ item, warnings }, index) => {
    const issues = conflicts(item, 'number' in item ? pins : specs, compare)
    const low = issues.length || warnings.some(w => /不符|无对应|数值次序|NOM/.test(w))
    const confidence = low ? '低' : warnings.length ? '中' : '高'
    return { item, warnings, index, issues, confidence }
  })
}
