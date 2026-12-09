export interface Account {
  id: string
  username: string
  displayName: string
  timeZone: string
}

export async function currentAccount(): Promise<Account | null> {
  const response = await fetch('/api/v1/me')
  if (response.status === 401) return null
  if (!response.ok) throw new Error('无法读取账号信息')
  return response.json()
}

export async function csrfHeaders(): Promise<HeadersInit> {
  const csrfResponse = await fetch('/api/v1/auth/csrf')
  if (!csrfResponse.ok) throw new Error('无法建立会话，请重试')
  const { headerName, token } = await csrfResponse.json()
  return { [headerName]: token }
}

export async function submitAuth(action: 'login' | 'logout', body?: URLSearchParams) {
  const response = await fetch(`/api/v1/auth/${action}`, {
    method: 'POST',
    headers: await csrfHeaders(),
    body,
  })
  if (action === 'login' && response.status === 401) {
    throw new Error('登录失败，请检查账号和密码')
  }
  if (!response.ok) throw new Error('操作失败，请重试')
}
