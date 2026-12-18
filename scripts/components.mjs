import process from 'node:process'

async function main() {
  const [action, ...args] = process.argv.slice(2)
  const positive = /^[1-9][0-9]{0,18}$/
  const usage = '用法 node scripts/components.mjs search "关键词" [游标] | detail 编号 [游标] | ' +
    'filter | alternatives 编号，后两者可加 --param "输出电压=3.3V" --package SOT-23 --min-stock 1 --keyword 关键词 --before 游标'
  if (!['search', 'detail', 'filter', 'alternatives'].includes(action)) throw new Error(usage)
  const token = process.env.MORETHING_TOKEN
  if (!/^[a-f0-9]{64}$/.test(token ?? '')) throw new Error('请设置 MORETHING_TOKEN')
  const url = new URL('/api/v1/codex/components', process.env.MORETHING_URL)
  if (url.protocol !== 'https:' && !(url.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname))) {
    throw new Error('远程查询需要 HTTPS')
  }
  if (action === 'search' || action === 'detail') {
    const [value, before] = args
    if (args.length > 2 || value === undefined || (action === 'detail' && !positive.test(value)) ||
        (before !== undefined && !positive.test(before))) throw new Error(usage)
    if (action === 'search') url.searchParams.set('keyword', value)
    else url.pathname += '/' + value
    if (before) url.searchParams.set('before', before)
  } else {
    url.pathname += '/filter'
    if (action === 'alternatives') {
      const id = args.shift()
      if (!positive.test(id)) throw new Error(usage)
      url.searchParams.set('source', id)
    }
    const options = new Map([['--param', 'param'], ['--package', 'package'], ['--min-stock', 'minStock'],
      ['--keyword', 'keyword'], ['--before', 'before']])
    while (args.length) {
      const key = options.get(args.shift())
      const value = args.shift()
      if (!key || !value?.trim() || (key !== 'param' && url.searchParams.has(key)) ||
          (key === 'minStock' && !/^\d+$/.test(value)) || (key === 'before' && !positive.test(value))) throw new Error(usage)
      url.searchParams.append(key, value)
    }
  }
  const response = await fetch(url, {
    headers: { Authorization: 'Bearer ' + token }, redirect: 'error', signal: AbortSignal.timeout(15000),
  })
  if (response.status === 400) throw new Error('请检查参数的列名、运算符和单位。替代查询还要求源档案有型号与封装。')
  if (!response.ok) throw new Error('查询失败 HTTP ' + response.status)
  console.log(JSON.stringify(await response.json(), null, 2))
}

main().catch(error => {
  console.error(error.code === 'ERR_INVALID_URL' ? '请设置 MORETHING_URL 为站点根地址' : error.message)
  process.exitCode = 1
})
