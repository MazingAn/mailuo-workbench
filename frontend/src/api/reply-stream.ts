import { Channel,type InvokeArgs } from '@tauri-apps/api/core'
import { command } from './workstation'
export interface ReplyEvent { sequence:number;kind:'status'|'delta'|'reset'|'done';phase:'preparing'|'thinking'|'tools'|'replying'|'complete';text:string }
export async function replyCommand<T>(name:string,args:InvokeArgs,progress?: (event:ReplyEvent)=>void):Promise<T>{
  let finished!:()=>void
  let progressError:unknown
  const completed=new Promise<void>(resolve=>{finished=resolve}),channel=new Channel<ReplyEvent>()
  channel.onmessage=event=>{if(!progressError)try{progress?.(event)}catch(failure){progressError=failure}if(event.kind==='done')finished()}
  const result=await command<T>(name,{...args,progress:channel})
  let timer:ReturnType<typeof setTimeout>|undefined
  try{await Promise.race([completed,new Promise<never>((_,reject)=>{timer=setTimeout(()=>reject(new Error('对话末尾数据未完整传输')),10_000)})]);if(progressError)throw progressError;return result}
  finally{if(timer)clearTimeout(timer)}
}
