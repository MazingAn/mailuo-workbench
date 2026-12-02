import type { GeneralTurn } from '../api/general-conversations'

// Older turns persisted the model's words but have no link to a confirmed business write.
export function unverifiedBusinessClaim(turn:GeneralTurn){
  if(turn.actionDraft || !turn.modelId)return false
  const words=(turn.prompt+' '+turn.response).replace(/\*/g,'')
  if(!/访谈|联系人|阶段(?:办理)?(?:说明|备注|记录)|项目备注/.test(words))return false
  if(!/确认|保存|写入|新增|登记|记入|建档|追加|录入|办理|帮我记|办好/.test(turn.prompt))return false
  return /已(?:经|为您|实际|成功|全部)?(?:将.{0,50}?(?:写入|保存|登记)|写入|保存|登记|创建|建档|追加|录入|执行|办理|加入|添加|提交|更新)|(?:执行|操作|保存|办理)成功/.test(turn.response.replace(/\*/g,''))
}

// Spoken confirmations commonly move the recipient or expand “发给” to “发送”.
function matchesTask(action:string,title:string,due:string,customer:string,source:string){
  const match=action.match(/^(?:(\d{4})年)?(\d{1,2})月(\d{1,2})[日号]\s*(\d{1,2})[时点](?:(\d{1,2})分)?(?:之?前|以前)?(.+)$/u)
  if(!match)return false
  const local=new Date(Date.parse(due)+8*60*60*1000)
  if((match[1] && +match[1]!==local.getUTCFullYear()) || +match[2]!==local.getUTCMonth()+1 || +match[3]!==local.getUTCDate() ||
      +match[4]!==local.getUTCHours() || +(match[5]||0)!==local.getUTCMinutes())return false
  const proposed=match[6]
  if(title.trim()===proposed.trim())return true
  // Normalize only delivery of a document already in the approved title. A new recipient,
  // different action, or different object must be reviewed on the card.
  function documentToSend(phrase:string){
    if(!/发送|发给|发出|发放/u.test(phrase))return null
    return phrase.replaceAll(customer,'').replace(/发给|发送|发出|发放/gu,'').replace(/[我把将向给的]/gu,'').trim()
  }
  const expected=documentToSend(title),restated=documentToSend(proposed)
  if(!expected || !restated)return false
  if(expected===restated)return true
  if(!restated.endsWith(expected))return false
  const qualifier=restated.slice(0,-expected.length)
  // A more specific description (for example a type of quotation) must qualify this same
  // document in the user's own account. New instructions need a fresh review.
  return /^[\p{Script=Han}]{1,6}$/u.test(qualifier) &&
    source.includes(qualifier+expected.slice(0,Math.min(2,expected.length)))
}

// A short confirmation authorizes the visible form. A longer sentence may change a recipient,
// deadline or scope. Only accept a restatement whose individual fields still match that form.
export function confirmationIntent(text:string,turn?:GeneralTurn):'confirm'|'review'|undefined{
  const value=text.trim()
  if(!turn?.actionDraft || !/^(?:我(?:已|来)?|已|好的[，,。 ]*)?(?:确认|确定|同意|可以保存|请保存|保存这|按草稿保存)/u.test(value))return
  if(/不|别|仅|暂|只保存|只要|只办|部分|先保存|改[为成到]|换|取消|稍后|[?？]|是否/u.test(value))return 'review'
  const draft=turn.actionDraft
  if(draft.kind==='CONTRACT_PROJECT' || draft.kind==='OFFICE_REQUEST')return 'review'
  if(draft.kind==='PROJECT_NOTE' && /访谈|联系人|待办/.test(value))return 'review'
  if(draft.kind==='CRM_INTERVIEW' && /项目|阶段|备注/.test(value))return 'review'
  const stripped=value.replace(/[\s，,。.!！：:、“”「」]/gu,'')
  if(!(draft.kind==='CRM_INTERVIEW' && /访谈/.test(value) && !/三项|全部/.test(value)) && /^(?:(?:我|已|现在|请|这次|再次|全部|三项|上述|以上|内容|这条|这份|草稿|项目|阶段|办理|访谈|备注|并|给我|工作站|回执|核对|无误|确认|确定|同意|可以|保存|提交|执行|按草稿|一下))+$/u.test(stripped))return 'confirm'
  if(draft.kind!=='CRM_INTERVIEW')return 'review'
  const f=draft.fields
  // Match arguments within their own clause, so exchanging the two people does not pass.
  const clauses=value.split(/[，,。！!；;]/u).map(s=>s.trim()).filter(Boolean)
  let visit=false,contact=false,task=false
  for(const clause of clauses){
    if(/^(我?已?确认(?:上述|以上)?(?:内容|草稿|三项)?|请(?:用一句话)?(?:报告|告诉我|返回)(?:哪些)?(?:已实际写入|办理结果|工作站回执))$/u.test(clause))continue
    const visitClause=clause.replace(f.customerName,'【客户】')
    if(/^(?:请)?(?:将|把)?(?:这次|本次)?访谈(?:记录)?(?:保存|登记|写入)(?:到|在)【客户】(?:名下|档案中?)?$/u.test(visitClause)){visit=true;continue}
    const contactClause=clause.replace(f.companyName,'【单位】').replace(f.contactName,'【姓名】')
    if(/^(?:并|请|再)?(?:在|为)【单位】(?:名下)?(?:新增|登记|建立|添加)(?:新)?联系人【姓名】$/u.test(contactClause)){contact=true;continue}
    if(clause.includes('我的待办')){
      const action=clause.replace(/^(并|请|再|同时)*(把|将)?/u,'').replace(/(?:加入|添加到|加到|列入)我的待办(?:中)?$/u,'')
      if(!/(?:加入|添加到|加到|列入)我的待办(?:中)?$/u.test(clause))return 'review'
      if(action.includes(f.contactName) && !f.taskTitle.includes(f.contactName))return 'review'
      if(!matchesTask(action,f.taskTitle,f.dueAt,f.customerName,turn.prompt))return 'review'
      task=true;continue
    }
    return 'review'
  }
  return visit&&contact&&task?'confirm':'review'
}
