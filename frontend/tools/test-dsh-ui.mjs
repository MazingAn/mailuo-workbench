import assert from 'node:assert/strict'
import { existsSync } from 'node:fs'
import { test } from 'node:test'
import { chromium } from 'playwright-core'
import { build, preview } from 'vite'
import { mkdtemp, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const fixtures = `
import {createApp, h, ref} from 'vue'
import PendingQuestionPanel from '/src/agent/PendingQuestionPanel.vue'
import {createReplyProjection, projectTranscript} from '/src/application/dsh-transcript.mjs'
window.showQuestion = (sessionId, id, options) => {
  window.currentCard?.unmount()
  const element = document.getElementById('root')
  const question = {id, question: '请选择编号', options, multiSelect: false}
  const busy = ref(false)
  window.currentCard = createApp({setup: () => () => busy.value ? null : h(PendingQuestionPanel, {
    sessionId, question, submit: async (...args) => { window.submitted.push(args); busy.value = true },
  })})
  window.currentCard.mount(element)
}
window.submitted = []
window.verifyTranscript = () => {
  const stream = createReplyProjection()
  const output = [stream.delta('甲'), stream.delta('乙'), stream.complete('已保存的原文')]
  const row = {question: '第一问', answer: '真实金额 0 元'}
  const upstream = [
    ['turn/start', {turn: 8}], ['step/start', {turn: 8, step: 1}],
    ['user/message', {id: 'uuid:user', source: {kind: 'user'}, content: [{type: 'text', text: '已授权问题'}]}],
    ['assistant/message', {turn: 8, step: 1, message: {id: 'uuid:assistant', content: [{type: 'text', text: '已授权会话原文'}]}}],
    ['step/end', {turn: 8, step: 1}], ['turn/end', {turn: 8}]
  ].map(([type, data], i) => ({seq: i + 30, time: 1700000000000 + i, type, data, surfaceOp: type.endsWith('/message') ? 'append' : undefined}))
  const pairs = projectTranscript([row, {...row, upstream}], turn => turn.question, turn => turn.answer, turn => turn.upstream)
  return [output, pairs.map(({prompt, answer}) => [prompt, answer])]
}
`

test('DSH renders authorized session events, live text and its native single-choice card', async () => {
  const outDir = await mkdtemp(join(tmpdir(), 'mailuo-dsh-view-'))
  let browser, server
  try {
    await build({logLevel: 'error', build: {
      outDir, emptyOutDir: false, rollupOptions: {input: 'dsh-ui-fixture', output: {entryFileNames: 'fixture.js'}},
    }, plugins: [{name: 'dsh-ui-fixture',
      resolveId: id => id === 'dsh-ui-fixture' ? id : null,
      load: id => id === 'dsh-ui-fixture' ? fixtures : null,
    }]})
    await writeFile(join(outDir, 'index.html'), '<meta charset="utf-8"><link rel="icon" href="data:,"><div id="root"></div><script type="module" src="./fixture.js"></script>')
    server = await preview({logLevel: 'error', build: {outDir}, preview: {port: 0, strictPort: false, host: '127.0.0.1'}})
    const executablePath = [process.env.CHROMIUM_PATH, chromium.executablePath(),
      'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'].find(path => path && existsSync(path))
    assert.ok(executablePath, 'Set CHROMIUM_PATH to the installed Chromium executable')
    browser = await chromium.launch({executablePath, headless: true})
    const page = await browser.newPage()
    page.on('pageerror', error => console.error(error.message))
    page.on('console', message => { if (message.type() === 'error') console.error(message.text()) })
    await page.goto(server.resolvedUrls.local[0])
    await page.waitForFunction(() => typeof window.verifyTranscript === 'function')
    assert.deepEqual(await page.evaluate(() => window.verifyTranscript()), [
      ['甲', '甲乙', '已保存的原文'], [['第一问', '真实金额 0 元'], ['已授权问题', '已授权会话原文']],
    ])
    await page.evaluate(() => window.showQuestion('session-1', 'turn-A', [{label: '10', description: '示例甲'}]))
    const card = page.locator('[data-dsh-question="turn-A"]')
    await card.getByRole('radio', {name: '10', exact: true}).click({timeout: 10000}).catch(async error => {
      throw new Error('Question composer: ' + await page.locator('body').innerText(), {cause: error})
    })
    assert.equal(await card.getByRole('radio', {name: '10', exact: true}).getAttribute('aria-checked'), 'true')
    assert.deepEqual(await page.evaluate(() => window.submitted), [])
    await card.getByRole('button', {name: '提交', exact: true}).click()
    await page.waitForFunction(() => window.submitted.length === 1)
    assert.deepEqual(await page.evaluate(() => window.submitted), [['10', 'turn-A']])
    await page.evaluate(() => window.showQuestion('session-2', 'turn-B', [{label: '20', description: '示例乙'}]))
    await page.locator('[data-dsh-question="turn-B"]').waitFor()
    assert.equal(await page.getByRole('radio', {name: '10', exact: true}).count(), 0)
    assert.equal(await page.getByRole('radio', {name: '20', exact: true}).getAttribute('aria-checked'), 'false')
    await page.evaluate(() => window.showQuestion('project/stage', 'stage-history-id', []))
    const stage = page.locator('[data-dsh-question="stage-history-id"]')
    await stage.getByRole('textbox').fill('下一步需要核对交付日期')
    await stage.getByRole('button', {name: '提交', exact: true}).click()
    await page.waitForFunction(() => window.submitted.length === 2)
    assert.deepEqual(await page.evaluate(() => window.submitted[1]), ['下一步需要核对交付日期', undefined])
    assert.deepEqual(await page.evaluate(() => Object.keys(localStorage).filter(key => key.includes('user-questions'))), [])
  } finally {
    await browser?.close()
    await server?.close()
    await rm(outDir, {recursive: true, force: true})
  }
})
