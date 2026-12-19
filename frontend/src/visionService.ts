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

async function requestVision(settings: VisionSettings, input: VisionPage, ordinal: number, signal: AbortSignal, product: boolean) {
  if (!settings.enabled || !settings.revision || ordinal > settings.pageLimit) throw new Error('未启用或超出页数上限')
  const form = new FormData()
  form.append('image', input.image, 'page.png')
  form.append('input', new Blob([JSON.stringify({ revision: settings.revision, ordinal, product,
    page: input.page, lines: input.lines })], { type: 'application/json' }))
  const headers = await csrfHeaders()
  const response = await fetch('/api/v1/vision/page', {
    method: 'POST', headers, body: form, signal: AbortSignal.any([signal, AbortSignal.timeout(110000)]),
  })
  if (response.status === 409) throw new Error('配置已更改，请重新打开导入面板')
  if (response.status === 429) throw new Error('接口繁忙，请稍后重试')
  if (!response.ok) throw new Error('接口请求失败，请检查服务配置或图片大小')
  const { result } = await response.json()
  return result as string
}

export function predictProduct(settings: VisionSettings, input: VisionPage, signal: AbortSignal) {
  return requestVision(settings, input, 1, signal, true)
}

export async function predict(settings: VisionSettings, input: VisionPage, ordinal: number, signal: AbortSignal) {
  const result = await requestVision(settings, input, ordinal, signal, false)
  try {
    return candidates(result, input)
  } catch {
    throw new Error('模型返回的表格格式或页码不正确')
  }
}

export async function testVision({ destination, model }: VisionSettings) {
  const headers = new Headers(await csrfHeaders())
  headers.set('Content-Type', 'application/json')
  const response = await fetch('/api/v1/vision/test', {
    method: 'POST', headers, body: JSON.stringify({ destination, model }),
    signal: AbortSignal.timeout(110000),
  })
  if (!response.ok) {
    const messages: Record<number, string> = {
      400: '接口或模型已更改，请重新打开配置',
      424: '服务商拒绝授权，请检查服务端密钥与模型权限',
      429: '请求过多或有识别任务进行中，请稍后重试',
      502: '连接失败或响应异常，请检查地址、协议及模型',
    }
    return { ok: false, message: messages[response.status] ?? '测试失败，请检查登录状态与服务配置' }
  }
  const { matched, elapsedMs } = await response.json()
  const label = matched ? '连接成功，读图通过' : '已连接，图像答案不匹配，请核对模型能力'
  return { ok: matched, message: label + ' · ' + elapsedMs + ' ms' }
}
