'use strict'
const assert = require('node:assert/strict')
const path = require('node:path'),
  fs = require('node:fs')
const { withIsolatedWorkbench } = require('../verify-sop.cjs')
const { native } = require('../../frontend/design-review/2026-11-25/checks/projects-live.cjs')
const root = path.resolve(__dirname, '../..'),
  out = path.join(root, 'acceptance', 'workspace-height', new Date().toISOString().replace(/[:.]/g, '-'))
fs.mkdirSync(out, { recursive: true })
process.env.MAILUO_UI_CLIENT = path.join(
  root,
  'frontend/src-tauri/target/release/mailuo-workbench-desktop.exe',
)
const { randomUUID, randomBytes } = require('node:crypto')
const checks = []
const routes = [
  ['/my-workbench', '.position-board'],
  ['/projects', '.project-page'],
  ['/projects/new', '.project-page'],
  ['/finance/funds', '.finance-page'],
  ['/invoices', '.invoice-page'],
  ['/meetings', '.meeting-page'],
  ['/tasks/mine', '.task-inbox'],
  ['/market/follow-ups', '.market-work'],
  ['/workplace-directory', '.admin-page'],
  ['/access', '.admin-page'],
  ['/contracts/intake', '.intake-page'],
  ['/management/usage', '.admin-page'],
  ['/infrastructure/models', '.admin-page'],
  ['/infrastructure/meeting-budget', '.admin-page'],
  ['/infrastructure/speech', '.admin-page'],
  ['/crm/customers', '.crm-page'],
  ['/crm/customers/interviews', '.visit-work'],
  ['/crm/customers/people/new', '.crm-person-page'],
  ['/organization/structure', '.admin-page'],
  ['/organization/people', '.admin-page'],
  ['/organization/people/appointments/new', '.appointment-page'],
  ['/organization/positions', '.admin-page'],
  ['/organization/appointments', '.admin-page'],
  ['/restricted', '.el-result'],
  ['/chat/contracts', '.intake-page'],
  ['/chat', '.general-chat'],
]
async function examples(wb) {
  const account = { username: 'qa-layout', password: randomBytes(24).toString('hex') },
    org = 'layout-team'
  let token = await wb.login(wb.admin)
  const write = async (route, data, method = 'POST') => {
    const response = await wb.request(route, { token, data, method })
    const raw = await response.text()
    return raw ? JSON.parse(raw) : null
  }
  await write('/admin/organizations', { id: org, displayName: '窗口验收组' })
  await write('/admin/positions', { id: 'layout-role', displayName: '业务经办', organizationId: org })
  await write(
    '/admin/crm/positions/layout-role',
    { version: 0, capabilities: ['CUSTOMER_MAINTAINER', 'MARKETING'] },
    'PUT',
  )
  await write('/admin/accounts', {
    ...account,
    personId: account.username,
    displayName: '布局经办人',
    profile: { homeOrganizationId: org },
  })
  await write('/admin/appointments', {
    personId: account.username,
    positionId: 'layout-role',
    effectiveFrom: '2020-01-01T00:00:00Z',
  })
  const permissions = [
    'contracts.manage',
    'contracts.original.read',
    'contracts.finance.read',
    'projects.read',
    'projects.manage',
    'knowledge.read',
    'knowledge.manage',
    'customers.person.read',
    'customers.company.read',
    'customers.person.feedback.write',
    'customers.person.feedback.read',
    'invoices.read',
    'invoices.manage',
    'finance.reconcile',
  ]
  await write('/admin/access/roles', {
    id: 'layout-reader',
    name: '测试经办',
    version: 0,
    enabled: true,
    permissions,
  })
  await write('/admin/access/grants', {
    personId: account.username,
    roleId: 'layout-reader',
    scope: 'DEPARTMENT',
    organizationIds: [org],
  })
  await write(
    '/admin/content-labels?subjectType=PERSON&subjectId=' + account.username,
    { version: 0, labels: ['FINANCE', 'TECHNICAL'] },
    'PUT',
  )
  token = await wb.login(account)
  const person = 'qa-person',
    company = 'qa-company',
    name = '样本单位',
    project = randomUUID(),
    invoice = randomUUID(),
    flow = randomUUID(),
    task = randomUUID()
  for (const [id, type, display] of [
    [company, 'COMPANY', name],
    [person, 'PERSON', '测试联系人'],
  ])
    await write('/crm/customers', {
      id,
      type,
      name: display,
      organizationId: org,
      version: 0,
      enabled: true,
      aliases: [],
    })
  const interview = await write('/crm/customers/' + person + '/follow-ups', {
    requestId: randomUUID(),
    subject: '项目访谈',
    outcome: '已了解需求。',
    nextStep: '复核材料',
  })
  const draft = await write('/contracts/intake/working-drafts', {})
  const contract = await write('/contracts/intake/working-drafts/' + draft.id + '/register', {
    version: draft.version,
    number: 'QA-LAYOUT',
    title: '窗口测试合同',
    noNumber: false,
    customerId: company,
    partyA: name,
    partyB: '测试服务方',
    ourSide: 'B',
    content: {
      summary: '桌面布局测试',
      amount: '1000',
      currency: 'CNY',
      technicalExcerpt: '样例交付',
      milestones: [],
      payments: [],
    },
    lifecycle: { signedOn: '2026-10-01', effectiveOn: '2026-10-01', status: 'IN_PROGRESS' },
  })
  const templates = await (await wb.request('/projects/templates', { token })).json(),
    template = templates.find((t) => t.id === 'general')
  await write(
    '/projects/' + project,
    {
      version: 0,
      name: '样本项目',
      organizationId: org,
      ownerId: account.username,
      customerId: company,
      templateId: template.id,
      templateVersion: template.version,
      status: 'DRAFT',
      values: {},
      required: {},
      customFields: [],
    },
    'PUT',
  )
  await write(
    '/invoices/' + invoice,
    {
      organizationId: org,
      version: 0,
      confirm: false,
      data: { direction: 'SALES', credit: false, invoiceNumber: 'QA12345678', currency: 'CNY', links: {} },
    },
    'PUT',
  )
  await write(
    '/finance/flows/' + flow,
    {
      organizationId: org,
      direction: 'RECEIPT',
      bookedOn: '2026-10-01',
      reference: 'QA-LAYOUT',
      counterparty: name,
      currency: 'CNY',
      amount: '1000',
    },
    'PUT',
  )
  const start = Date.now() + 48 * 3600000
  const meeting = await write('/meetings', {
    requestId: randomUUID(),
    topic: '交付评审',
    participantIds: [],
    startAt: new Date(start).toISOString(),
    endAt: new Date(start + 1800000).toISOString(),
    agenda: ['核对材料'],
    materials: [],
  })
  await write('/tasks/create', {
    id: task,
    title: '核对验收材料',
    ownerId: account.username,
    organizationId: org,
  })
  return {
    account,
    extra: [
      ['/projects/' + project, '.project-page'],
      ['/chat/projects/' + project + '/design', '.design-chat-page'],
      ['/chat/contracts/' + contract.id + '/follow-up', '.contract-follow-up-page'],
      ['/invoices/' + invoice, '.invoice-page'],
      ['/invoices/new', '.invoice-page'],
      ['/finance/funds/' + flow, '.finance-page'],
      ['/meetings/' + meeting.id, '.meeting-detail'],
      ['/tasks/mine/' + task, '.task-inbox'],
      ['/crm/customers/people/' + person, '.crm-person-page'],
      ['/crm/customers/' + person + '/interviews/' + interview.id, '.admin-page'],
    ],
  }
}
async function screenshot(p, filename) {
  await p.waitForFunction(() => !document.querySelector('.el-message'))
  await p.screenshot({ path: path.join(out, filename), animations: 'disabled' })
}
const designMetrics = []
const sharedFormMetrics = []
async function inspectProjectForm(p) {
  const sheet = p.locator('.project-editor')
  for (const [width,height] of [[1180,560],[400,480],[650,580]]) {
    await p.setViewportSize({width,height})
    await p.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
    const data = await sheet.evaluate(el => {
      const fieldArea = el.querySelector('.project-fields-scroll')
      const rect = node => node.getBoundingClientRect()
      const round = n => Math.round(n * 10) / 10
      const grid = fieldArea.querySelector('.admin-form-grid')
      const [first,department,owner] = grid.children
      const header = el.closest('.project-page').querySelector('.admin-heading')
      const tabs = el.querySelector('.form-sections')
      const label = first.querySelector('.el-form-item__label')
      const control = first.querySelector('.el-input__wrapper')
      const actions = el.querySelector('footer')
      fieldArea.scrollTop = 0
      const data = {
        cssWidth: innerWidth, cssHeight: innerHeight,
        leftInset: round(rect(tabs).left-el.closest('.project-page').getBoundingClientRect().left),
        titleFieldOffset: round(rect(header).left-rect(control).left),
        labelControlGap: round(rect(control).top-rect(label).bottom),
        inputHeight: round(rect(control).height),
        tabHeight: round(rect(tabs.querySelector('button')).height),
        tabsToFirstField: round(rect(first).top-rect(tabs).bottom),
        columns: getComputedStyle(grid).gridTemplateColumns.split(' ').length,
        departmentOwnerOffset: round(rect(department).top-rect(owner).top),
        rowGap: getComputedStyle(grid).rowGap,
        footerClearance: round(rect(actions).top-rect(fieldArea).bottom),
        footerWithinViewport: rect(actions).bottom <= innerHeight + 1
      }
      fieldArea.scrollTop = fieldArea.scrollHeight
      data.lastFieldReachable = rect(grid.lastElementChild).bottom <= rect(fieldArea).bottom+1
      fieldArea.scrollTop = 0
      return data
    })
    designMetrics.push(data)
    await screenshot(p,'project-form-'+width+'.png')
    assert.ok(Math.abs(data.titleFieldOffset)<=1 && data.footerClearance>=-1 && data.footerWithinViewport && data.lastFieldReachable, JSON.stringify(data))
    assert.ok(data.inputHeight===32 && data.tabHeight>=32 && data.labelControlGap>=3 && data.labelControlGap<=6 && data.tabsToFirstField>=11 && data.tabsToFirstField<=17, JSON.stringify(data))
    assert.equal(data.columns,width===400?1:2)
  }
}
async function checkEntry(p, route) {
  const button = (name) => p.getByRole('button', { name, exact: true })
  const snap = async (name) => {
    const labels = { 'employee-profile': '员工档案栏目', 'invoice-face': '发票登记栏目', 'customer-contact': '客户档案栏目' }
    if (labels[name]) {
      const nav = p.getByRole('navigation', { name: labels[name] })
      const geometry = await nav.evaluate(el => {
        const form = el.closest('form'), tab = el.querySelector('[aria-pressed=true]')
        const control = Array.from(form.querySelectorAll('.el-input__wrapper,.el-select__wrapper')).find(node => node.getBoundingClientRect().height > 0)
        const label = control.closest('.el-form-item').querySelector('.el-form-item__label')
        return {
          tabHeight: tab.getBoundingClientRect().height,
          underline: getComputedStyle(tab,'::after').height,
          inputHeight: control.getBoundingClientRect().height,
          labelGap: Math.round(control.getBoundingClientRect().top-label.getBoundingClientRect().bottom)
        }
      })
      sharedFormMetrics.push({screen:labels[name], ...geometry})
      assert.ok(geometry.tabHeight===32 && geometry.underline==='2px' && geometry.inputHeight===32 && geometry.labelGap===4, JSON.stringify(geometry))
    }
    await screenshot(p, name + '.png')
  }
  if (route === '/crm/customers/people/new') {
    const name = p.getByPlaceholder('输入客户姓名')
    await name.fill('窗口验收联系人')
    await button('联系方式').click()
    const phone = p.getByRole('textbox', { name: '电话', exact: true })
    await phone.fill('01012345678')
    await button('档案补充').click()
    assert.equal(await phone.count(), 0)
    await button('身份与归口').click()
    assert.equal(await name.inputValue(), '窗口验收联系人')
    await button('联系方式').click()
    assert.equal(await phone.inputValue(), '01012345678')
    await snap('customer-contact')
    await button('保存档案').click()
    await p.waitForURL((url) => !url.hash.startsWith('#/crm/customers/people/new'))
    await p.getByRole('heading', { name: '窗口验收联系人', exact: true }).waitFor()
    return '从身份到联系方式和补充资料，切回后姓名、电话均保留'
  }
  if (route === '/invoices/new') {
    const number = p.getByLabel('发票号码', { exact: true })
    await number.fill('QA000121')
    await button('购销与税额').click()
    await p.getByLabel('发票销售方', { exact: true }).fill('测试销售方')
    await button('业务关联').click()
    await button('票面').click()
    assert.equal(await number.inputValue(), 'QA000121')
    await snap('invoice-face')
    await number.fill('')
    await button('购销与税额').click()
    const seller = p.getByLabel('发票销售方', { exact: true })
    assert.equal(await seller.inputValue(), '测试销售方')
    await seller.fill('')
    // Persist the edited draft only in this isolated database, then reload and verify it.
    await seller.fill('测试销售方')
    await button('保存草稿').click()
    await p.waitForURL((url) => !url.hash.endsWith('/new'))
    return '三栏切换保留票号和销售方，测试草稿保存并打开详情'
  }
  if (route === '/projects/new') {
    const intake = p.getByRole('region', { name: '从资料建立项目' })
    const submit = intake.getByRole('button', { name: '提取并建立项目' })
    await submit.waitFor()
    assert.ok(await submit.evaluate(el => { const r=el.getBoundingClientRect();return r.top>=0 && r.bottom<=window.innerHeight }), '资料建档操作应在矮窗首屏可见')
    await button('手工填表').click()
    await p.getByRole('radio').first().check()
    await button('使用此模板').click()
    const nav = p.getByRole('navigation', { name: '项目建档栏目' }),
      first = nav.getByRole('button').first()
    const name = p.getByLabel('项目名称', { exact: true })
    await name.fill('短窗项目草稿')
    await nav.getByRole('button').nth(1).click()
    assert.equal(await name.count(), 0)
    await first.click()
    assert.equal(await name.inputValue(), '短窗项目草稿')
    await inspectProjectForm(p)
    await snap('project-template')
    await button('保存草稿').click()
    await p.waitForURL((url) => !url.hash.startsWith('#/projects/new'))
    return '资料建档默认入口可见；手工模板切栏保留名称，测试库保存草稿'
  }
  if (route === '/organization/people') {
    await button('新建档案').click()
    const modal = p.getByRole('dialog', { name: '新建员工档案' })
    await modal.getByLabel('姓名', { exact: true }).fill('测试姓名')
    await button('专长与备注').click()
    await button('任职与联系').click()
    await button('工作身份').click()
    assert.equal(await modal.getByLabel('姓名', { exact: true }).inputValue(), '测试姓名')
    await snap('employee-profile')
    await modal.getByRole('button', { name: '取消', exact: true }).click()
    return '员工档案首屏三项，切换三个栏目后姓名保留，取消关闭'
  }
  if (route === '/meetings') {
    await button('安排会议').click()
    await p.getByPlaceholder('填写本次要讨论的事项').fill('周会')
    const options = p.locator('details.meeting-plan-options')
    assert.equal(await options.count(), 2)
    for (const option of await options.all()) {
      await option.locator('summary').click()
      await option.locator('summary').click()
    }
    assert.equal(await p.getByPlaceholder('填写本次要讨论的事项').inputValue(), '周会')
    await snap('meeting-plan')
    await button('取消').click()
    return '主题和参会人先行，可核对默认时间，地点与资料按需打开'
  }
  if (route === '/contracts/intake') {
    await button('手工录入合同').click()
    const field = p.locator('details[data-review-section=identity]')
    await field.waitFor()
    assert.equal(await field.evaluate((el) => el.open), false)
    await field.locator(':scope > summary').click()
    await p.getByRole('textbox', { name: '合同标题', exact: true }).waitFor()
    await field.locator(':scope > summary').click()
    await snap('contract-review')
    return '手工核对卡默认只读摘要，展开可直接编辑合同标题，收起回到摘要'
  }
  if (route === '/finance/funds') {
    await button('登记流水').click()
    const modal = p.getByRole('dialog', { name: '登记资金流水' })
    await modal.locator('summary').click()
    await modal.getByLabel('备注', { exact: true }).fill('验收备注')
    await modal.locator('summary').click()
    await modal.locator('summary').click()
    assert.equal(await modal.getByLabel('备注', { exact: true }).inputValue(), '验收备注')
    await modal.getByRole('button', { name: '取消', exact: true }).click()
    return '记账方向和金额可直接核对，币种与备注可展开及收起'
  }
}
withIsolatedWorkbench(async (wb) => {
  assert.notEqual(new URL(wb.base).port, '8080')
  const { account, extra } = await examples(wb)
  for (const [identity, targets] of [
    [wb.admin, routes.filter(([r]) => /^\/(organization|infrastructure|access|management)/.test(r))],
    [
      account,
      [...routes.filter(([r]) => !/^\/(organization|infrastructure|access|management)/.test(r)), ...extra],
    ],
  ])
    await native(wb.base, wb.scratch, async (p) => {
      if (identity === wb.admin) {
        for (const [width, height] of [
          [1180, 560],
          [650, 580],
        ]) {
          await p.setViewportSize({ width, height })
          const login = p.getByRole('button', { name: '登录', exact: true })
          await login.waitFor()
          const box = await login.boundingBox()
          const visible = box && box.y >= 0 && box.y + box.height <= height && box.x + box.width <= width
          const item = {
            width,
            height,
            route: '/login',
            heading: '登录',
            status: visible ? '通过' : '超出视口',
          }
          if (width === 650) {
            item.screenshot = '650-login.png'
            await screenshot(p, item.screenshot)
          }
          checks.push(item)
        }
        await p.setViewportSize({ width: 1180, height: 560 })
      }
      await p.locator('#username').fill(identity.username)
      await p.locator('#password').fill(identity.password)
      await p.getByRole('button', { name: '登录', exact: true }).click()
      await p.locator('#workspace-navigation').waitFor()
      for (const [width, height] of [
        [1180, 560],
        [650, 580],
      ]) {
        await p.setViewportSize({ width, height })
        if (width <= 760) {
          const toggle = p.getByRole('button', { name: '展开或收起侧栏' })
          const sidebar = p.locator('#workspace-navigation')
          await sidebar.waitFor({ state: 'hidden' })
          await toggle.click()
          await sidebar.waitFor()
          await p.getByRole('button', { name: '关闭侧栏' }).click()
          await sidebar.waitFor({ state: 'hidden' })
        }
        for (const [route, selector] of targets) {
          await p.evaluate((r) => {
            location.hash = r
          }, route)
          await p.waitForFunction((r) => location.hash === '#' + r, route, { timeout: 2000 }).catch(() => {})
          const pane = p.locator('.workspace-body').locator(selector).first()
          if (
            !(await pane.waitFor({ timeout: 3000 }).then(
              () => true,
              () => false,
            )) ||
            new URL(p.url()).hash.split('?')[0] !== '#' + route
          ) {
            checks.push({ width, height, route, observed: new URL(p.url()).hash, status: '未进入该页' })
            continue
          }
          if (route.endsWith('/follow-up')) await p.getByRole('textbox', { name: '合同消息' }).waitFor()
          if (route === '/chat/contracts') await p.getByText('录入一份合同', { exact: true }).waitFor()
          if (route === '/market/follow-ups') await pane.locator('input').first().waitFor()
          if (route.endsWith('/design'))
            await p
              .locator('.design-work[aria-busy=false] .design-modes button:not([disabled])')
              .first()
              .waitFor()
          if (route === '/projects/new')
            await p.getByRole('button', { name: '资料建档', exact: true }).waitFor()
          if (route === '/crm/customers/people/new') await p.getByPlaceholder('输入客户姓名').waitFor()
          if (route.startsWith('/invoices/') && route !== '/invoices/new')
            await p.locator('.invoice-overview').waitFor()
          if (/^\/projects\/(?!new$)[^/]+$/.test(route)) await p.locator('.project-overview').waitFor()
          if (route === '/projects') await p.locator('.project-list-panel').waitFor()
          if (route.startsWith('/meetings/')) await p.locator('.meeting-detail h1').waitFor()
          await p.evaluate(
            () => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve))),
          )
          const layout = await pane.evaluate((el) => {
            const host = document.querySelector('.workspace-body'),
              head = el.querySelector(':scope > .admin-page-toolbar, :scope > .board-heading')
            const old = el.scrollTop
            el.scrollTop = el.scrollHeight
            const top = host.getBoundingClientRect().top
            const inputs = [
              ...el.querySelectorAll(
                'input:not([type=checkbox],[type=radio],[readonly],[type=file],[type=hidden]),textarea',
              ),
            ].filter((n) => n.getClientRects().length > 0)
            const sidebar = document.querySelector('#workspace-navigation')
            const shell = document.querySelector('.workspace'),
              main = document.querySelector('.mw-main')
            const state = {
              cssWidth: window.innerWidth,
              cssHeight: window.innerHeight,
              compact: shell.classList.contains('is-compact'),
              sidebarWidth: sidebar.getBoundingClientRect().width,
              pageOverflowX: document.documentElement.scrollWidth - document.documentElement.clientWidth,
              shellWidth: shell.clientWidth,
              mainWidth: main.clientWidth,
              heading: el.querySelector('h1,h2')?.textContent?.trim(),
              titleInset: el.querySelector('h1') ? Math.round(el.querySelector('h1').getBoundingClientRect().left-main.getBoundingClientRect().left) : null,
              titleFont: el.querySelector('h1') ? getComputedStyle(el.querySelector('h1')).fontSize : null,
              displayedInputs: inputs.length,
              outerOverflow: Math.max(0, host.scrollHeight - host.clientHeight),
              horizontal: Math.max(0, host.scrollWidth - host.clientWidth),
              headerClipped: !!(el.scrollTop > 3 && head && head.getBoundingClientRect().bottom < top + 3),
            }
            el.scrollTop = old
            return state
          })
          const ok =
            (width > 760 || layout.sidebarWidth === 0) &&
            layout.pageOverflowX <= 2 &&
            layout.outerOverflow <= 2 &&
            layout.horizontal <= 2 &&
            !layout.headerClipped
          checks.push({ width, height, route, ...layout, status: ok ? '通过' : '超出视口' })
          {
            const file = width + '-' + route.slice(1).replaceAll('/', '-') + '.png'
            await screenshot(p, file)
            checks.at(-1).screenshot = file
          }
          if (width === 650) checks.at(-1).interaction = await checkEntry(p, route)
        }
      }
    })
})
  .catch((e) => {
    console.error(e.stack)
    checks.push({ status: '执行中断', error: e.message })
    process.exitCode = 1
  })
  .finally(() => {
    fs.writeFileSync(path.join(out, 'shared-form-metrics.json'), JSON.stringify(sharedFormMetrics,null,2))
    fs.writeFileSync(path.join(out, 'design-metrics.json'), JSON.stringify(designMetrics,null,2))
    fs.writeFileSync(path.join(out, 'results.json'), JSON.stringify(checks, null, 2))
    console.log(out, checks.filter((c) => c.status === '通过').length + '/' + checks.length)
    const failures = checks.filter((c) => c.status !== '通过')
    if (failures.length) {
      console.log(failures)
      process.exitCode = 1
    }
  })
