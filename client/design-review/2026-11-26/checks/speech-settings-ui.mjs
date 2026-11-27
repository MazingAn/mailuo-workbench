// 实际管理员Vue页面；配置写入为受控IPC，不修改公司正式音色。
import assert from 'node:assert/strict'
import { createServer } from 'vite'
import { createRequire } from 'node:module'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'
import { writeFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
const { chromium } = createRequire(import.meta.url)(join(homedir(), '.cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright'))
const source = `import{createApp,h}from'vue';import{createRouter,createMemoryHistory,RouterView}from'vue-router';import Page from'/src/ui/SpeechConfigurationPage.vue';import'/src/ui/theme.css';import'/src/ui/admin-theme.css';
const current={id:'qwen3-vivian-workplace-v1',speaker:'vivian',label:'Vivian · 明亮女声',version:1,instruction:'固定风格'};
window.__qa={calls:[],current,fail:0};window.__TAURI_INTERNALS__={invoke:async(name,args)=>{__qa.calls.push({name,args});if(name!=='speech_voice_configuration')throw Error(name);if(args.operation==='settings')return{current:__qa.current,options:[{id:'vivian',label:'Vivian · 明亮女声',description:'清晰明亮'},{id:'uncle_fu',label:'Uncle Fu · 稳重男声',description:'低沉稳重'}]};if(args.operation==='save'){if(__qa.fail)throw{status:__qa.fail,message:__qa.fail===403?'当前没有语音配置权限':'音色配置已被其他管理员修改，请刷新后重试'};assertValid(args.input);return __qa.current={...current,id:'qwen3-uncle_fu-workplace-v2',speaker:'uncle_fu',label:'Uncle Fu · 稳重男声',version:2}}throw Error(args.operation)}};
function assertValid(input){if(input.speaker!=='uncle_fu'||input.version!==1)throw Error('保存参数错误')};const router=createRouter({history:createMemoryHistory(),routes:[{path:'/',component:Page},{path:'/models',name:'model-configuration',component:{render:()=>h('p','模型配置')}}]});createApp({render:()=>h(RouterView)}).use(router).mount('#test');`
const server = await createServer({ root: process.cwd(), cacheDir: join(tmpdir(), 'mailuo-speech-settings-qa'), server: { host: '127.0.0.1', port: 58438, strictPort: true, hmr: false }, plugins: [{ name: 'speech-settings-fixture', resolveId: id => id === 'virtual:speech-settings' ? id : null, load: id => id === 'virtual:speech-settings' ? source : null, configureServer(s) { s.middlewares.use('/__settings', (_req, res) => { res.setHeader('Content-Type', 'text/html;charset=utf-8'); res.end('<html><body><div id="test"></div><script type="module" src="/@id/virtual:speech-settings"></script></body></html>') }) } }] })
const report = { productionSettingWrites: false, checks: [], errors: [] }; let browser
try {
  await server.listen(); browser = await chromium.launch({ headless: true, executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe' })
  const page = await browser.newPage({ viewport: { width: 1100, height: 850 } }); page.on('pageerror', error => report.errors.push(error.message))
  const pass = text => { report.checks.push(text); console.log(text) }
  await page.goto('http://127.0.0.1:58438/__settings'); await page.locator('.speech-current strong').waitFor()
  assert.equal(await page.locator('.speech-current strong').innerText(), 'Vivian · 明亮女声'); assert.equal(await page.getByRole('button', { name: '保存统一音色' }).isDisabled(), true); pass('显示公司当前音色和版本，没有改动时不能重复保存')
  await page.locator('.speech-settings .el-select').click(); await page.getByRole('option', { name: 'Uncle Fu · 稳重男声' }).click(); assert.equal(await page.locator('.speech-current strong').innerText(), 'Vivian · 明亮女声'); pass('选择未保存的音色不会提前生效')
  for (const status of [403,409]) { await page.evaluate(status => __qa.fail = status, status); await page.getByRole('button', { name: '保存统一音色' }).click(); await page.getByRole('alert').waitFor(); assert.equal(await page.locator('.speech-current strong').innerText(), 'Vivian · 明亮女声') }pass('权限失败和版本冲突保留原配置，不假报已保存')
  await page.evaluate(() => __qa.fail = 0); await page.getByRole('button', { name: '保存统一音色' }).click(); await page.getByText('公司统一音色已保存，下次朗读生效。', { exact: true }).waitFor(); assert.equal(await page.locator('.speech-current strong').innerText(), 'Uncle Fu · 稳重男声'); assert.match(await page.locator('.speech-current small').innerText(), /2/); pass('确认保存携带当前版本，成功后更新全公司声线状态')
  await page.screenshot({ path: fileURLToPath(new URL('../统一音色-管理员配置.png', import.meta.url)) }); await page.setViewportSize({ width: 390, height: 800 }); assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false); await page.screenshot({ path: fileURLToPath(new URL('../统一音色-管理员配置窄屏.png', import.meta.url)) }); pass('管理员配置在桌面和390像素宽度下无横向溢出')
  assert.deepEqual(report.errors, []); report.passed = true
} catch (error) { report.error = error.stack; throw error }
finally { await browser?.close(); await server.close(); await writeFile(new URL('../speech-settings-ui-results.json', import.meta.url), JSON.stringify(report, null, 2)) }
