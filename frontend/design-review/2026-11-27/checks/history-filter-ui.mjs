// node frontend/design-review/2026-11-27/checks/history-filter-ui.mjs
import assert from 'node:assert/strict'
import { mkdir, writeFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'

const require = createRequire(import.meta.url)
const { chromium } = require(join(homedir(), '.cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright'))
const root = fileURLToPath(new URL('../../../', import.meta.url))
const output = join(root, '../acceptance/product-report/2026-11-27/follow-up/history/filter')
const moduleId = 'virtual:history-filter-test'
const main = `
import { createApp, h } from 'vue'
import { createRouter, createMemoryHistory, RouterView } from 'vue-router'
import HistoryPage from '/src/ui/history/ConversationHistoryPage.vue'
import '/src/ui/theme.css'
import '/src/ui/admin-theme.css'
window.__TAURI_INTERNALS__ = { async invoke(name, args) {
  const { status, body } = await window.fixtureIpc(name, args)
  if (status >= 400) throw { status, message: body }
  return body
} }
const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', component: HistoryPage }] })
createApp({ render: () => h(RouterView) }).use(router).mount('#test')`

const server = await createServer({
  root, cacheDir: join(tmpdir(), 'mailuo-history-filter-vite'), logLevel: 'warn',
  server: { host: '127.0.0.1', port: 58479, strictPort: true, hmr: false },
  plugins: [{
    name: 'history-filter-test',
    resolveId: id => id === moduleId ? id : null,
    load: id => id === moduleId ? main : null,
    configureServer(vite) {
      vite.middlewares.use('/__history', (_, res) => {
        res.setHeader('Content-Type', 'text/html;charset=utf-8')
        res.end('<!doctype html><html lang="zh-CN"><meta charset="utf-8"><main id="test" style="padding:24px"></main><script type="module" src="/@id/virtual:history-filter-test"></script></html>')
      })
    },
  }],
})

function item(id, title, state, version) {
  const kind = 'CONTRACT_FOLLOW_UP'
  return { subject: { id, kind, title, detail: '合同对话' },
    organization: { kind, subjectId: id, category: '服务合同', projectId: null, state, version, conversationStarted: true } }
}
const active = item('active', '当前服务合同', 'ACTIVE', 3)
const deleted = item('deleted', '往期服务合同', 'DELETED', 7)
const rows = [active, deleted]
const pending = Promise.withResolvers()
let waitForDeleted = true
const calls = [], report = { mode: 'Vue 产品组件与受控 Tauri IPC', checks: [], calls, errors: [] }

async function ipc(name, { request }) {
  const call = { ...request }
  calls.push(call)
  if (name !== 'conversation_organization_request') throw Error('未预期的命令 ' + name)
  if (request.operation === 'history') {
    if (request.state === 'DELETED' && waitForDeleted) {
      waitForDeleted = false
      await pending.promise
      call.status = 503
      return { status: 503, body: '历史服务暂时不可用' }
    }
    const items = rows.filter(row => row.organization.state === request.state)
    call.status = 200
    return { status: 200, body: { items, total: items.length, nextOffset: items.length, hasMore: false, categories: ['服务合同'] } }
  }
  const row = rows.find(row => row.subject.id === request.id)
  if (request.operation === 'read') return { status: 200, body: row.organization }
  if (request.operation !== 'save' || !row) throw Error('未预期的请求 ' + JSON.stringify(request))
  if (row.organization.version !== request.input.version) {
    call.status = 409
    return { status: 409, body: '对话整理信息已有更新' }
  }
  row.organization = { ...row.organization, ...request.input, version: row.organization.version + 1 }
  call.status = 200
  return { status: 200, body: row.organization }
}

let browser
try {
  await mkdir(output, { recursive: true })
  await server.listen()
  browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || 'C:/Program Files/Google/Chrome/Application/chrome.exe' })
  const page = await browser.newPage({ viewport: { width: 1120, height: 700 } })
  page.setDefaultTimeout(20000)
  page.on('pageerror', error => report.errors.push(error.message))
  await page.exposeFunction('fixtureIpc', ipc)
  await page.goto('http://127.0.0.1:58479/__history', { waitUntil: 'commit' })
  const view = page.getByRole('region', { name: '对话历史' })
  const bodyRows = view.locator('.el-table__body-wrapper tbody tr')
  const restore = view.getByRole('button', { name: '恢复', exact: true })
  async function selectState(label) {
    await view.locator('.el-select__wrapper').filter({ has: page.getByRole('combobox', { name: '历史状态' }) }).click()
    await page.getByRole('option', { name: label, exact: true }).click()
  }
  async function observe(check) {
    const visibleRows = await bodyRows.allInnerTexts(), restoreButtons = await restore.count()
    report.checks.push({ check, visibleRows, restoreButtons })
    return { visibleRows, restoreButtons }
  }
  await view.getByRole('button', { name: active.subject.title, exact: true }).waitFor({ timeout: 90000 })
  await selectState('已删除')
  await view.getByText('正在读取对话', { exact: true }).waitFor()
  assert.deepEqual(await observe('已删除请求未返回时清空旧行和恢复入口'), { visibleRows: [], restoreButtons: 0 })
  pending.resolve()
  await view.getByText('历史服务暂时不可用', { exact: true }).waitFor()
  await view.getByText('未能读取对话，请刷新重试', { exact: true }).waitFor()
  assert.deepEqual(await observe('503 后保持空列表，并提供刷新'), { visibleRows: [], restoreButtons: 0 })
  const refresh = view.getByRole('button', { name: '刷新', exact: true })
  assert.ok(await refresh.isEnabled())
  await page.screenshot({ path: join(output, 'filter-503.png'), animations: 'disabled' })

  await refresh.click()
  await restore.waitFor()
  const visible = await observe('刷新成功后仅显示真实已删行')
  assert.equal(visible.visibleRows.length, 1)
  assert.match(visible.visibleRows[0], /往期服务合同/)
  assert.equal(visible.restoreButtons, 1)

  deleted.organization = { ...deleted.organization, state: 'ARCHIVED', version: 8, category: '异地归档' }
  await restore.click()
  await view.getByText('对话整理信息已有更新', { exact: true }).waitFor()
  const writes = calls.filter(r => r.operation === 'save')
  assert.equal(writes.length, 1)
  assert.equal(writes[0].id, 'deleted')
  assert.deepEqual(writes[0].input, { state: 'ACTIVE', version: 7, category: '服务合同', projectId: null })
  assert.equal(writes[0].status, 409)
  assert.equal(calls.some(r => r.operation === 'read'), false)
  assert.equal(deleted.organization.state, 'ARCHIVED')
  assert.equal(deleted.organization.version, 8)
  report.checks.push({ check: '恢复提交所见的第 7 版，409 保留另一终端的第 8 版', saved: writes[0], persisted: { ...deleted.organization } })
  await page.screenshot({ path: join(output, 'restore-409.png'), animations: 'disabled' })
  await refresh.click()
  await view.getByText('没有符合条件的对话', { exact: true }).waitFor()
  assert.deepEqual(await observe('冲突后刷新已删除列表，已归档行与恢复入口消失'), { visibleRows: [], restoreButtons: 0 })
  await selectState('已归档')
  await view.getByText('异地归档', { exact: true }).waitFor()
  assert.equal((await observe('切换已归档可见另一终端的分类和状态')).visibleRows.length, 1)
  assert.deepEqual(report.errors, [])
  report.passed = true
} catch (error) {
  report.error = error.stack
  throw error
} finally {
  await browser?.close()
  await server.close()
  await writeFile(join(output, 'results.json'), JSON.stringify(report, null, 2))
}
