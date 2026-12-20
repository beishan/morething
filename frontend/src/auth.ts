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

export async function changePassword(currentPassword: string, newPassword: string) {
  const response = await fetch('/api/v1/me/password', {
    method: 'PUT',
    headers: { ...await csrfHeaders(), 'Content-Type': 'application/json' },
    body: JSON.stringify({ currentPassword, newPassword }),
  })
  if (response.status === 409) throw new Error('当前密码不正确或已更改，请重新输入')
  if (response.status === 401 || response.status === 403) throw new Error('会话已失效，请重新登录')
  if (response.status === 400) throw new Error('新密码不符合要求，请检查后重试')
  if (response.status !== 204) throw new Error('修改失败，请稍后重试')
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
