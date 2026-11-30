export interface SimulationModel {
  source: string
  states: string
  actors: string
  rules: string
  cases: string
}

export interface SimulationStep { before: string; actor: string; event: string; after: string; rejected: boolean; reason: string }
export interface SimulationResult { name: string; expected: string; actual: string; passed: boolean; steps: SimulationStep[]; notRun:string[] }
export interface InterfaceDesign {
  source: string; domain: string; flow: string; endpoint: string; input: string; output: string
  exception: string; sampleInput: string; sampleOutput: string
}
export interface DesignAssignment { id:string; title:string; sourceText:string; guidance:string; criterion:string }
export interface DesignPackage {
  title: string; steps: string; checks: string; boundary?: {actor:string;event:string}
  parent?: Pick<DesignAssignment, 'id'|'sourceText'>
}

export const emptySimulation = (): SimulationModel => ({ source:'', states:'', actors:'', rules:'', cases:'' })
export const emptyInterface = (): InterfaceDesign => ({ source:'', domain:'', flow:'', endpoint:'', input:'', output:'', exception:'', sampleInput:'', sampleOutput:'' })

const start = '## 流程仿真 <!-- mailuo:workflow-simulation -->'
const end = '<!-- /mailuo:workflow-simulation -->'
const rejected = '拒绝'
const lines = (text: string) => text.split(/\r?\n/).map(line => line.trim()).filter(Boolean)
const placeholder = /^(?:待填(?:写)?|待补(?:充)?|待定|请填写.*|TODO|TBD|[.。…_\-]+)$/i

function required(value: string, label: string) {
  const text = value.trim()
  if (!text || placeholder.test(text)) throw Error('请填写具体的' + label)
  return text
}

// Markdown examples can contain the same headings and markers as real work packages.
function scanMarkdown(body: string) {
  const visible: {text:string; index:number}[] = []
  let fence = ''
  for (const match of body.matchAll(/^([^\r\n]*)\r?$/gm)) {
    const text = match[1].trim()
    if (fence) {
      if (text.startsWith(fence) && !text.replaceAll(fence[0],'').trim()) fence = ''
    } else {
      const opening = /^(`{3,}|~{3,})/.exec(text)
      if (opening) fence = opening[1]
      else visible.push({text:match[1],index:match.index!})
    }
  }
  return {visible,fence}
}

function modelBlock(body: string) {
  const markers = scanMarkdown(body).visible.filter(line => line.text === start || line.text === end)
  if (!markers.length) return null
  if (markers.length !== 2 || markers[0].text !== start || markers[1].text !== end) {
    throw Error('正文中的流程仿真区标记不完整或重复，请先核对原文')
  }
  return { from: markers[0].index, to: markers[1].index + end.length }
}

const editableSections = [
  ['source','需求依据'], ['states','状态'], ['actors','边界参与方'], ['rules','状态转换'], ['cases','验证用例'],
] as const

export function readSimulation(body: string): SimulationModel | null {
  const range = modelBlock(body)
  if (!range) return null
  const parts = body.slice(range.from,range.to).split(/\r?\n/)
  const model = emptySimulation()
  for (const [key,title] of editableSections) {
    const begin = parts.indexOf('### ' + title)
    if (begin < 0) throw Error('仿真记录缺少“' + title + '”段，请核对正文')
    let stop = begin + 1
    while (stop < parts.length && !parts[stop].startsWith('### ') && parts[stop] !== end) stop++
    const data = parts.slice(begin+1,stop).filter(line => line.trim())
    model[key] = data.map(line => line.replace(key === 'source' ? /^> ?/ : /^- /,'')).join('\n')
  }
  return model
}

function sourceExcerpt(body: string, value: string) {
  const source = required(value,'需求依据').replace(/\r\n/g,'\n')
  const range = modelBlock(body)
  const original = (range ? body.slice(0,range.from) + '\n' + body.slice(range.to) : body).replace(/\r\n/g,'\n')
  if (!original.includes(source)) throw Error('请从当前设计正文复制一段原文作为需求依据')
  return source
}

function names(value: string, label: string) {
  const result = lines(required(value,label))
  if (new Set(result).size !== result.length) throw Error(label + '存在重名')
  if (result.some(name => name === rejected || /[|｜:：>→]/.test(name) || placeholder.test(name))) {
    throw Error(label + '名称不能使用分隔符、占位词或“拒绝”')
  }
  return new Set(result)
}

function fields(line: string, label: string) {
  const cells = line.split(/[|｜]/).map(value => value.trim())
  if (cells.length !== 4 || cells.some(value => !value || placeholder.test(value))) throw Error(label + '需要填写四栏，用 | 分隔')
  return cells
}

export function simulate(body: string, model: SimulationModel): SimulationResult[] {
  sourceExcerpt(body,model.source)
  const states = names(model.states,'状态'), actors = names(model.actors,'边界参与方')
  const rules = new Map<string,string>(), events = new Set<string>(), caseNames = new Set<string>()
  for (const [i,line] of lines(required(model.rules,'状态转换')).entries()) {
    const where = '转换第 ' + (i+1) + ' 行'
    const [from,actor,event,to] = fields(line,where)
    if (!states.has(from) || !actors.has(actor) || (!states.has(to) && to !== rejected)) throw Error(where + '使用了未登记的状态或参与方')
    if (/[:：>→]/.test(event)) throw Error(where + '的事件名含有分隔符')
    const key = JSON.stringify([from,actor,event])
    if (rules.has(key)) throw Error(where + '重复定义了同一状态、执行方和事件')
    rules.set(key,to); events.add(event)
  }
  return lines(required(model.cases,'验证用例')).map((line,index) => {
    const where = '用例第 ' + (index+1) + ' 行'
    const [name,initial,sequence,expected] = fields(line,where)
    if (caseNames.has(name)) throw Error(where + '的用例名称重复')
    caseNames.add(name)
    if (!states.has(initial) || (!states.has(expected) && expected !== rejected)) throw Error(where + '的初态或期望状态未登记')
    const actions = sequence.split(/[>→]/).map(action => {
      const pair = action.split(/[:：]/).map(value => value.trim())
      if (pair.length !== 2 || !actors.has(pair[0]) || !events.has(pair[1])) throw Error(where + '须使用已登记的“执行方:事件”')
      return pair
    })
    let state = initial
    const steps: SimulationStep[] = []
    for (const [actor,event] of actions) {
      const next = rules.get(JSON.stringify([state,actor,event]))
      const denied = next === undefined || next === rejected
      steps.push({ before:state, actor, event, after:denied ? state : next, rejected:denied,
        reason:next === undefined ? '当前状态未允许该参与方执行此事件' : denied ? '转换规则明确拒绝' : '' })
      if (denied) break
      state = next
    }
    const actual = steps.at(-1)?.rejected ? rejected : state
    const notRun = actions.slice(steps.length).map(([actor,event]) => actor + ':' + event)
    return { name, expected, actual, passed:actual === expected && !notRun.length, steps, notRun }
  })
}

function boundedBody(body: string) {
  if (body.length > 60000) throw Error('写入后设计正文超过 60000 字，请精简内容')
  return body
}

function append(body: string, content: string) {
  if (scanMarkdown(body).fence) throw Error('设计正文中有未闭合的代码块，请先补全')
  return boundedBody(body + (body.endsWith('\n\n') ? '' : body.endsWith('\n') ? '\n' : '\n\n') + content)
}

const quote = (source: string) => source.split(/\r?\n/).map(line => '> ' + line).join('\n')

export function writeSimulation(body: string, model: SimulationModel) {
  const results = simulate(body,model)
  const content = [start]
  for (const [key,title] of editableSections) {
    content.push('', '### ' + title, key === 'source' ? quote(model.source.trim()) : lines(model[key]).map(text => '- ' + text).join('\n'))
  }
  content.push('', '### 本地仿真结果')
  for (const result of results) {
    content.push('', '- ' + result.name + ' ' + (result.passed ? '通过' : '未通过') + '（期望 ' + result.expected + '，实际 ' + result.actual + '）')
    for (const [i,step] of result.steps.entries()) {
      content.push('  ' + (i+1) + '. ' + step.before + ' → ' + step.actor + ' / ' + step.event + ' → ' + step.after + (step.rejected ? '（拒绝，' + step.reason + '）' : ''))
    }
    if (result.notRun.length) content.push('  拒绝后未执行的事件：' + result.notRun.join(' → '))
  }
  content.push(end)
  const section = content.join('\n'), region = modelBlock(body)
  return region ? boundedBody(body.slice(0,region.from) + section + body.slice(region.to)) : append(body,section)
}

function boundaryKey(actor:string,event:string) { return JSON.stringify([actor,event]) }
function existingBoundaries(body:string) {
  const keys = new Set<string>()
  let inPackage = false
  for (const {text} of scanMarkdown(body).visible) {
    const line = text.trim().replaceAll('**','')
    if (packageHeading.test(line)) { inPackage = true; continue }
    if (/^#{1,6}\s+/.test(line)) inPackage = false
    const boundary = inPackage && /^仿真边界：([^|]+)\|([^|]+)$/.exec(line)
    if (boundary) keys.add(boundaryKey(boundary[1].trim(),boundary[2].trim()))
  }
  return keys
}

export function architecturePackages(body:string,model:SimulationModel): DesignPackage[] {
  const results = simulate(body,model)
  if (results.some(result => !result.passed)) throw Error('请先核对未通过的用例，全部通过后再生成架构交付项')
  const existing = existingBoundaries(body)
  const groups = new Map<string,{ actor:string;event:string; instructions:Set<string>; checks:Set<string> }>()
  for (const result of results) {
    const sequence = result.steps.map(step=>step.actor + ':' + step.event).join(' → ')
    for (const [index,step] of result.steps.entries()) {
      const key = boundaryKey(step.actor,step.event)
      if (existing.has(key)) continue
      const group = groups.get(key) ?? {actor:step.actor,event:step.event,instructions:new Set<string>(),checks:new Set<string>()}
      groups.set(key,group)
      const outcome = step.rejected ? '拒绝该事件并保留“' + step.before + '”状态（' + step.reason + '）'
        : '将状态从“' + step.before + '”更新为“' + step.after + '”'
      group.instructions.add('处理“' + step.actor + '”发出的“' + step.event + '”。当前为“' + step.before + '”时，' + outcome + '。')
      group.checks.add('复现用例“' + result.name + '”，从“' + result.steps[0].before + '”依次输入 ' + sequence
        + '。第 ' + (index+1) + ' 步应' + outcome + '，用例最终期望“' + result.expected + '”。')
    }
  }
  if (!groups.size) throw Error('这些用例经过的边界与事件已有交付项，请在设计正文中核对')
  return Array.from(groups.values(),group=>({
    title:group.actor + ' · ' + group.event + '的状态处理', boundary:{actor:group.actor,event:group.event},
    steps:[...group.instructions].join('\n'),checks:[...group.checks].join('\n'),
  }))
}

function parentSource(task: Pick<DesignAssignment,'id'|'sourceText'>) {
  if (!/^project-work:[0-9a-f]{64}$/.test(task.id)) throw Error('未找到有效的已确认父任务编号')
  return required(task.sourceText,'父任务设计原文').replace(/\r\n/g,'\n')
}

export function checkedAssignment(task:DesignAssignment): DesignAssignment {
  const sourceText = parentSource(task)
  return { id:task.id,sourceText,title:required(task.title,'任务标题'),guidance:required(task.guidance,'任务实施指导'),
    criterion:required(task.criterion,'任务验收标准') }
}

export function generatePackages(body: string, input: InterfaceDesign, assignment?:DesignAssignment): DesignPackage[] {
  const confirmed = assignment && checkedAssignment(assignment)
  if (confirmed) {
    if (input.source.trim().replace(/\r\n/g,'\n') !== confirmed.sourceText) throw Error('开发依据与已确认任务的原文不一致')
  } else sourceExcerpt(body,input.source)
  const labels: Record<keyof InterfaceDesign,string> = {source:'需求依据',domain:'业务领域',flow:'业务流程',endpoint:'接口名称',input:'接口输入',
    output:'接口输出',exception:'异常条件与应答',sampleInput:'验收样例输入',sampleOutput:'验收样例期望'}
  for (const key of Object.keys(labels) as (keyof InterfaceDesign)[]) required(input[key],labels[key])
  const title = input.domain.trim() + ' · ' + input.flow.trim()
  const api = input.endpoint.trim()
  const sample = '输入“' + input.sampleInput.trim() + '”，核对结果“' + input.sampleOutput.trim() + '”。'
  const items = [
    { title:title + '前端交互', steps:'在“' + input.flow + '”界面收集' + input.input + '，提交到' + api + '。展示' + input.output + '，并呈现异常应答。', checks:sample + '检查界面对“' + input.exception + '”的提示。' },
    { title:title + '后端处理', steps:'在' + input.domain + '领域实现' + api + '，按“' + input.flow + '”处理' + input.input + '，返回' + input.output + '。针对“' + input.exception + '”执行相应的拒绝或错误应答。', checks:sample + '核对异常分支的实际应答与约定一致。' },
    { title:title + '接口测试', steps:'为' + api + '构造' + input.input + '并检查' + input.output + '，分别执行验收样例与异常条件“' + input.exception + '”。', checks:sample + '保留正常、异常请求及其应答，逐项核对。' },
  ]
  if (!confirmed) return items
  return items.map(item=>({...item,
    parent:{id:confirmed.id,sourceText:confirmed.sourceText},
    steps:item.steps + '\n对照“' + confirmed.title + '”的实施指导\n' + quote(confirmed.guidance),
    checks:item.checks + '\n同时核对已确认任务的验收标准\n' + quote(confirmed.criterion),
  }))
}

const normalizeTitle = (s: string) => s.normalize('NFKC').trim().replace(/\s+/g,' ').toLowerCase()
const packageHeading = /^(?:#{1,6}\s+)?(?:交付项|工作包|研发任务|任务)\s*[：:]\s*(.*)$/
const stepField = /^(?:实施步骤|实施指导|实施|步骤|指导|实现|操作)\s*(?:[：:]|$)/
const checkField = /^(?:验证方法|验证|验收标准|验收条件|验收|完成标准|检查标准|预期结果)\s*(?:[：:]|$)/
const demoValue = /^(?:名称|具体怎么做|怎么核查|可核查的结果|通过条件|[【〈<\[].+[】〉>\]])$/i

function existingTitles(body: string) {
  const seen = new Set<string>()
  let heading = '', steps = false, checks = false
  for (const line of scanMarkdown(body).visible) {
    const text = line.text.trim().replaceAll('**','')
    const name = text.replace(/^#{1,6}\s+/,'').replace(/^[-*]\s+/,'')
    if (stepField.test(name)) steps=true
    else if (checkField.test(name)) checks=true
    else if (/^#{1,6}\s+/.test(text) || packageHeading.test(text)) {
      const explicit = packageHeading.exec(text)
      heading = normalizeTitle(explicit ? explicit[1] : name)
      if (explicit) seen.add(heading)
      steps=false; checks=false
    }
    if (heading && steps && checks) seen.add(heading)
  }
  return seen
}

function packageField(label: string, text: string) {
  const {visible,fence} = scanMarkdown(text)
  if (fence) throw Error(label + '中有未闭合的代码块')
  if (visible.some(line => {
    const content = line.text.trim().replaceAll('**','').replace(/^[-*]\s+/,'')
    return /^#{1,6}\s+/.test(content) || stepField.test(content) || checkField.test(content) || packageHeading.test(content)
      || /^父任务编号\s*[：:]/.test(content)
  })) throw Error('实施和验证请填写具体操作，勿另起标题或字段')
  return label + '：' + (/^(?:`{3,}|~{3,})/.test(text) ? '\n' : '') + text
}

export function writePackages(body: string, source: string, items: DesignPackage[]) {
  if (!items.length) throw Error('请先生成作业拆分')
  const seen = existingTitles(body)
  const boundaries = existingBoundaries(body)
  const blocks = items.map(item => {
    const origin = item.parent ? parentSource(item.parent) : sourceExcerpt(body,source)
    if (item.parent && origin !== source.trim().replace(/\r\n/g,'\n')) throw Error('交付项的父任务原文与当前拆解依据不一致')
    const title = required(item.title,'交付项名称'), steps = required(item.steps,'实施步骤'), checks = required(item.checks,'验证标准')
    if (/[\r\n]/.test(title) || title.length > 160 || steps.length > 3000 || checks.length > 3000) throw Error('名称限一行 160 字，实施和验证各限 3000 字')
    if ([title,steps,checks].some(text => demoValue.test(text))) throw Error('请将交付项中的占位内容替换为实际名称、实施步骤和验证标准')
    const key = normalizeTitle(title)
    if (seen.has(key)) throw Error('交付项“' + title + '”重名，请使用唯一的具体名称')
    seen.add(key)
    const header = ['## 交付项：' + title]
    if (item.boundary) {
      const { actor,event } = item.boundary
      const key = boundaryKey(actor,event)
      if (boundaries.has(key)) throw Error('该边界与事件已有交付项：' + actor + ' / ' + event)
      boundaries.add(key)
      header.push('仿真边界：' + actor + ' | ' + event)
    }
    if (item.parent) header.push('父任务编号：' + item.parent.id)
    const block = [...header,'需求依据', quote(origin), packageField('实施',steps), packageField('验证',checks)].join('\n')
    if (block.length > 10000) throw Error('交付项的依据及步骤过长，请缩短原文摘录或拆分作业')
    return block
  })
  return append(body,blocks.join('\n\n'))
}
