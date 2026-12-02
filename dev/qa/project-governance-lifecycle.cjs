'use strict'
const assert = require('node:assert/strict')
const {randomUUID} = require('node:crypto')

// Called by the isolated native-client project suite after its employee has signed in.
async function lifecycle(page, fixture, shot) {
  const {route, id, get, stageId, stageTitle, username} = fixture
  assert.equal(route, '/projects/'+id)
  assert.ok(stageId && stageTitle && username, '需要隔离项目、阶段和经办员工')
  const run = randomUUID().slice(0,8)
  const button = (scope, name) => scope.getByRole('button',{name,exact:true})
  const tab = name => page.getByRole('tab',{name,exact:true})
  const dialog = name => page.getByRole('dialog',{name,exact:true})
  const view = () => get(route+'/governance')
  const original = '已清点巡检设备交接资料，并核对交付编号 '+run
  const filename = '巡检交付清点-'+run+'.txt'
  const results = []
  async function choose(form, label, value) {
    await form.getByRole('combobox',{name:label,exact:true})
      .locator('xpath=ancestor::div[contains(@class,"el-select__wrapper")][1]').click()
    await page.getByRole('option',{name:value,exact:true}).click()
  }
  const memberButton = page.getByRole('button',{name:/^成员\s*\d+$/})
  await memberButton.click()
  const members = dialog('项目成员')
  await members.getByText(/项目负责人/).first().waitFor()
  const org = await view()
  assert.ok(org.canManage && org.members.some(m=>m.id===username))
  assert.equal(await members.locator('.governance-people li').count(), org.members.length)
  await shot('治理-项目成员')
  await button(members,'关闭').click()
  const states = {
    IN_PROGRESS:'处理中', RESOLVED:'已解决', CLOSED:'已关闭', IN_REVIEW:'评审中', APPROVED:'已批准', IMPLEMENTED:'已实施',
    SUBMITTED:'已提交', ACCEPTED:'已验收', RETURNED:'已退回', PASSED:'已通过', RECORDED:'已记录', BLOCKED:'受阻', DONE:'已完成',
  }
  const scenarios = [
    ['RISK','风险与问题','风险','关键设备到货延期','OPEN',['IN_PROGRESS','RESOLVED','CLOSED']],
    ['ISSUE','风险与问题','问题','巡检表设备编号不一致','OPEN',['IN_PROGRESS','RESOLVED']],
    ['CHANGE','变更管理','变更申请','调整巡检交接窗口','PROPOSED',['IN_REVIEW','APPROVED','IMPLEMENTED']],
    ['DELIVERABLE','交付物','交付物','巡检设备清点单','DRAFT',['SUBMITTED','ACCEPTED']],
    ['REVIEW','评审与验收','评审与验收','交接流程现场验收','PENDING',['IN_REVIEW','RETURNED','IN_REVIEW','PASSED']],
    ['COMMUNICATION','沟通记录','沟通记录','交接窗口协调会','PLANNED',['RECORDED','CLOSED']],
    ['TASK','设计与任务','工作任务','复核巡检设备台账','TODO',['IN_PROGRESS','BLOCKED','IN_PROGRESS','DONE']],
  ]
  for (const [kind, tabName, label, baseTitle, initial, transitions] of scenarios) {
    const title = baseTitle+' '+run
    await tab(tabName).click()
    await button(page,kind==='TASK'?'新建任务':'新增'+label).click()
    const draft = dialog('新增'+label)
    await draft.getByRole('textbox',{name:label+'名称'}).fill(title)
    await choose(draft,'所属阶段',stageTitle)
    if (kind==='TASK') {
      const peer = org.members.find(m=>m.id===fixture.peer)
      if (peer) await choose(draft,'事项负责人',peer.name)
    }
    if (kind==='DELIVERABLE') await draft.getByText('需要归档材料',{exact:true}).click()
    await button(draft,'创建'+label).click()
    await draft.waitFor({state:'hidden'})
    const item = (await view()).items.find(row=>row.title===title)
    assert.ok(item,kind+' 未写入')
    assert.equal(item.kind,kind)
    assert.equal(item.stageId,stageId)
    assert.equal(item.status,initial)
    const open = () => button(page,'查看'+label+'：'+title).click()
    let materialId
    for (const [index, status] of transitions.entries()) {
      await open()
      const form = dialog('办理'+label)
      await choose(form,'办理状态',states[status])
      assert.equal(await button(form,'保存办理记录').isEnabled(),false,'缺少流转说明不能提交')
      await form.getByRole('textbox',{name:'办理说明'}).fill('第'+(index+1)+'次核验，'+states[status]+'。')
      if (kind==='DELIVERABLE' && status==='ACCEPTED') {
        await button(form,'保存办理记录').click()
        await form.getByText('请先关联归档材料，再完成验收。',{exact:true}).waitFor()
        await button(form,'关闭').click()
        await tab('执行引导').click()
        const picker = page.getByRole('combobox',{name:'选择项目阶段'})
        if (await picker.isVisible()) await picker.selectOption(stageId)
        else await page.locator('.stage-rail nav button').filter({hasText:stageTitle}).click()
        const gaps = page.getByRole('region',{name:'需要补充的材料'})
        const row = gaps.getByRole('listitem').filter({hasText:title})
        await gaps.locator('.material-gaps li').first().waitFor()
        while (!await row.count() && await gaps.locator('.more').count()) await gaps.locator('.more').click()
        await button(row,'上传').click()
        const area = form.getByRole('region',{name:'关联材料'})
        await area.locator('input[type=file]').setInputFiles({name:filename,mimeType:'text/plain',buffer:Buffer.from(original)})
        await button(area,'归档并加入本次办理').click()
        await button(area,filename).waitFor()
        const material = (await get(route+'/materials')).find(row=>row.filename===filename)
        assert.ok(material)
        materialId = material.id
        const detail = await get(route+'/materials/'+materialId)
        assert.ok(detail.excerpt.includes(original),'原件抽取文字应和上传内容一致')
        assert.equal((await view()).items.find(row=>row.id===item.id).materialIds.length,0,'点击保存之前不改变交付物关联')
        await shot('治理-交付物归档办理')
      }
      await button(form,'保存办理记录').click()
      await form.waitFor({state:'hidden'})
      if (kind==='DELIVERABLE' && status==='ACCEPTED') await tab(tabName).click()
    }
    if (kind==='RISK' || kind==='CHANGE') await page.reload()
    await open()
    const journal = dialog('办理'+label)
    const entries = journal.getByRole('region',{name:'办理履历'}).getByRole('listitem')
    await entries.first().waitFor()
    assert.equal(await entries.count(), 1+transitions.length)
    const persisted = (await view()).items.find(row=>row.id===item.id)
    const history = [...persisted.history].sort((a,b)=>a.version-b.version)
    assert.deepEqual(history.map(event=>event.status),[initial,...transitions])
    assert.deepEqual(history.map(event=>event.version),history.map((_,index)=>index+1))
    assert.ok(history.every(event=>event.actorId===username && !!event.at && event.title===title && event.stageId===stageId))
    assert.equal(history.at(-1).note,'第'+transitions.length+'次核验，'+states[transitions.at(-1)]+'。')
    if (materialId) {
      assert.deepEqual(persisted.materialIds,[materialId])
      assert.deepEqual(history.at(-1).materialIds,[materialId])
    }
    if (kind==='CHANGE') await shot('治理-变更履历')
    await button(journal,'关闭').click()
    results.push({kind,id:item.id,version:persisted.version,status:persisted.status,history:history.length,materialId})
  }
  await tab('执行引导').click()
  return results
}
module.exports={lifecycle}
