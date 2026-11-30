'use strict'

const assert = require('node:assert/strict')
const http = require('node:http')
const net = require('node:net')
const { spawn } = require('node:child_process')
const { once } = require('node:events')
const { setTimeout: delay } = require('node:timers/promises')

async function withLocalModel(run, modelCalls) {
  const probe = net.createServer().listen(0, '127.0.0.1')
  await once(probe, 'listening')
  const port = probe.address().port
  await new Promise(resolve => probe.close(resolve))
  const binary = process.env.MAILUO_QA_LLAMA || 'E:/AI/tools/llama.cpp/b12311-win-cuda-12.4-x64/bin/llama-server.exe'
  const gguf = process.env.MAILUO_QA_GGUF || 'E:/AI/models/Qwen3-4B-Instruct-2507/GGUF/Qwen3-4B-Instruct-2507-Q4_K_M.gguf'
  const upstream = 'http://127.0.0.1:' + port
  const worker = spawn(binary, ['-m', gguf, '--host', '127.0.0.1', '--port', String(port), '--ctx-size', '16384',
    '--threads', '8', '--n-gpu-layers', '0', '--parallel', '1', '--no-webui', '--alias', 'qa-contract'],
    { windowsHide: true, stdio: 'ignore' })
  await once(worker, 'spawn')
  const ended = once(worker, 'exit')
  const proxy = http.createServer(async (req, res) => {
    const start = Date.now()
    const row = { path: req.url, started: new Date(start).toISOString() }
    modelCalls.push(row)
    try {
      const chunks = []
      for await (const chunk of req) chunks.push(chunk)
      const payload = Buffer.concat(chunks)
      if (payload.length) {
        const input = JSON.parse(payload)
        row.model = input.model
        row.messageCount = input.messages?.length
        row.toolCount = input.tools?.length || 0
      }
      const answer = await fetch(upstream + req.url, { method: req.method, headers: { 'Content-Type': 'application/json' },
        ...(payload.length ? { body: payload } : {}) })
      row.status = answer.status
      res.writeHead(answer.status, { 'content-type': answer.headers.get('content-type') || 'application/json' })
      const body = []
      let byteCount = 0
      for await (const chunk of answer.body) {
        res.write(chunk)
        byteCount += chunk.length
        if (byteCount <= 128 * 1024) body.push(Buffer.from(chunk))
      }
      res.end()
      if (byteCount <= 128 * 1024) {
        const raw = Buffer.concat(body).toString('utf8')
        try {
          if (raw.trimStart().startsWith('{')) row.text = JSON.parse(raw).choices?.[0]?.message?.content
          else row.text = raw.split('\n').filter(line => line.startsWith('data: {'))
            .map(line => JSON.parse(line.slice(6)).choices?.[0]?.delta?.content || '').join('')
        } catch { row.capture = '响应已透传，未提取到正文' }
      }
    } catch (error) {
      row.error = error.message
      if (!res.headersSent) res.writeHead(502)
      res.end()
    } finally { row.elapsedMs = Date.now() - start }
  })
  try {
    let ready = false
    for (let i = 0; i < 150 && worker.exitCode === null; i++) {
      try { ready = (await fetch(upstream + '/health', { signal: AbortSignal.timeout(800) })).ok } catch {}
      if (ready) break
      await delay(300)
    }
    assert.ok(ready, '隔离 CPU 模型未就绪')
    proxy.listen(0, '127.0.0.1')
    await once(proxy, 'listening')
    await run('http://127.0.0.1:' + proxy.address().port + '/v1', gguf)
  } finally {
    if (proxy.listening) { proxy.closeAllConnections(); proxy.close() }
    if (worker.exitCode === null && !worker.signalCode) worker.kill()
    await ended
  }
}

module.exports = { withLocalModel }
