export type DashboardModule = 'tasks' | 'projects' | 'stock' | 'ideas'

export async function readDetail<T extends { id: string }>(resource: DashboardModule, id: string): Promise<T> {
  const path = resource === 'stock' ? 'components' : resource
  const response = await fetch(`/api/v1/${path}/${encodeURIComponent(id)}`, {
    cache: 'no-store', signal: AbortSignal.timeout(15000),
  }).catch(() => { throw new Error('无法连接服务，请稍后重试') })
  if (response.status === 404) throw new Error('记录不存在或已无权访问')
  if (!response.ok) throw new Error('读取详情失败，请重试')
  const item: T = await response.json()
  if (item.id !== id) throw new Error('返回的记录不匹配，请重试')
  return item
}
