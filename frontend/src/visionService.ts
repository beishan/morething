import { csrfHeaders } from './auth'
import { candidates, type VisionPage } from './vision'

export interface VisionSettings {
  destination: string
  models: string[]
  model: string
  pageLimit: number
  enabled: boolean
  revision: string | null
}

export interface VisionPlan {
  settings: VisionSettings
  pages: number[]
  language: 'eng' | 'chi_sim' | 'eng+chi_sim'
}

export async function visionSettings(method: 'GET' | 'PUT' | 'DELETE', value?: VisionSettings): Promise<VisionSettings> {
  const headers = new Headers(method === 'GET' ? undefined : await csrfHeaders())
  if (value) headers.set('Content-Type', 'application/json')
  const response = await fetch('/api/v1/vision', {
    method, headers, cache: 'no-store',
    body: value ? JSON.stringify({ destination: value.destination, enabled: value.enabled, model: value.model,
      pageLimit: value.pageLimit }) : undefined,
  })
  if (!response.ok) throw new Error()
  return response.json()
}

export async function predict(settings: VisionSettings, input: VisionPage, ordinal: number, signal: AbortSignal) {
  if (!settings.enabled || !settings.revision || ordinal > settings.pageLimit) throw new Error('未启用或超出页数上限')
  const form = new FormData()
  form.append('image', input.image, 'page.png')
  form.append('input', new Blob([JSON.stringify({ revision: settings.revision, ordinal,
    page: input.page, lines: input.lines })], { type: 'application/json' }))
  const headers = await csrfHeaders()
  const response = await fetch('/api/v1/vision/page', {
    method: 'POST', headers, body: form, signal: AbortSignal.any([signal, AbortSignal.timeout(110000)]),
  })
  if (response.status === 409) throw new Error('配置已更改，请重新打开导入面板')
  if (response.status === 429) throw new Error('接口繁忙，请稍后重试')
  if (!response.ok) throw new Error('接口请求失败，请检查服务配置或图片大小')
  const { result } = await response.json()
  try {
    return candidates(result, input)
  } catch {
    throw new Error('模型返回的表格格式或页码不正确')
  }
}
