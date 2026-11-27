import {test} from 'node:test'
import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'
import vm from 'node:vm'
const source=await readFile('public/speech-playback.worklet.js','utf8')
function player(rate=48000){
  const events=[];let Processor
  class Base{port={postMessage:event=>events.push(event)}}
  vm.runInNewContext(source,{AudioWorkletProcessor:Base,sampleRate:rate,registerProcessor:(_name,value)=>{Processor=value}})
  const p=new Processor();return {p,events,send:data=>p.port.onmessage({data}),step:()=>{const out=new Float32Array(128);p.process([],[[out]]);return out}}
}
test('continuous PCM resamples across packet boundaries without lost or duplicated samples',()=>{
  const {p,events,send,step}=player();send({type:'append',rate:24000,samples:new Float32Array(16000).fill(.2)});send({type:'append',rate:24000,samples:new Float32Array(8000).fill(.4)});send({type:'done'})
  for(let n=0;n<380;n++)step()
  assert.equal(p.played,24000);assert.equal(p.available,0);assert.equal(p.underruns,0);assert.equal(events.filter(e=>e.state==='finished').length,1);assert.equal(events.at(-1).state,'finished')
})
test('pause holds exact position while producer continues buffering; resume drains same stream',()=>{
  const {p,send,step}=player();send({type:'append',rate:24000,samples:new Float32Array(16000).fill(.2)});for(let n=0;n<30;n++)step();send({type:'pause'});const position=p.played
  send({type:'append',rate:24000,samples:new Float32Array(8000).fill(.4)});send({type:'done'});for(let n=0;n<30;n++)assert.ok(step().every(v=>v===0));assert.equal(p.played,position)
  send({type:'resume'});for(let n=0;n<400;n++)step();assert.equal(p.played,24000);assert.equal(p.underruns,0)
})
test('network underflow buffers and resumes automatically; end only after producer done',()=>{
  const {p,events,send,step}=player();send({type:'append',rate:24000,samples:new Float32Array(15000).fill(.2)});for(let n=0;n<240;n++)step();assert.equal(p.underruns,1);assert.ok(!events.some(e=>e.state==='finished'))
  send({type:'append',rate:24000,samples:new Float32Array(2000).fill(.3)});assert.ok(step().every(v=>v===0));send({type:'done'});for(let n=0;n<40;n++)step();assert.equal(p.played,17000);assert.equal(events.at(-1).state,'finished')
})
