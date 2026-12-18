import type { Pin, Sheet, Spec } from './datasheet'

export interface Match {
  id: string; name: string; model: string; packageType: string; quantity: number; manufacturer: string
}
interface Scale { base: string; power: number }
export interface Rules { names: Record<string, string>; units: Record<string, Scale>; scalar: string; range: string }
export interface Baseline { component: Match; sheet: Sheet; revision: string; rules: Rules }
export interface Decision {
  componentId?: string
  allowDuplicate?: boolean
  merge?: { revision: string; parameters: number[]; pins: number[] }
}
type Kind = 'parameters' | 'pins'
type Status = '新增' | '变更' | '相同' | '保留' | '多条匹配'
export interface Change {
  kind: Kind; index: number; key: string; status: Status; title: string
  previous: string; incoming: string; reason?: string; page?: number | null
}

export function modelKey(value: string) {
  return value.replace(/\s+/g, '').toUpperCase()
}

function field(value?: string) {
  return value?.trim().replace(/\s+/g, ' ') ?? ''
}

export function describe(item: Spec | Pin) {
  return 'number' in item ? [item.name, item.description].filter(Boolean).join(' · ')
    : [item.value, item.unit].filter(Boolean).join(' ')
}

export function title(item: Spec | Pin, pkg: string) {
  return ('number' in item ? [item.packageType || pkg, '脚 ' + item.number] :
    [item.name, item.variant, item.conditions]).filter(Boolean).join(' · ')
}

function canonical(name: string, rules?: Rules) {
  const key = field(name).toUpperCase()
  return rules && Object.hasOwn(rules.names, key) ? rules.names[key] : field(name)
}

// Move the decimal point as text, retaining all significant digits (including sub-pF values).
function decimal(raw: string, power: number) {
  const [number, exponent = '0'] = raw.replace(/^[+-]/, '').split(/[eE]/)
  const [whole, fraction = ''] = number.split('.')
  const digits = whole + fraction
  const point = whole.length + Number(exponent) + power
  const shifted = point < 0 ? '0.' + '0'.repeat(-point) + digits
    : point >= digits.length ? digits.padEnd(point, '0') : digits.slice(0, point) + '.' + digits.slice(point)
  const [a, b = ''] = shifted.split('.')
  const result = [a.replace(/^0+/, '') || '0', b.replace(/0+$/, '')].filter(Boolean).join('.')
  return raw.startsWith('-') && result !== '0' ? '-' + result : result
}

const labels = { min: '最小', nom: '标称', typ: '典型', max: '最大' }
export function normalized(spec: Spec, rules: Rules) {
  const cells: [string, string][] = []
  for (const key of Object.keys(labels) as (keyof typeof labels)[]) {
    if (field(spec[key])) cells.push([labels[key], field(spec[key])])
  }
  if (!cells.length) {
    const value = field(spec.value).replaceAll('−', '-')
    const range = value.match(rules.range)
    if (range) cells.push([labels.min, range[1]], [labels.max, range[2]])
    else cells.push(['', value])
  }
  const values: string[] = []
  const unit = field(spec.unit)
  for (const [label, value] of cells) {
    const tolerance = value.startsWith('±')
    const m = value.replace(/^±\s*/, '').replaceAll('−', '-').match(rules.scalar)
    if (!m) return ''
    const key = m[2] || unit
    if (!Object.hasOwn(rules.units, key)) return ''
    const scale = rules.units[key]
    if (unit && (rules.units[unit]?.base !== scale.base || rules.units[unit]?.power !== scale.power)) return ''
    const amount = (tolerance ? '±' : '') + decimal(m[1], scale.power)
    values.push([label, amount, scale.base].filter(Boolean).join(' '))
  }
  return values.join(' · ')
}

function identity(item: Spec | Pin, pkg: string, rules?: Rules) {
  return JSON.stringify('number' in item ? [modelKey(item.packageType || pkg), modelKey(item.number)] :
    [canonical(item.name, rules), field(item.variant), field(item.conditions)])
}

function signature(item: Spec | Pin) {
  return JSON.stringify(('number' in item ? [item.name, item.description] :
    [item.value, item.unit, item.min, item.nom, item.typ, item.max]).map(field))
}

export function compareSpecs(rules: Rules) {
  return (a: Spec, b: Spec) => {
    if (canonical(a.name, rules) !== canonical(b.name, rules)) return 'separate'
    const x = normalized(a, rules)
    const y = normalized(b, rules)
    return !x || !y ? 'unknown' : x === y ? 'equal' : 'different'
  }
}

export function compare(old: Sheet, draft: Sheet, rules?: Rules) {
  const changes: Change[] = []
  for (const kind of ['parameters', 'pins'] as const) {
    const previous = old[kind]
    const seen = new Set<string>()
    draft[kind].forEach((item, index) => {
      const key = identity(item, draft.packageType, rules)
      seen.add(key)
      const hits = previous.filter(p => identity(p, old.packageType, rules) === key)
      let reason = ''
      let same = hits.length === 1 && signature(hits[0]) === signature(item)
      if (rules && hits.length === 1 && !('number' in item) && !('number' in hits[0])) {
        const a = normalized(hits[0], rules)
        const b = normalized(item, rules)
        const alias = hits[0].name !== item.name ? '同义词 · ' + hits[0].name + ' / ' + item.name : ''
        if (a && b) {
          same = a === b
          if (alias || signature(item) !== signature(hits[0])) {
            reason = [alias, same ? '换算一致 · ' + a : '换算对照 · ' + a + ' → ' + b].filter(Boolean).join(' · ')
          }
        } else if (!same || alias) reason = [alias, '按原文比较，请核对单位和数值'].filter(Boolean).join(' · ')
      }
      const status = !hits.length ? '新增' : hits.length > 1 ? '多条匹配' :
        same ? '相同' : '变更'
      changes.push({ kind, key, index, status, reason, title: title(item, draft.packageType),
        previous: hits.map(describe).join(' ｜ '), incoming: describe(item), page: item.page })
    })
    for (const item of previous) {
      const key = identity(item, old.packageType, rules)
      if (!seen.has(key)) changes.push({ kind, key, index: -1, status: '保留',
        title: title(item, old.packageType), previous: describe(item), incoming: '' })
    }
  }
  return changes
}

export function validateSelection(base: Sheet, picks: Change[]) {
  if (!picks.length) return '请选择需要更新的行'
  if (new Set(picks.map(p => p.kind + p.key)).size !== picks.length) return '同一参数条件或封装脚号只能选择一行'
  for (const kind of ['parameters', 'pins'] as const) {
    const additions = picks.filter(p => p.kind === kind && p.status === '新增').length
    if (base[kind].length + additions > (kind === 'pins' ? 256 : 40)) return '合并后超过 40 个参数或 256 个引脚的上限'
  }
  return ''
}
