import assert from 'node:assert/strict'
import { test } from 'node:test'
import { readCsvText } from '../src/application/csv.ts'
import { designDocument, materialDocument, originalOffset, readingPage, relatedPassages, sourcePassages, stageResultKind, taskProgress } from '../src/application/stage-results.ts'

const source = (fields = {}) => materialDocument({ id:'m1', version:3, title:'走访记录', filename:'原件.md',
  section:'requirements', tags:[], excerpt:'', summary:'这里是人工摘要', extractionNote:null, ...fields })

test('use project template stage identity even after renaming; leave other templates and custom stages alone', () => {
  assert.equal(stageResultKind('software-development', {id:'phase-1', title:'范围确认'}), 'requirements')
  assert.equal(stageResultKind('software-development', {id:'phase-2'}), 'solution')
  assert.equal(stageResultKind('software-development', {id:'phase-3'}), 'iteration')
  assert.equal(stageResultKind('platform-delivery', {id:'phase-2'}), 'solution')
  assert.equal(stageResultKind('platform-delivery', {id:'phase-3'}), 'iteration')
  assert.equal(stageResultKind('construction', {id:'phase-1'}), undefined)
  assert.equal(stageResultKind('software-development', {id:'custom', title:'需求调研'}), undefined)
})

test('mixed source sections keep repeated text anchored to its exact CRLF position', () => {
  const body = '# 调研与原型\r\n## 需求\r\n同样的一条文字\r\n## 原型设计\r\n同样的一条文字\r\n'
  const doc = source({excerpt:body})
  const req = relatedPassages(doc,'requirements'), mock = relatedPassages(doc,'solution')
  assert.deepEqual(req.map(p=>p.start), [body.indexOf('同样')])
  assert.deepEqual(mock.map(p=>p.start), [body.lastIndexOf('同样')])
  for (const p of [...req,...mock]) assert.equal(body.slice(p.start,p.start+p.text.length),p.text)
})

test('do not turn summaries, page markers, confidential contract references or source titles into passages', () => {
  assert.deepEqual(relatedPassages(source(),'requirements'),[])
  assert.deepEqual(relatedPassages(source({excerpt:'# 需求清单\n[第2页]'}),'requirements'),[])
  assert.deepEqual(relatedPassages(source({section:'contracts',excerpt:'需求一'}),'requirements'),[])
  const prototype = source({title:'交接原型说明', tags:['原型'], excerpt:'在侧栏单击复核按钮。'})
  assert.deepEqual(relatedPassages(prototype,'requirements'),[])
  assert.equal(relatedPassages(prototype,'solution')[0].text,'在侧栏单击复核按钮。')
})

test('design document reads preserve blocks and markdown heading hierarchy', () => {
  const body = '## 业务需求\n### 客服\n保留原订单号\n## 组件与职责\n~~~design-map\n{"title":"示例"}\n~~~'
  const doc = designDocument({version:4,title:'交接系统设计',body})
  assert.deepEqual(relatedPassages(doc,'requirements').map(p=>p.text),['保留原订单号'])
  assert.deepEqual(relatedPassages(doc,'solution').map(p=>p.text), ['~~~design-map\n{"title":"示例"}\n~~~'])
  assert.equal(sourcePassages(body).at(-1).start,body.indexOf('~~~'))
})

test('project counts include all confirmed tasks; personal list uses employee id and includes returned work', () => {
  const tasks = [{id:'my',ownerId:'a',status:'RETURNED'},{id:'passed',ownerId:'b',status:'PASSED'},{id:'review',ownerId:'b',status:'IN_REVIEW'}]
  assert.deepEqual(taskProgress(tasks,'a'), {total:3,counts:{IN_PROGRESS:0,IN_REVIEW:1,RETURNED:1,PASSED:1},mine:[tasks[0]]})
  assert.equal(taskProgress([],'a').total,0)
})

test('UTF-8 TXT and Markdown originals keep text beyond archive limit and identify the correct duplicate from CRLF offsets', async () => {
  for (const extension of ['txt', 'md']) {
    const label = '相同的条目'
    const original = '  \r\n# 需求\r\n' + label + '\r\n' + label + '\r\n' + '数据'.repeat(13000) + '\r\n全文末尾'
    const excerpt = original.trim().slice(0,12000)
    const passage = sourcePassages(excerpt)[2]
    const body = await readCsvText(new File([new TextEncoder().encode(original)],'清单.' + extension))
    const offset = originalOffset(body,excerpt,passage)
    assert.equal(offset,original.lastIndexOf(label))
    const first = readingPage(body,offset,passage.text.length,0)
    assert.equal(first.selected,label)
    assert.equal(first.pages,3)
    assert.match(readingPage(body,offset,passage.text.length,2).before,/全文末尾$/)
  }
})

test('refuse ambiguous remapping and keep a passage spanning multiple reader pages intact without duplicating it', () => {
  assert.equal(originalOffset('改过的文档\n片段\n片段','片段',{start:0,text:'片段'}),undefined)
  const text = '甲'.repeat(11995)+'乙'.repeat(16000)+'丙'.repeat(15000)
  const pages = Array.from({length:readingPage(text,11995,16000,0).pages},(_,i)=>readingPage(text,11995,16000,i))
  assert.equal(pages[0].selected,'乙'.repeat(16000))
  assert.equal(pages.map(p=>p.before+p.selected+p.after).join(''),text)
})
