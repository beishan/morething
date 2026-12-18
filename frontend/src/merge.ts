import type { Pin, Sheet, Spec } from './datasheet'

export interface Match {
  id: string; name: string; model: string; packageType: string; quantity: number; manufacturer: string
}
export interface Baseline { component: Match; sheet: Sheet; revision: string }
export interface Decision {
  componentId?: string
  allowDuplicate?: boolean
  merge?: { revision: string; parameters: number[]; pins: number[] }
}
type Kind = 'parameters' | 'pins'
type Status = '新增' | '变更' | '相同' | '保留' | '多条匹配'
export interface Change {
  kind: Kind; index: number; key: string; status: Status; title: string
  previous: string; incoming: string; page?: number | null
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

function identity(item: Spec | Pin, pkg: string) {
  return JSON.stringify('number' in item ? [modelKey(item.packageType || pkg), modelKey(item.number)] :
    [field(item.name), field(item.variant), field(item.conditions)])
}

function signature(item: Spec | Pin) {
  return JSON.stringify(('number' in item ? [item.name, item.description] :
    [item.value, item.unit, item.min, item.nom, item.typ, item.max]).map(field))
}

export function compare(old: Sheet, draft: Sheet) {
  const changes: Change[] = []
  for (const kind of ['parameters', 'pins'] as const) {
    const previous = old[kind]
    const seen = new Set<string>()
    draft[kind].forEach((item, index) => {
      const key = identity(item, draft.packageType)
      seen.add(key)
      const hits = previous.filter(p => identity(p, old.packageType) === key)
      const status = !hits.length ? '新增' : hits.length > 1 ? '多条匹配' :
        signature(hits[0]) === signature(item) ? '相同' : '变更'
      changes.push({ kind, key, index, status, title: title(item, draft.packageType),
        previous: hits.map(describe).join(' ｜ '), incoming: describe(item), page: item.page })
    })
    for (const item of previous) {
      const key = identity(item, old.packageType)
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
