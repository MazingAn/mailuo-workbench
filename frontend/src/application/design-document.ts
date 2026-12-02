import type { DesignMode } from '../api/project-design'

export const designOutlines: Record<DesignMode, { title: string; focus: string }[]> = {
  architect: [
    { title: '目标与边界', focus: '梳理使用者、要解决的问题、系统范围，以及还需要确认的约束。' },
    { title: '组件与职责', focus: '说明各组件承担的职责、依赖方向，并解释选择这个边界的理由。' },
    { title: '数据与交互', focus: '追踪一次业务请求，标出数据归属、关键接口和失败恢复路径。' },
    { title: '验证与交付', focus: '列出可以仿真的场景、预期结果，以及交付时需要的证据。' },
  ],
  developer: [
    { title: '领域与用例', focus: '说明参与人、触发条件、领域对象及状态变化。' },
    { title: '接口与数据', focus: '具体设计请求和响应、数据校验、权限与失败处理。' },
    { title: '实现步骤', focus: '分解前后端实现、依赖顺序和每一步的交付物。' },
    { title: '测试与验收', focus: '列出正常、异常和重复请求的测试输入、预期结果及验收证据。' },
  ],
}

export interface DesignMap {
  title: string
  links: [string, string][]
}
export function mapData(raw: string): DesignMap | undefined {
  try {
    const data = JSON.parse(raw)
    if (
      typeof data.title !== 'string' ||
      data.title.length > 80 ||
      !Array.isArray(data.links) ||
      !data.links.length ||
      data.links.length > 16
    )
      return
    if (
      !data.links.every(
        (e: unknown) =>
          Array.isArray(e) &&
          e.length === 2 &&
          e[0] !== e[1] &&
          e.every((n) => typeof n === 'string' && n.trim() && Array.from(n).length <= 24),
      )
    )
      return
    if (new Set(data.links.flat()).size > 12) return
    return data
  } catch {
    return
  }
}

// Only interpret top-level fences. Examples inside longer Markdown code fences stay literal.
function scan(body: string) {
  const maps: { start: number; end: number; map: DesignMap }[] = [],
    headings: { title: string; start: number; end: number }[] = []
  let fence = '',
    diagram = false,
    start = 0,
    content = 0
  for (const m of body.matchAll(/^.*(?:\n|$)/gm)) {
    const line = m[0].trimEnd(),
      i = m.index!
    if (fence) {
      if (
        line.trimStart().startsWith(fence) &&
        /^(?:`+|~+)$/.test(line.trim()) &&
        line.trim()[0] === fence[0]
      ) {
        if (diagram) {
          const map = mapData(body.slice(content, i))
          if (map) maps.push({ start, end: i + m[0].length, map })
        }
        fence = ''
      }
      continue
    }
    const opening = line.match(/^ {0,3}(`{3,}|~{3,})(.*)$/)
    if (opening) {
      fence = opening[1]
      diagram = opening[2].trim() === 'design-map'
      start = i
      content = i + m[0].length
      continue
    }
    const h = line.match(/^#{1,2}\s+(.+)$/)
    if (h) headings.push({ title: h[1].trim(), start: i, end: i + m[0].length })
  }
  return { maps, headings }
}
export function paperParts(body: string) {
  const out: ({ text: string } | { map: DesignMap })[] = []
  let cursor = 0
  for (const item of scan(body).maps) {
    if (item.start > cursor) out.push({ text: body.slice(cursor, item.start) })
    out.push({ map: item.map })
    cursor = item.end
  }
  if (cursor < body.length) out.push({ text: body.slice(cursor) })
  return out
}
export function sectionRange(body: string, title: string) {
  const headings = scan(body).headings
  const index = headings.findIndex((h) => h.title === title)
  return index < 0 ? null : { ...headings[index], stop: headings[index + 1]?.start ?? body.length }
}
export function applySection(body: string, title: string, insert: string, replace: boolean) {
  const range = sectionRange(body, title)
  if (!range) return [body.trimEnd(), '## ' + title, insert.trim()].filter(Boolean).join('\n\n')
  const before = body.slice(0, replace ? range.end : range.stop).trimEnd(),
    after = body.slice(range.stop).trimStart()
  const previous = body.slice(range.end, range.stop)
  const figures = replace
    ? scan(previous)
        .maps.map((m) => previous.slice(m.start, m.end).trimEnd())
        .filter((f) => !insert.includes(f))
    : []
  return [before, insert.trim(), ...figures, after].filter(Boolean).join('\n\n')
}
