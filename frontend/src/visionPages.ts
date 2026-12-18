import type { Line } from './datasheet'

// Prefer the first table of each kind over repeated continuation pages or the index.
export function choosePages(lines: Line[], limit: number, from = 1, to = 100000) {
  const groups = new Map<number, string[]>()
  for (const { page, text } of lines) {
    if (page < from || page > to || /\.{3}|…/.test(text)) continue
    if (!groups.has(page)) groups.set(page, [])
    groups.get(page)!.push(text)
  }
  const pages = [...groups.keys()].sort((a, b) => a - b)
  const selected = new Set<number>()
  const headings = [
    /pin\s+(functions?|descriptions?|definitions?|configuration and functions)|引脚(?:功能|定义|说明)|管脚说明/i,
    /recommended operating conditions|推荐工作条件|建议工作条件/i,
    /electrical characteristics|electrical specifications|电气特性|电气参数/i,
  ]
  for (const heading of headings) {
    const page = pages.find(p => groups.get(p)!.some(line => line.length < 125 && heading.test(line)))
    if (page) selected.add(page)
  }
  for (const p of pages) {
    if (groups.get(p)!.some(line => /min\s+typ\s+max|pin\s+(?:no|name)|最小值.*最大值/i.test(line))) {
      selected.add(p)
    }
  }
  if (!selected.size) selected.add(pages[0] ?? from)
  return [...selected].slice(0, limit)
}
