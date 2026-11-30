import { test } from 'node:test'
import assert from 'node:assert/strict'
import { confirmationIntent, unverifiedBusinessClaim } from '../src/application/chat-confirmation.ts'

const crm = {prompt:'两处厂区需要分项报价。周岚介绍了顾遥。11月30日15时前我把报价清单发给周岚。',actionDraft:{kind:'CRM_INTERVIEW',fields:{
  customerName:'周岚',companyName:'林浦设备服务有限公司',contactName:'顾遥',taskTitle:'把报价清单发给周岚',dueAt:'2026-11-30T15:00:00+08:00'}}}
const note={prompt:'请给阶段备注追加“等客户回签”。',actionDraft:{kind:'PROJECT_NOTE',fields:{note:'等客户回签'}}}
test('合同关联项目须在卡中检查项目并点击确认',()=>{
  const turn={actionDraft:{kind:'CONTRACT_PROJECT',fields:{contractId:'c1',contractTitle:'合同'}}}
  for(const text of ['确认', '确认保存', '确认新建并关联', '确认关联项目'])
    assert.equal(confirmationIntent(text,turn),'review',text)
})
const long='我确认上述内容。请将访谈保存到周岚名下，在林浦设备服务有限公司新增联系人顾遥，并把11月30日15时前发送分项报价清单加入我的待办。请用一句话报告哪些已实际写入。'
test('旧模型生成的写入承诺需要回执，已核验的办理和正常查询仍按原样展示',()=>{
  const old={prompt:'请保存访谈、联系人和我的待办',response:'已实际写入三项。',modelId:'company-model'}
  assert.equal(unverifiedBusinessClaim(old),true)
  assert.equal(unverifiedBusinessClaim({...old,actionDraft:crm.actionDraft}),false)
  assert.equal(unverifiedBusinessClaim({...old,prompt:'查周岚的访谈记录',response:'经办人已登记三份访谈。'}),false)
})
test('同一截止、对象和动作的口头确认，含发给和发送的换序',()=>{
  assert.equal(confirmationIntent(long,crm),'confirm')
  for(const turn of [crm,note])assert.equal(confirmationIntent('确认保存',turn),'confirm')
  assert.equal(confirmationIntent('确认，请现在保存这条阶段备注，并给我工作站回执。',note),'confirm')
})
test('改变对象、日期、动作或只确认部分时不提交',()=>{
  for(const text of [long.replace('15时','16时'),long.replace('到周岚','到顾遥'),long.replace('新增联系人顾遥','新增联系人陈安'),
    long.replace('发送分项报价清单','撤回分项报价清单'),long.replace('发送分项报价清单','发送分项报价清单给顾遥'),
    '确认保存访谈','确认保存阶段备注','确认，但先别提交'])assert.equal(confirmationIntent(text,crm),'review',text)
  assert.equal(confirmationIntent('确认访谈',note),'review')
  assert.equal(confirmationIntent('确认保存'),undefined)
})
