// 同一正式Java/驻留千问引擎；仅技术语音请求，不写合同或项目。
import assert from 'node:assert/strict'
import { readFile, writeFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
const config = await readFile('E:/mailuo-workbench/backend/src/main/resources/application.properties', 'utf8')
const property = name => config.split(/\r?\n/).find(line => line.startsWith(name + '='))?.slice(name.length + 1).trim()
const base = 'http://127.0.0.1:8080/api/v1'
let token
const headers = () => ({ 'Content-Type': 'application/json', Authorization: 'Bearer ' + token })
const call = async (path, body, method = 'POST') => {
  const response = await fetch(base + path, { method, headers: headers(), signal: AbortSignal.timeout(180000), ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
  assert.equal(response.status, 200, path + ' HTTP ' + response.status)
  return response.json()
}
const report = { physicalSpeaker: false, actualJava: true, businessWrites: 0, entries: [] }
function wav(pcm, rate) {
  const header = Buffer.alloc(44); header.write('RIFF'); header.writeUInt32LE(36 + pcm.length, 4); header.write('WAVEfmt ', 8); header.writeUInt32LE(16, 16); header.writeUInt16LE(1, 20); header.writeUInt16LE(1, 22); header.writeUInt32LE(rate, 24); header.writeUInt32LE(rate * 2, 28); header.writeUInt16LE(2, 32); header.writeUInt16LE(16, 34); header.write('data', 36); header.writeUInt32LE(pcm.length, 40)
  return Buffer.concat([header, pcm])
}
try {
  const login = await fetch(base + '/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: property('mailuo.admin.username'), password: property('mailuo.admin.password') }) })
  assert.equal(login.status, 200); token = (await login.json()).accessToken; console.log('已认证，读取真实公司音色')
  const voice = await call('/speech/voice', undefined, 'GET'); report.voice = voice
  const settings = await call('/admin/speech/voice', undefined, 'GET'); assert.deepEqual(settings.current, voice); assert.ok(settings.options.some(option => option.id === voice.speaker))
  const unauthorized = await fetch(base + '/admin/speech/voice', { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ speaker: 'serena', version: voice.version }) }); assert.equal(unauthorized.status, 401)
  console.log('配置接口及未登录写入拒绝检查通过'); const until = Date.now() + 180000
  while ((await call('/speech', { operation: 'status' })).synthesis.state === 'warming') { assert.ok(Date.now() < until, '等待预热超时'); await new Promise(resolve => setTimeout(resolve, 500)) }
  for (const [entry, text] of [['普通', '普通对话语音验收。今天的工作安排已经确认，请保持清晰自然的表达。'], ['合同', '合同对话语音验收。验收日期需要经办人核对，相关计划按照合同条款计算。'], ['项目', '项目对话语音验收。请核对项目进度和下一步安排，及时跟进待办事项。']]) {
    console.log('开始真实'+entry+'朗读')
    const id = crypto.randomUUID(), start = performance.now(), frames = [], data = []
    const response = await fetch(base + '/speech/stream', { method: 'POST', headers: { ...headers(), Accept: 'application/x-ndjson' }, signal: AbortSignal.timeout(180000), body: JSON.stringify({ operation: 'synthesize-live', text, requestId: id, voice: { id: 'forged', speaker: voice.speaker === 'serena' ? 'vivian' : 'serena', label: '伪造覆盖', version: 999, instruction: '任意变声' } }) })
    assert.equal(response.status, 200); let pending = '', completion, finalizing, firstAudioMs
    for await (const chunk of response.body) {
      pending += Buffer.from(chunk).toString('utf8'); let end
      while ((end = pending.indexOf('\n')) >= 0) {
        const frame = JSON.parse(pending.slice(0, end)); pending = pending.slice(end + 1)
        if (frame.ready) { assert.equal(frame.voiceProfile, voice.id); finalizing = call('/speech', { operation: 'finish-speech', text, requestId: id }) }
        if (frame.pcm) { firstAudioMs ??= Math.round(performance.now() - start); assert.equal(frame.voiceProfile, voice.id); assert.equal(frame.sequence, frames.length); frames.push(frame); data.push(Buffer.from(frame.pcm, 'base64')) }
        if (frame.done) completion = frame
      }
    }
    await finalizing; assert.ok(completion && !completion.error && !completion.cancelled, JSON.stringify(completion)); assert.equal(completion.generationSessions, 1); assert.equal(completion.textComplete, true); assert.equal(completion.voiceProfile, voice.id); assert.equal(completion.textCharacters, [...text].length)
    const audio = wav(Buffer.concat(data), frames[0].sampleRate), output = new URL('../统一音色-' + entry + '.wav', import.meta.url)
    await writeFile(output, audio)
    const recognized = await call('/speech', { operation: 'recognize', audio: audio.toString('base64') })
    assert.ok(recognized.text.includes(entry)); assert.ok(recognized.text.includes(entry === '普通' ? '已经确认' : entry === '合同' ? '合同条款' : '待办事项'))
    const result = { entry, text, voiceProfile: completion.voiceProfile, firstAudioMs, audioMs: completion.audioMs, frames: frames.length, recognized: recognized.text, wav: fileURLToPath(output) }
    report.entries.push(result); console.log(JSON.stringify(result))
  }
  assert.equal(new Set(report.entries.map(entry => entry.voiceProfile)).size, 1)
  report.passed = true
} catch (error) { report.error = error.stack; throw error }
finally {
  if (token) await fetch(base + '/auth/logout', { method: 'POST', headers: headers() }).catch(() => {})
  await writeFile(new URL('../speech-company-voice-real-results.json', import.meta.url), JSON.stringify(report, null, 2))
}
