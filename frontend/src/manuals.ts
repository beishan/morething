import { csrfHeaders } from './auth'

export interface Product {
  id: string
  name: string
  brand: string
  model: string
  category: string
}

export async function saveManualResource<T>(path: string, method: 'POST' | 'PUT', body: object): Promise<T> {
  const headers = new Headers(await csrfHeaders())
  headers.set('Content-Type', 'application/json')
  const response = await fetch(path, { method, headers, body: JSON.stringify(body) })
  if (!response.ok) throw new Error('保存失败，请重试')
  return response.json()
}
