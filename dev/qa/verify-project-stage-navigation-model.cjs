'use strict'
const assert=require('node:assert/strict')
const http=require('node:http')
const net=require('node:net')
const {spawn}=require('node:child_process')
const {once}=require('node:events')
const {setTimeout:delay}=require('node:timers/promises')

async function withStageModel(run,calls){
  const reservation=net.createServer().listen(0,'127.0.0.1')
  await once(reservation,'listening')
  const port=reservation.address().port
  await new Promise(resolve=>reservation.close(resolve))
  const binary=process.env.MAILUO_QA_LLAMA || 'E:/AI/tools/llama.cpp/b12311-win-cuda-12.4-x64/bin/llama-server.exe'
  const model=process.env.MAILUO_QA_GGUF || 'E:/AI/models/Qwen3-4B-Instruct-2507/GGUF/Qwen3-4B-Instruct-2507-Q4_K_M.gguf'
  const upstream='http://127.0.0.1:'+port
  const worker=spawn(binary,['-m',model,'--host','127.0.0.1','--port',String(port),'--ctx-size','8192',
    '--threads','8','--n-gpu-layers','24','--seed','17','--temp','0','--parallel','1','--no-webui','--alias','qa-contract'],
    {windowsHide:true,stdio:['ignore','pipe','pipe']})
  let diagnostics=''
  for(const stream of [worker.stdout,worker.stderr])stream.on('data',chunk=>{diagnostics=(diagnostics+chunk).slice(-96000)})
  await once(worker,'spawn')
  const exit=once(worker,'exit')
  const proxy=http.createServer(async(req,res)=>{
    const row={path:req.url},start=Date.now()
    calls.push(row)
    try{
      const chunks=[]
      for await(const chunk of req)chunks.push(chunk)
      const body=Buffer.concat(chunks),payload=JSON.parse(body)
      for(const message of payload.messages){
        if(typeof message.content!=='string')continue
        for(const line of message.content.split('\n')){
          if(!line.startsWith('{'))continue
          let facts
          try{facts=JSON.parse(line)}catch{continue}
          if(facts.selectedSourceKeys?.length && Array.isArray(facts.sources))
            row.selectedSources=facts.sources.filter(doc=>facts.selectedSourceKeys.includes(doc.key)).map(({id,version,excerpt})=>({id,version,excerpt}))
        }
      }
      row.messageCount=payload.messages.length;row.outputBudget=payload.max_tokens
      const result=await fetch(upstream+req.url,{method:req.method,headers:{'Content-Type':'application/json'},body})
      row.status=result.status
      res.writeHead(result.status,{'content-type':result.headers.get('content-type')||'application/json'})
      const reply=[]
      for await(const chunk of result.body){res.write(chunk);reply.push(Buffer.from(chunk))}
      res.end()
      try{const parsed=JSON.parse(Buffer.concat(reply));row.finishReason=parsed.choices[0].finish_reason;row.outputTokens=parsed.usage.completion_tokens}catch{}
    }catch(e){row.error=e.message;if(!res.headersSent)res.writeHead(502);res.end()}
    finally{row.elapsedMs=Date.now()-start}
  })
  try{
    let ready=false
    for(let i=0;i<120 && worker.exitCode===null;i++){
      try{ready=(await fetch(upstream+'/health',{signal:AbortSignal.timeout(1000)})).ok}catch{}
      if(ready)break
      await delay(300)
    }
    assert.ok(ready,'验收专用模型未启动')
    const offloaded=diagnostics.match(/offloaded \d+\/\d+ layers to GPU/i)?.[0]
    if(!offloaded) console.log(diagnostics.split(/\r?\n/).filter(s=>/cuda|offload|gpu/i.test(s)).slice(-14).join('\n'))
    if(offloaded)console.log(offloaded)
    proxy.listen(0,'127.0.0.1');await once(proxy,'listening')
    await run('http://127.0.0.1:'+proxy.address().port+'/v1')
  }finally{
    proxy.closeAllConnections();if(proxy.listening) await new Promise(resolve=>proxy.close(resolve))
    if(worker.exitCode===null&&!worker.signalCode)worker.kill()
    await exit
  }
}
module.exports={withStageModel}


