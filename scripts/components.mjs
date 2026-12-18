import process from 'node:process'

async function main() {
  const [action, value, before, ...extra] = process.argv.slice(2)
  const positive = /^[1-9][0-9]{0,18}$/
  if (!['search', 'detail'].includes(action) || value === undefined || extra.length ||
      (action === 'detail' && !positive.test(value)) || (before !== undefined && !positive.test(before))) {
    throw new Error('用法 node scripts/components.mjs search "型号或关键词" [游标] 或 detail 元件编号 [资料游标]')
  }
  const token = process.env.MORETHING_TOKEN
  if (!/^[a-f0-9]{64}$/.test(token ?? '')) throw new Error('请设置 MORETHING_TOKEN')
  const url = new URL('/api/v1/codex/components', process.env.MORETHING_URL)
  if (url.protocol !== 'https:' && !(url.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname))) {
    throw new Error('远程查询需要 HTTPS')
  }
  if (action === 'search') url.searchParams.set('keyword', value)
  else url.pathname += '/' + value
  if (before) url.searchParams.set('before', before)
  const response = await fetch(url, {
    headers: { Authorization: 'Bearer ' + token }, redirect: 'error', signal: AbortSignal.timeout(15000),
  })
  if (!response.ok) throw new Error('查询失败 HTTP ' + response.status)
  console.log(JSON.stringify(await response.json(), null, 2))
}

main().catch(error => {
  console.error(error.code === 'ERR_INVALID_URL' ? '请设置 MORETHING_URL 为站点根地址' : error.message)
  process.exitCode = 1
})
