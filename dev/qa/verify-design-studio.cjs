'use strict'
const assert = require('node:assert/strict')
const fs = require('node:fs'),
  path = require('node:path'),
  { randomUUID, randomBytes } = require('node:crypto')
const { withIsolatedWorkbench } = require('../verify-sop.cjs')
const { withLocalModel } = require('./local-model.cjs')
const { native } = require('../../frontend/design-review/2026-11-25/checks/projects-live.cjs')
const root = path.resolve(__dirname, '../..')
const out = path.join(root, 'acceptance', 'design-studio', new Date().toISOString().replace(/[:.]/g, '-'))
fs.mkdirSync(out, { recursive: true })
process.env.MAILUO_UI_CLIENT = path.join(root, 'frontend/src-tauri/target/release/mailuo-workbench-desktop.exe')
const calls = [],
  checks = []
async function verify(wb, baseUrl) {
  assert.notEqual(new URL(wb.base).port, '8080')
  const admin = await wb.login(wb.admin),
    org = 'qa-studio',
    username = 'qa-designer',
    password = randomBytes(20).toString('hex')
  const post = (p, data, method = 'POST') => wb.request(p, { data, method, token: admin })
  await post('/admin/organizations', { id: org, displayName: '产品研发组' })
  await post('/admin/positions', { id: 'studio-engineer', displayName: '架构师', organizationId: org })
  await post('/admin/accounts', {
    username,
    password,
    personId: username,
    displayName: '设计经办人',
    profile: { homeOrganizationId: org },
  })
  await post('/admin/appointments', {
    personId: username,
    positionId: 'studio-engineer',
    effectiveFrom: '2020-01-01T00:00:00Z',
  })
  await post('/admin/access/roles', {
    id: 'studio-editor',
    name: '项目设计',
    version: 0,
    enabled: true,
    permissions: ['projects.manage', 'projects.read', 'knowledge.read', 'knowledge.manage'],
  })
  await post('/admin/access/grants', {
    personId: username,
    roleId: 'studio-editor',
    scope: 'DEPARTMENT',
    organizationIds: [org],
  })
  await post('/admin/models/save', {
    id: 'studio-model',
    name: '设计评估',
    baseUrl,
    model: 'qa-contract',
    apiKey: 'qa-only',
    enabled: true,
    version: 0,
    inputPrice: 0,
    outputPrice: 0,
    currency: 'CNY',
    maxOutput: 1800,
  })
  await post('/admin/models/default', { routeId: 'studio-model' }, 'PUT')
  await post('/admin/models/allowances', {
    personId: username,
    routeId: 'studio-model',
    dailyLimit: 120000,
    enabled: true,
  })
  const token = await wb.login({ username, password }),
    id = randomUUID()
  const get = async (p) => (await wb.request(p, { token })).json()
  const template = (await get('/projects/templates')).find((t) => t.id === 'general')
  const design = '/projects/' + id + '/design-work'
  await wb.request('/projects/' + id, {
    token,
    method: 'PUT',
    data: {
      version: 0,
      name: '巡检工单平台',
      organizationId: org,
      ownerId: username,
      customerId: null,
      templateId: template.id,
      templateVersion: template.version,
      status: 'DRAFT',
      values: { objective: '现场报修后可追踪派工与复核状态。' },
      required: {},
      customFields: [],
    },
  })
  await native(wb.base, wb.scratch, async (p) => {
    await p.setViewportSize({ width: 1430, height: 950 })
    const btn = (name) => p.getByRole('button', { name, exact: true })
    const ask = p.getByRole('textbox', { name: '设计问题' }),
      studio = p.locator('.studio')
    async function enter() {
      await p.locator('#username').fill(username)
      await p.locator('#password').fill(password)
      await btn('登录').click()
      await p.locator('#workspace-navigation').waitFor()
      await p.evaluate((id) => (location.hash = '/projects/' + id + '?step=information'), id)
      await p.getByRole('tab', { name: '设计与任务', exact: true }).click()
      await p.waitForURL('**/#/chat/projects/*/design*')
      await studio.waitFor()
    }
    const shot = async (name) => {
      await p.evaluate(() => document.fonts.ready)
      await p.locator('.design-head').scrollIntoViewIfNeeded()
      await p.screenshot({ path: path.join(out, name + '.png') })
    }
    try {
      await enter()
      await shot('01-architecture')
      await p.getByLabel('当前章节').selectOption({ label: '组件与职责' })
      await ask.fill('现场端提交工单，工单服务校验并写入工单库。基于这三个组件起草职责与交互，方案要短。')
      await ask.press('Enter')
      await btn('采用到方案').waitFor({ timeout: 125000 })
      assert.ok(await p.locator('.proposal-bar').isVisible())
      assert.equal((await get(design)).document, null)
      await btn('采用并保存').click()
      await p.getByText('已保存设计文档 V1', { exact: true }).waitFor()
      await p
        .locator('.paper-pane .design-paper')
        .getByRole('heading', { name: '组件与职责', exact: true })
        .waitFor()
      checks.push('模型按架构模板起草，采用后更新左侧预览')
      await ask.fill('按刚才方案绘制调用关系：现场端到工单服务，工单服务到工单库。')
      await btn('生成设计图').click()
      await btn('插图到方案').waitFor({ timeout: 125000 })
      await btn('插图到方案').click()
      await p.locator('.paper-pane figure svg[role=img]').waitFor()
      assert.ok((await p.locator('.paper-pane figure svg').boundingBox()).height > 75)
      assert.ok((await p.locator('.paper-pane figure svg polyline').count()) >= 1)
      await shot('02-design-with-diagram')
      assert.ok(
        await btn('发送设计问题').evaluate((el) => {
          const r = el.getBoundingClientRect()
          return (
            r.bottom <= innerHeight &&
            el.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2))
          )
        }),
        '对话输入区应始终可以使用',
      )
      await btn('保存设计文档').click()
      await p.getByText('已保存设计文档 V2', { exact: true }).waitFor()
      const saved = await get(design)
      assert.match(saved.document.body, /~~~design-map/)
      assert.equal(saved.document.version, 2)
      const turns = await get(design + '/topics/architect')
      assert.equal(turns.length, 2)
      assert.ok(calls.some((c) => c.messageCount >= 4 && c.status === 200))
      checks.push('DSH 后续调用带历史；生成关系图、采用并保存 V2，Java 原文含完整图数据')
      await ask.fill('把刚才的组件职责改写成三条短清单，每条仅说明一个组件的职责。')
      await ask.press('Enter')
      await btn('更新本节正文').waitFor({ timeout: 125000 })
      assert.equal(await p.locator('.paper-pane figure svg[role=img]').count(), 1)
      await btn('采用并保存').click()
      await p.locator('.el-message-box').getByRole('button').last().click()
      await p.getByText('已保存设计文档 V3', { exact: true }).waitFor()
      const revised = await get(design)
      assert.ok(revised.document.body.includes(turns[1].insertText))
      assert.equal(revised.document.version, 3)
      checks.push('再次用对话改写章节，保存 V3 后原插图仍在')
      await btn('程序员').click()
      await p.getByLabel('当前章节').selectOption({ label: '测试与验收' })
      await ask.fill('如何验证同一工单重复提交只生成一条记录？')
      await btn('发送设计问题').click()
      await p.locator('.turns .assistant-turn .message-markdown').last().waitFor({ timeout: 125000 })
      const dev = await get(design + '/topics/developer')
      assert.equal(dev.length, 1)
      assert.equal(dev[0].section, '测试与验收')
      assert.equal(await p.locator('.turns .user-turn').count(), 1)
      await shot('03-developer')
      await p.setViewportSize({width:1024,height:530})
      const frame=p.locator('.workspace-body')
      async function checkFrame(){
        assert.ok(await frame.evaluate(el=>{el.scrollTop=90000;return el.scrollTop===0&&el.scrollHeight<=el.clientHeight+2}),'整页不应产生第二条滚动条')
        for(const target of [p.locator('.design-head h1'),btn('发送设计问题')]){
          assert.ok(await target.evaluate(el=>{const r=el.getBoundingClientRect();return r.top>=0 && r.bottom<=innerHeight && el.contains(document.elementFromPoint(r.x+r.width/2,r.y+r.height/2))}),'页面标题和发送键须可见可达')
        }
      }
      await p.locator('.turns').evaluate(el=>{el.scrollTop=el.scrollHeight})
      await checkFrame()
      const openLab=btn('领域拆解工具')
      await openLab.click()
      const drawer=p.getByRole('dialog',{name:'领域拆解工具'})
      await drawer.waitFor()
      await drawer.getByRole('textbox',{name:'需求依据'}).fill('先保留这段资料')
      await drawer.getByRole('button',{name:'接口契约'}).click()
      await drawer.getByRole('textbox',{name:'异常条件与应答'}).fill('返回冲突，保留原记录')
      await drawer.locator('.el-drawer__body').evaluate(el=>{el.scrollTop=el.scrollHeight})
      await drawer.getByRole('button',{name:'生成作业拆分'}).waitFor()
      for(const target of [drawer.locator('.el-drawer__header'),drawer.locator('.el-drawer__footer')]){
        assert.ok(await target.evaluate(el=>{const r=el.getBoundingClientRect();return r.top>=-1 && r.height>0 && r.bottom<=innerHeight+1}))
      }
      await p.screenshot({path:path.join(out,'05-short-drawer.png')})
      await p.keyboard.press('Escape');await drawer.waitFor({state:'hidden'});await checkFrame()
      await openLab.click();assert.equal(await drawer.getByRole('textbox',{name:'异常条件与应答'}).inputValue(),'返回冲突，保留原记录')
      await drawer.getByRole('button',{name:'放弃开发草稿'}).click()
      await drawer.getByRole('button',{name:'验收样例'}).click()
      await drawer.getByRole('textbox',{name:'验收样例期望'}).waitFor()
      await p.keyboard.press('Escape');await drawer.waitFor({state:'hidden'})
      await p.screenshot({path:path.join(out,'06-short-return.png')})
      checks.push('1024×530 矮窗滚动到底，标题和发送键保持可见；工具抽屉分组、固定操作栏、关闭再开保留输入')

      await p.setViewportSize({ width: 570, height: 830 })
      await btn('方案文档').click()
      await shot('04-narrow')
      await btn('专题对话').click()
      await p.setViewportSize({ width: 1430, height: 950 })
      assert.ok(await studio.evaluate((el) => el.scrollWidth <= el.clientWidth + 1))
      checks.push('程序员模板有独立讨论，窄窗预览与对话可用')
      await p.locator('.mw-account').click()
      await p.getByText('退出登录', { exact: true }).click()
      await p.locator('#username').fill(username)
      await p.locator('#password').fill(password)
      await btn('登录').click()
      await p.locator('#workspace-navigation').getByRole('link', { name: '对话', exact: true }).click()
      await p.getByRole('link', { name: '巡检工单平台 · 架构', exact: true }).click()
      await p.waitForURL('**/#/chat/projects/*/design*')
      await p.locator('.paper-pane figure svg').waitFor()
      await p.locator('.turns .user-turn').nth(1).waitFor()
      await p.locator('.turns .user-turn').nth(2).waitFor()
      assert.equal(await p.locator('.turns .user-turn').count(), 3)
      assert.equal((await get(design)).document.body, revised.document.body)
      checks.push('重登后架构讨论、设计正文和图恢复，未创建研发任务')
      assert.equal((await get(design)).tasks.length, 0)
    } catch (e) {
      await p.screenshot({ path: path.join(out, 'failure.png') })
      throw new Error(
        e.message +
          ' ' +
          (
            await p
              .locator('.studio')
              .innerText({ timeout: 1000 })
              .catch(() => '')
          ).slice(-1100),
      )
    }
  })
}
withLocalModel((url) => withIsolatedWorkbench((wb) => verify(wb, url)), calls)
  .catch((e) => {
    console.error(e.message)
    process.exitCode = 1
  })
  .finally(() => {
    fs.writeFileSync(
      path.join(out, 'results.json'),
      JSON.stringify({ passed: !process.exitCode, checks, calls }, null, 2),
    )
    console.log(out)
  })
