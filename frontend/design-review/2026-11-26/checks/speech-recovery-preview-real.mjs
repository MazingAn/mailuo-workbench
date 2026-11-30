// 真实公司Java/CUDA：独立预览不保存；只对已核验且空闲的本服务TTS做一次退出故障注入。
import assert from 'node:assert/strict'
import { readFile, writeFile } from 'node:fs/promises'
import { execFile } from 'node:child_process'
import { promisify } from 'node:util'
const run = promisify(execFile), base = 'http://127.0.0.1:8080/api/v1'
const config = await readFile('E:/mailuo-workbench/backend/src/main/resources/application.properties', 'utf8')
const property = name => config.split(/\r?\n/).find(line => line.startsWith(name + '='))?.slice(name.length + 1).trim()
let token
const auth = () => ({ Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' })
const call = async (path, body, method = body === undefined ? 'GET' : 'POST') => {
  const response = await fetch(base + path, { method, headers: auth(), signal: AbortSignal.timeout(240000), ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
  assert.equal(response.status, 200, `${path} HTTP ${response.status}`); return response.json()
}
const status = () => call('/speech', { operation: 'status' })
const report = { physicalSpeaker: false, realJava: true, realCuda: true, businessWrites: false, companyVoiceWrites: false, checks: [], previews: [] }
const pass = text => { report.checks.push(text); console.log(text) }
const active = new Set()
async function stream(path, body, expected, cancel = false, cancelOtherNamespace = false) {
  const started = performance.now(), frames = [], id = body.requestId; active.add(id)
  const response = await fetch(base + path, { method: 'POST', headers: { ...auth(), Accept: 'application/x-ndjson' }, signal: AbortSignal.timeout(240000), body: JSON.stringify(body) })
  assert.equal(response.status, 200, path + ' HTTP ' + response.status)
  let pending = '', firstMs, completion, cancelling, firstLine; const decoder = new TextDecoder()
  for await (const chunk of response.body) {
    pending += decoder.decode(chunk, { stream: true }); let index
    while ((index = pending.indexOf('\n')) >= 0) {
      const frame = JSON.parse(pending.slice(0, index)); pending = pending.slice(index + 1)
      firstLine ??= {type:typeof frame,keys:typeof frame==='object'?Object.keys(frame):[],prefix:typeof frame==='string'?frame.slice(0,70):undefined}
      if (frame.pcm) {
        firstMs ??= Math.round(performance.now() - started); assert.equal(frame.voiceProfile, expected); assert.equal(frame.sequence, frames.length); frames.push(frame)
        if (frames.length === 1 && (cancel || cancelOtherNamespace)) cancelling = call('/admin/speech/preview/cancel', { requestId: id })
      }
      if (frame.done) completion = frame
    }
  }
  const cancelled = await cancelling; active.delete(id)
  assert.ok(completion && !completion.error, JSON.stringify({completion,frames:frames.length,contentType:response.headers.get('content-type'),firstLine,pendingTail:pending.slice(-260)}))
  if (cancel) assert.equal(completion.cancelled, true)
  else {
    assert.equal(completion.cancelled, undefined); assert.equal(completion.voiceProfile, expected); assert.equal(completion.textComplete, true); assert.equal(completion.generationSessions, 1)
    const samples = frames.reduce((sum, frame) => sum + Buffer.from(frame.pcm, 'base64').length / 2, 0); assert.equal(completion.samples, samples)
  }
  if (cancelOtherNamespace) assert.equal(cancelled.cancelled, false)
  return { firstPcmMs: firstMs, totalMs: Math.round(performance.now() - started), frames: frames.length, completion }
}
try {
  const login = await fetch(base + '/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: property('mailuo.admin.username'), password: property('mailuo.admin.password') }) })
  assert.equal(login.status, 200); token = (await login.json()).accessToken
  report.before = await call('/speech/voice'); const settings = await call('/admin/speech/voice'); assert.ok(settings.previewText)
  const until = Date.now() + 240000
  while ((await status()).synthesis.state !== 'ready') { assert.ok(Date.now() < until, '启动预热未完成'); await new Promise(resolve => setTimeout(resolve, 500)) }
  pass('启动预热已在后台完成，未从测试调用warmup-tts')
  for (const speaker of ['serena', 'uncle_fu']) {
    const result = await stream('/admin/speech/preview', { speaker, requestId: crypto.randomUUID() }, `qwen3-${speaker}-preview-v1`)
    report.previews.push({ speaker, ...result }); assert.deepEqual(await call('/speech/voice'), report.before)
    pass(`未保存试听${speaker}完成，首PCM ${result.firstPcmMs}ms，公司音色及版本保持不变`)
  }
  const rejected = await fetch(base + '/admin/speech/preview', { method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/x-ndjson' }, body: JSON.stringify({ speaker: 'serena', requestId: crypto.randomUUID() }) }); assert.equal(rejected.status, 401)
  const invalid = await fetch(base + '/admin/speech/preview', { method: 'POST', headers: { ...auth(), Accept: 'application/x-ndjson' }, body: JSON.stringify({ speaker: 'invented', requestId: crypto.randomUUID() }) }); assert.equal(invalid.status, 400)
  pass('未登录及无效音色的预览被后端拒绝')
  report.normal = await stream('/speech/stream', { operation: 'synthesize-stream', text: settings.previewText, requestId: crypto.randomUUID(), voice: { id: 'forged', speaker: 'serena', version: 99 } }, report.before.id, false, true)
  pass('普通朗读仍使用公司音色；预览取消不能取消同编号的普通朗读')
  report.cancel = await stream('/admin/speech/preview', { speaker: 'serena', requestId: crypto.randomUUID() }, 'qwen3-serena-preview-v1', true)
  const afterCancel = await status(); assert.equal(afterCancel.synthesis.state, 'ready'); assert.equal(afterCancel.synthesis.queued, 0)
  pass('真实预览首帧后取消，队列释放且常驻引擎保留')
  const beforeKill = await status(), worker = report.normal.completion.workerPid
  assert.equal(beforeKill.synthesis.state, 'ready'); assert.equal(beforeKill.synthesis.queued, 0); assert.ok(Number.isSafeInteger(worker) && worker > 1)
  const process = await run('wsl.exe', ['--cd', '/', '-e', 'ps', '-p', String(worker), '-o', 'args='])
  assert.ok(process.stdout.includes('/tts-venv/bin/python') && process.stdout.includes('qwen_worker.py'), '只允许本服务已核验的TTS进程故障注入')
  await run('wsl.exe', ['--cd', '/', '-e', 'kill', '-TERM', String(worker)])
  const recoveryStart = performance.now(), phases = []; let recovered
  while (performance.now() - recoveryStart < 240000) {
    const current = await status(), synth = current.synthesis
    if (phases.at(-1)?.state !== synth.state) { const item = { state: synth.state, atMs: Math.round(performance.now() - recoveryStart), processId: synth.processId }; phases.push(item); console.log('自动恢复状态：' + JSON.stringify(item)) }
    if (synth.state === 'ready' && synth.processId !== beforeKill.synthesis.processId) { recovered = current; break }
    await new Promise(resolve => setTimeout(resolve, 500))
  }
  assert.ok(recovered, '真实TTS退出后自动恢复未完成'); assert.equal(recovered.recognition.processId, beforeKill.recognition.processId); assert.equal(recovered.synthesis.queued, 0)
  report.recovery = { elapsedMs: Math.round(performance.now() - recoveryStart), phases, before: beforeKill, after: recovered }
  pass('真实TTS进程退出后，无人工预热或服务重启即自动恢复，ASR进程保持不变')
  report.afterRecovery = await stream('/admin/speech/preview', { speaker: 'uncle_fu', requestId: crypto.randomUUID() }, 'qwen3-uncle_fu-preview-v1')
  assert.notEqual(report.afterRecovery.completion.workerPid, worker); assert.deepEqual(await call('/speech/voice'), report.before)
  pass('自动恢复后真实试听完整成功，公司配置仍未改变')
  report.passed = true
} catch (error) { report.error = error.stack; throw error }
finally {
  if (token) { for (const requestId of active) await call('/admin/speech/preview/cancel', { requestId }).catch(() => {}); await fetch(base + '/auth/logout', { method: 'POST', headers: auth() }).catch(() => {}) }
  await writeFile(new URL('../speech-recovery-preview-real-results.json', import.meta.url), JSON.stringify(report, null, 2))
}
