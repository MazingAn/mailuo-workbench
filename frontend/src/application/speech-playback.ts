/** 应用内只允许一条朗读；新朗读先等旧任务实际停止。 */
let current: (()=>Promise<void>)|undefined
let pauseCurrent:(()=>void)|undefined
let transition=Promise.resolve()
export async function stopSpeechPlayback(){const previous=current;current=undefined;pauseCurrent=undefined;await previous?.()}
export function pauseSpeechPlayback(){pauseCurrent?.()}
export async function claimSpeechPlayback(stop:()=>Promise<void>,pause?:()=>void){
  const next=transition.then(async()=>{const previous=current,previousPause=pauseCurrent;current=stop;pauseCurrent=pause;try{if(previous&&previous!==stop)await previous()}catch(failure){if(current===stop){current=previous;pauseCurrent=previousPause}throw failure}})
  transition=next.catch(()=>{})
  await next
  return ()=>{if(current===stop){current=undefined;pauseCurrent=undefined}}
}

export function speechChunks(text:string){
  const plain=text.replace(/```[\s\S]*?```/g,'').replace(/!\[([^\]]*)\]\([^)]*\)/g,'$1').replace(/\[([^\]]+)\]\([^)]*\)/g,'$1').replace(/[#*_>]/g,'').trim()
  const chars=Array.from(plain).slice(0,5000),parts:string[]=[]
  while(chars.length){
    const max=400
    let length=Math.min(max,chars.length)
    for(let i=length-1;i>=Math.min(8,length-1);i--)if(/[。！？；，,\n]/.test(chars[i]!)){length=i+1;break}
    const part=chars.splice(0,length).join('').trim();if(part)parts.push(part)
  }
  return parts
}
