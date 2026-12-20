import { csrfHeaders } from './auth'

export interface Field { name: string; type: string; unit: string; options: string }
export interface Category { name: string; parent: string; unit: string; fields: Field[] }
export interface Workspace {
  settings: { cards: boolean; revision: number; categories: Category[] }
  counts: { name: string; count: number; low: number }[]
}

export const workspacePath = '/api/v1/component-workspace'
export function categoriesOf(data: Workspace) {
  const cats = [...data.settings.categories]
  for (const { name } of data.counts) {
    if (name && !cats.some(c => c.name === name)) cats.push({ name, parent: '', unit: '个', fields: [] })
  }
  function children(parent: string, depth: number): (Category & { depth: number })[] {
    return cats.filter(c => c.parent === parent).flatMap(c => [{ ...c, depth }, ...children(c.name, depth + 1)])
  }
  return children('', 0)
}

export function template(cats: Category[], name: string): Field[] {
  const c = cats.find(row => row.name === name)
  return c ? [...template(cats, c.parent), ...c.fields] : []
}

export async function write(path: string, data?: unknown, method = 'PUT') {
  const response = await fetch(path, {
    method, headers: { ...await csrfHeaders(), 'Content-Type': 'application/json' },
    body: JSON.stringify(data),
  })
  if (!response.ok) throw new Error(String(response.status))
  return response
}

export interface InventoryProfile {
  manufacturer: string
  packageType: string
  parameters: { name: string; value: string; unit: string }[]
  name: string
  model: string
  category: string
  specification: string
  storageLocation: string
  minimumQuantity: number | null
}

export interface InventoryItem extends InventoryProfile {
  id: string
  unit: string
  locations: { name: string; quantity: number }[]
  purchase: { shop: string; url: string; price: number | null; shipping: number | null; date: string | null } | null
  cover: string | null
  quantity: number
}

export function requestKey() {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}
