// 真实 Vue 表单与消息组件；IPC 为受控替身，不写正式合同。
import assert from 'node:assert/strict'
import { createServer } from 'vite'
import { createRequire } from 'node:module'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'
import { writeFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
const { chromium } = createRequire(import.meta.url)(join(homedir(), '.cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright'))
const source = `
import{createApp,h}from'vue';import{createRouter,createMemoryHistory,RouterView}from'vue-router';
import Chat from'/src/ui/contract-intake/ContractFollowUpChat.vue';import{replyAutoRead}from'/src/application/reply-speech.ts';
import'/src/ui/theme.css';import'/src/ui/admin-theme.css';replyAutoRead.value=false;
const action={type:'record_actual',nodeId:'acceptance',label:'验收',date:'2022-10-08',evidence:'因为疫情，二零二二年的十月八号才验收，请更新。'};
const node={id:'acceptance',label:'验收',kind:'DELIVERY',state:'DATE_NEEDED',actualOn:null,actualSource:null,canEditActual:true};
window.__qa={calls:[],changes:[],action,node,denied:false,saveError:false};
window.__TAURI_INTERNALS__={transformCallback:callback=>{window.__qa.callback=callback;return 1},unregisterCallback:()=>{},invoke:async(name,args)=>{
 const q=window.__qa;q.calls.push({name,args});
 if(name==='conversation_organization_request')return{state:'ACTIVE',version:1,conversationStarted:true};
 if(name==='read_contract_follow_up_questions')return[{question:'这个合同什么时候验收？',answer:'需要核对**实际验收日期**。',actions:[]}];
 if(name==='ask_contract_follow_up'){q.callback({message:{sequence:0,kind:'done',phase:'complete',text:''},index:0});return{text:'请核对预填的实际验收日，确认保存后重算相关预计期限。',actions:[action]}};
 if(name==='read_contract_follow_up')return{contractId:'fixture-contract',title:'表单联动验收合同',number:'QA',canEditPlans:true,nodes:[{...node,canEditActual:!q.denied},{id:'warranty',label:'质保金',kind:'PAYMENT',state:'DATE_NEEDED',canEditActual:true,dueRule:'验收后一年'}]};
 if(name==='save_follow_up_date'){if(q.saveError)throw{status:403,message:'当前没有修改资格'};return{contractId:'fixture-contract',nodes:[{...node,actualOn:args.date}]}};
 throw Error('未预期IPC '+name)
}};
const Fixture={setup(){return()=>h('main',{class:'admin-theme',style:'max-width:800px;margin:24px auto;padding:12px'},[h('h1','合同对话'),h(Chat,{contractId:'fixture-contract',onChanged:plan=>window.__qa.changes.push(plan)})])}};
const router=createRouter({history:createMemoryHistory(),routes:[{path:'/',component:Fixture}]});createApp({render:()=>h(RouterView)}).use(router).mount('#test');`
const server = await createServer({ root: process.cwd(), cacheDir: join(tmpdir(), 'mailuo-contract-chat-qa'), server: { host: '127.0.0.1', port: 58435, strictPort: true, hmr: false }, plugins: [{ name: 'chat-form-fixture', resolveId: id => id === 'virtual:chat-form' ? id : null, load: id => id === 'virtual:chat-form' ? source : null, configureServer: s => { s.middlewares.use('/__chat_form', (_req, res) => { res.setHeader('Content-Type', 'text/html'); res.end('<html><body><div id="test"></div><script type="module" src="/@id/virtual:chat-form"></script></body></html>') }) } }] })
const report = { physicalDevice: false, productionWrites: false, checks: [], errors: [] }
let browser
try {
  await server.listen(); browser = await chromium.launch({ headless: true, executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe', args: ['--mute-audio'] })
  const page = await browser.newPage({ viewport: { width: 1200, height: 900 } }); page.on('pageerror', e => report.errors.push(e.message))
  const pass = text => { report.checks.push(text); console.log('通过：' + text) }
  const saves = () => page.evaluate(() => __qa.calls.filter(c => c.name === 'save_follow_up_date'))
  const reset = async () => { await page.goto('http://127.0.0.1:58435/__chat_form'); await page.getByRole('article', { name: '脉络助手' }).waitFor() }
  await reset()
  assert.equal(await page.getByRole('article', { name: '你', exact: true }).count(), 1)
  assert.equal(await page.getByText('你', { exact: true }).isVisible(), true)
  assert.equal(await page.getByText('脉络助手', { exact: true }).isVisible(), true)
  const userBox = await page.locator('.agent-message-user .contract-message-text').boundingBox(), botBox = await page.locator('.agent-message-assistant .contract-message-text').boundingBox()
  assert.ok(userBox.x > botBox.x + 100); assert.equal(await page.locator('.agent-message-assistant strong').innerText(), '实际验收日期')
  await page.screenshot({ path: fileURLToPath(new URL('../合同对话-角色区分.png', import.meta.url)) }); pass('用户右侧气泡与“你”标签、助手图标与名称明确区分，Markdown正常')
  await page.getByRole('button', { name: '修改履约记录', exact: true }).click()
  await page.getByRole('dialog', { name: '核对并修改履约记录' }).waitFor(); assert.deepEqual(await saves(), [])
  await page.getByRole('button', { name: 'Close this dialog' }).click(); assert.deepEqual(await saves(), []); pass('手动入口可打开表单，打开和关闭均不保存')
  await page.getByRole('textbox', { name: '合同消息', exact: true }).fill('因为疫情，二零二二年的十月八号才验收，请更新。')
  await page.getByRole('button', { name: '发送', exact: true }).click()
  await page.getByRole('dialog', { name: '核对并修改履约记录' }).waitFor(); await page.getByText('对话建议：').waitFor()
  assert.equal(await page.locator('.contract-actual-fields .el-date-editor input').inputValue(), '2022-10-08')
  assert.match(await page.getByRole('textbox', { name: '实际日期依据' }).inputValue(), /疫情/); assert.deepEqual(await saves(), [])
  await page.waitForTimeout(500); await page.screenshot({ path: fileURLToPath(new URL('../合同对话-预填修改表单.png', import.meta.url)) }); pass('明确更新请求在回复后自动打开表单，预填原话日期和依据，尚未保存')
  await page.getByRole('button', { name: '取消', exact: true }).click(); assert.deepEqual(await saves(), [])
  await page.getByRole('button', { name: '核对并修改 · 验收', exact: true }).click(); await page.getByRole('button', { name: '确认并重算' }).waitFor()
  await page.evaluate(() => __qa.saveError = true); await page.getByRole('button', { name: '确认并重算' }).click(); await page.getByText('当前没有修改资格', { exact: true }).waitFor()
  assert.equal(await page.evaluate(() => __qa.changes.length), 0); pass('确认时的后端权限失败保留表单，不假报成功')
  await page.evaluate(() => __qa.saveError = false); await page.getByRole('button', { name: '确认并重算' }).click()
  await page.getByText('履约记录已保存，相关预计期限已重新计算。', { exact: true }).waitFor()
  assert.equal((await saves()).length, 2); assert.deepEqual((await saves())[1].args, { id: 'fixture-contract', nodeId: 'acceptance', planned: false, date: '2022-10-08', evidence: '因为疫情，二零二二年的十月八号才验收，请更新。' })
  assert.equal(await page.evaluate(() => __qa.changes.length), 1); pass('只有确认按钮调用既有实际日期接口，携带正确节点和依据并刷新父视图')
  await page.evaluate(() => __qa.denied = true); await page.getByRole('button', { name: '核对并修改 · 验收', exact: true }).click()
  await page.getByText('这项记录当前不可修改，请核对履约状态或重新选择。', { exact: true }).waitFor(); assert.equal(await page.locator('.contract-actual-fields .el-date-editor input').count(), 0); assert.equal((await saves()).length, 2)
  pass('历史建议重新读取当前权限，已撤销资格的节点不能继续预填保存')
  await page.getByRole('button', { name: 'Close this dialog' }).click(); await page.setViewportSize({ width: 390, height: 800 })
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false)
  await page.screenshot({ path: fileURLToPath(new URL('../合同对话-窄屏.png', import.meta.url)) }); pass('390像素窗口角色与表单入口不横向溢出')
  assert.deepEqual(report.errors, []); report.passed = true
} catch (error) { report.error = error.stack; throw error }
finally { await browser?.close(); await server.close(); await writeFile(new URL('../contract-chat-form-results.json', import.meta.url), JSON.stringify(report, null, 2)) }
