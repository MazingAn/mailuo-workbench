import test from 'node:test'
import assert from 'node:assert/strict'
import { architecturePackages, checkedAssignment, generatePackages, readSimulation, simulate, writePackages, writeSimulation } from '../src/application/design-workflow.ts'

const source = '仪器预约由实验员提交，管理员核准，旁观者只能查看。'
const body = '# 设备预约\n\n' + source
const model = {
  source, states:'草稿\n待核准\n已核准', actors:'实验员\n管理员\n旁观者',
  rules:'草稿 | 实验员 | 提交 | 待核准\n待核准 | 管理员 | 核准 | 已核准\n待核准 | 实验员 | 核准 | 拒绝',
  cases:'核准成功 | 草稿 | 实验员:提交 > 管理员:核准 | 已核准\n越权 | 待核准 | 旁观者:核准 | 拒绝\n本人核准 | 待核准 | 实验员:核准 | 拒绝',
}
const contract = { source, domain:'仪器预约',flow:'核准申请',endpoint:'POST /requests/{id}/approve',
  input:'申请编号与版本',output:'申请状态和新版本',exception:'旧版本返回 409',sampleInput:'样例版本 2',sampleOutput:'申请已核准且版本为 3' }

test('execute every transition, enforce component boundaries and preserve the state on denial', () => {
  const results = simulate(body,model)
  assert.deepEqual(results.map(result=>result.passed),[true,true,true])
  assert.deepEqual(results[0].steps.map(step=>step.after),['待核准','已核准'])
  assert.match(results[1].steps[0].reason,/未允许/);assert.match(results[2].steps[0].reason,/明确拒绝/)
  assert.equal(results[1].steps[0].after,'待核准')
  const early=simulate(body,{...model,cases:'错误步骤 | 草稿 | 旁观者:核准 > 管理员:核准 | 拒绝'})
  assert.equal(early[0].passed,false)
  assert.deepEqual(early[0].notRun,['管理员:核准'])
  const mismatch=simulate(body,{...model,cases:'预期不符 | 草稿 | 实验员:提交 | 已核准'})
  assert.equal(mismatch[0].actual,'待核准');assert.equal(mismatch[0].passed,false)
})

test('invalid models cannot pass through as expected rejections', () => {
  for(const [field,value] of [
    ['source','引用不存在'], ['states','草稿\n草稿'], ['actors','管理员'],
    ['rules',model.rules+'\n草稿 | 实验员 | 提交 | 已核准'],['rules','草稿 | 实验员 | 提交 | 未登记'],
    ['cases','拼写错误 | 草稿 | 访客:提交 | 拒绝'],['cases','拼写错误 | 草稿 | 实验员:提及 | 拒绝'],
    ['cases','未登记 | 挂起 | 管理员:核准 | 已核准'],['cases',model.cases+'\n越权 | 待核准 | 旁观者:核准 | 拒绝'],
  ]) assert.throws(()=>simulate(body,{...model,[field]:value}),Error,field)
})

test('one reproducible record survives reopening, rerunning and editing neighboring prose', () => {
  const once=writeSimulation(body,model)
  assert.deepEqual(readSimulation(once),model)
  assert.equal(writeSimulation(once,readSimulation(once)),once)
  const surrounded=once+'\n\n## 运维交接\n原有备注'
  const changed=writeSimulation(surrounded,{...model,cases:'核准成功 | 草稿 | 实验员:提交 | 已核准'})
  assert.equal((changed.match(/## 流程仿真 /g)||[]).length,1)
  assert.ok(changed.startsWith(body));assert.ok(changed.endsWith('## 运维交接\n原有备注'));assert.match(changed,/未通过/)
  assert.throws(()=>writeSimulation(changed.slice(body.length),model),/复制一段原文/)
  assert.throws(()=>writeSimulation(changed+'\n<!-- /mailuo:workflow-simulation -->',model),/重复/)
})

test('each editable assignment retains the source contract, worked examples and explicit work-package fields', () => {
  const items=generatePackages(body,contract)
  assert.equal(items.length,3);assert.equal(new Set(items.map(item=>item.title)).size,3)
  items[0].steps='在预约表单展示核准结果'
  const written=writePackages(body,source,items)
  assert.equal((written.match(/^## 交付项：/gm)||[]).length,3)
  assert.equal((written.match(/^实施：/gm)||[]).length,3);assert.equal((written.match(/^验证：/gm)||[]).length,3)
  assert.equal((written.match(/^> 仪器预约由实验员提交/gm)||[]).length,3)
  assert.match(written,/实施：在预约表单展示核准结果/);assert.ok(written.includes(contract.endpoint))
  assert.ok(written.includes(contract.exception));assert.ok(written.includes(contract.sampleOutput))
  assert.throws(()=>writePackages(written,source,items),/重名/)
  assert.throws(()=>writePackages(body,source,[items[0],{...items[1],title:items[0].title}]),/重名/)
})

test('reject blank, stale, oversized or structurally invalid work without altering the design', () => {
  const items=generatePackages(body,contract)
  assert.throws(()=>generatePackages(body,{...contract,exception:'待定'}),/异常条件/)
  assert.throws(()=>writePackages(body,'过时的依据',items),/原文/)
  assert.throws(()=>writePackages(body,source,[]),/先生成/)
  assert.throws(()=>writePackages(body,source,[{...items[0],checks:'  '}]),/验证标准/)
  assert.throws(()=>writePackages(body,source,[{...items[0],steps:'提交\n## 新章节'}]),/另起/)
  assert.throws(()=>writePackages(body+'x'.repeat(60000),source,items),/60000/)
})

test('Markdown examples remain literal and existing sections with implementation and checks are not duplicated', () => {
  const marker='## 流程仿真 <!-- mailuo:workflow-simulation -->'
  const fenced=body+'\n~~~markdown\n'+marker+'\n<!-- /mailuo:workflow-simulation -->\n~~~'
  assert.equal(readSimulation(fenced),null)
  assert.deepEqual(readSimulation(writeSimulation(fenced,model)),model)
  const items=generatePackages(body,contract)
  const existing=body+'\n## '+items[0].title+'\n实施：已有实现说明\n验证：已有验收依据'
  assert.throws(()=>writePackages(existing,source,items),/重名/)
  assert.doesNotThrow(()=>writePackages(fenced,source,[{...items[0],steps:'~~~text\n## 文本样例\n~~~'}]))
  assert.throws(()=>writePackages(body,source,[{...items[0],title:'【名称】'}]),/占位/)
})

test('passed cases generate one package per exercised actor and event, preserving references and edits', () => {
  const extended={...model,rules:model.rules+'\n已核准 | 管理员 | 撤销 | 草稿',
    cases:model.cases+'\n再核准 | 待核准 | 管理员:核准 | 已核准'}
  const items=architecturePackages(body,extended)
  assert.equal(items.length,4)
  const approval=items.find(item=>item.boundary.actor==='管理员' && item.boundary.event==='核准')
  assert.match(approval.checks,/核准成功/);assert.match(approval.checks,/再核准/)
  assert.match(approval.checks,/实验员:提交 → 管理员:核准/);assert.match(approval.steps,/从“待核准”更新为“已核准”/)
  assert.equal(items.some(item=>item.boundary.event==='撤销'),false)
  assert.match(items.find(item=>item.boundary.actor==='旁观者').steps,/拒绝该事件并保留/)
  approval.title='按登记身份核准预约'
  const withModel=writeSimulation(body,extended), first=writePackages(withModel,source,[approval])
  assert.equal(architecturePackages(first,extended).length,3)
  assert.throws(()=>writePackages(first,source,[{...approval,title:'不同标题但相同边界'}]),/边界与事件已有/)
  const complete=writePackages(first,source,architecturePackages(first,extended))
  assert.throws(()=>architecturePackages(complete,extended),/已有交付项/)
  assert.throws(()=>architecturePackages(body,{...model,cases:'未满足 | 草稿 | 实验员:提交 | 已核准'}),/全部通过/)
  assert.throws(()=>architecturePackages(body,{...model,cases:''}),/验证用例/)
})

test('developer packages retain the verifiable source and confirmed instructions from an architecture assignment', () => {
  const original=architecturePackages(body,model)[0]
  const document=writePackages(writeSimulation(body,model),source,[original])
  const task={id:'project-work:'+'a'.repeat(64),title:'实施预约提交',sourceText:document.slice(document.indexOf('## 交付项：')),
    guidance:'确认的实施指导补充：校验登记身份。',criterion:'确认的验收要求补充：保留请求编号。'}
  const assignment=checkedAssignment(task)
  const items=generatePackages(document,{...contract,source:task.sourceText,flow:task.title},assignment)
  assert.equal(items.length,3)
  for(const item of items){assert.ok(item.steps.includes(task.guidance));assert.ok(item.checks.includes(task.criterion))}
  const result=writePackages(document,task.sourceText,items)
  assert.ok(result.includes('> ## 交付项：'+original.title));assert.ok(result.includes('> '+task.criterion))
  const marker='父任务编号：'+task.id+'\n需求依据\n'
  assert.equal(result.split(marker).length-1,3)
  const quoted=task.sourceText.split('\n').map(line=>'> '+line).join('\n')
  assert.equal(result.split(marker+quoted+'\n实施：').length-1,3)
  assert.throws(()=>checkedAssignment({...task,id:'临时草案'}),/父任务编号/)
  assert.throws(()=>writePackages(document,source,items),/不一致/)
  assert.throws(()=>generatePackages(document,contract,assignment),/不一致/)
  assert.throws(()=>checkedAssignment({...task,guidance:''}),/实施指导/)
  const latest='# 修订后的方案\n现场人员已经调整流转顺序。'
  const refreshed=generatePackages(latest,{...contract,source:task.sourceText},assignment)
  assert.ok(writePackages(latest,task.sourceText,refreshed).includes(marker+quoted))
  assert.throws(()=>generatePackages(latest,{...contract,source:task.sourceText}),/原文/)
  const independent=generatePackages(body,contract)
  assert.ok(!writePackages(body,source,independent).includes('父任务编号'))
  assert.throws(()=>writePackages(body,source,[{...independent[0],checks:'判定通过\n父任务编号：'+task.id}]),/另起/)
})
