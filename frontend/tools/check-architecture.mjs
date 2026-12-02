import { readdir, readFile } from 'node:fs/promises'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const failures = []
const chatHosts = new Set([
  'GeneralChatPage.vue', 'projects/ProjectStageChat.vue',
  'contract-intake/ContractFollowUpPage.vue', 'contract-intake/ContractFollowUpChat.vue',
  'contract-intake/ContractAgentIntake.vue',
])
async function files(folder) {
  const entries = await readdir(folder, { withFileTypes: true })
  return (await Promise.all(entries.map(entry => entry.isDirectory() ? files(join(folder, entry.name)) : join(folder, entry.name)))).flat()
}
for (const file of (await files(join(root, 'src'))).filter(file => /\.(ts|vue)$/.test(file))) {
  const path = relative(join(root, 'src'), file).replaceAll('\\', '/')
  const source = await readFile(file, 'utf8')
  for (const [, specifier] of source.matchAll(/from\s+['"]([^'"]+)['"]/g)) {
    if (path.startsWith('ui/') && specifier.startsWith('@tauri-apps/')) failures.push(`${path}: 界面不得直接调用 Tauri`)
    if (specifier.startsWith('.')) {
      const target = relative(join(root, 'src'), resolve(dirname(file), specifier)).replaceAll('\\', '/')
      if (path.startsWith('api/') && /^(application|ui|agent)\//.test(target)) failures.push(`${path}: API 反向依赖 ${target}`)
      if (path.startsWith('application/') && /^(ui|agent)\//.test(target)) failures.push(`${path}: 业务用例依赖界面 ${target}`)
    }
  }
  if (path.startsWith('ui/') && !path.startsWith('ui/primitives/')) {
    if (!chatHosts.has(path.slice(3)) && /<(?:AgentComposer|ProjectExecutionGuide|ProjectStageChat|ContractFollowUpChat)\b/.test(source))
      failures.push(`${path}: 业务办理页应跳转到对话路由，不能嵌入对话区`)
    if (/<El(?:Dialog|Drawer)\b/.test(source)) failures.push(`${path}: 浮层应使用统一 AdminDialog/AdminDrawer`)
    if (/ElMessageBox\.(?:confirm|prompt|alert)\s*\(/.test(source)) failures.push(`${path}: 确认框应使用统一主题入口`)
    if (/\bfetch\s*\(/.test(source)) failures.push(`${path}: 界面不得直接请求服务端`)
  }
}
// Guard the actual business-to-chat boundary, including reintroducing the old
// nested coach under a wrapper. Dedicated conversation routes may own a composer.
const businessEntries = ['projects/ProjectExecution.vue','projects/ProjectPage.vue','crm/CustomerRelationshipsPanel.vue',
  'contract-intake/ContractFollowUpDrawer.vue']
for (const entry of businessEntries) {
  const source = await readFile(join(root, 'src/ui', entry), 'utf8')
  if (/>\s*(?:带我办理|进入对话)\s*<\/ElButton>/.test(source) && !source.includes('openBusinessConversation('))
    failures.push(`${entry}: 办理按钮须通过业务会话交接用例打开`)
}
for (const entry of ['GeneralChatPage.vue','projects/ProjectStageChat.vue','contract-intake/ContractFollowUpChat.vue','contract-intake/ContractAgentIntake.vue']) {
  const source = await readFile(join(root, 'src/ui', entry), 'utf8')
  if (!/<AgentComposer\b/.test(source)) failures.push(`${entry}: 会话输入须保留统一 AgentComposer`)
}
const rustBuild = await readFile(join(root, 'src-tauri/build.rs'), 'utf8')
for (const file of ['model-bridge.mjs', 'contract-tools.mjs', 'contract-follow-up-actions.mjs']) {
  if (!rustBuild.includes(`../agent/${file}`)) failures.push(`${file}: 没有纳入 Tauri 重建依赖`)
}
for (const file of ['tsconfig.base.json', ...['cordis', 'cosmokit', 'schemastery'].map(name => `vendor/${name}/src/index.ts`)]) {
  const path = `agent/vendor/deepseek-harness/${file}`
  try { await readFile(join(root, path)) } catch { failures.push(`${path}: 缺少与 Harness 同版本的源码依赖，不能依赖本机 node_modules`) }
}
const tools = await readFile(join(root, 'agent/contract-tools.mjs'), 'utf8')
if (/from\s+['"](?:node:(?:fs|child_process)|.*(?:api|application)\/)/.test(tools)) failures.push('合同本地工具不得持有业务提交或系统执行能力')
if (failures.length) throw Error(failures.join('\n'))
console.log('通过：API／用例／界面分层、统一浮层、本地工具边界与 DSH 构建依赖。')
