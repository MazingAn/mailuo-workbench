
import { createApp, nextTick } from 'vue'
import App from '/src/ui/App.vue'
import { router } from '/src/router'
import { restoreSession, signIn } from '/src/application/session'
import '/src/ui/theme.css'
import '/src/ui/admin-theme.css'
const clause = (text, due, source, plannedOn = null) => ({text,due,source,plannedOn,actualOn:null,actualSource:null})
const content = {
  amount:'1925000',currency:'CNY',amountSource:'第5页',summary:'1. 设备管理：建立设备台账与维保计划。\n2. 维修协同：实现报修、派单和验收闭环。\n3. 完整交付：交付部署程序与操作手册。',technicalExcerpt:null,
  technicalSource:null,deliveryCycle:null,
  milestones:[clause('技术方案评审','合同签署15日内','第5页','2021-06-23'),
    clause('系统交付','合同签订后6个月内','第4页','2021-12-08'),{...clause('验收','交付后15个工作日内','第7页'),actualOn:null},
    clause('质保到期','验收合格后6年','第8页')],
  payments:[clause('预付款 · 30%','合同签订生效之日起15天内','第5页','2021-06-23'),
    clause('验收款 · 65%','验收合格后15天内','第5页'),clause('质保金 · 5%','验收合格满一年','第5页')]
}
const review = {
  number:'QA-001', noNumber:false, title:'虚拟演练与评估信息系统项目技术开发合同', partyA:'演示甲方', partyB:'演示乙方',
  ourSide:'B', confirmedFields:['title','partyA','partyB','number','signedOn','amount','ourSide'], content, lifecycle:{signedOn:'2021-06-08',status:'UNRECORDED',effectiveOn:null,note:null},
  signedSource:'第18页',fulfillment:null,evidence:[]
}
const manager={employeeId:'qa-admin',displayName:'管理员',permissions:['directory.manage','models.manage','contracts.manage'],globalPermissions:['directory.manage','permissions.manage']}
const employee={employeeId:'qa-employee',displayName:'普通员工',permissions:['directory.read'],globalPermissions:[]}
const team={id:'sales',displayName:'商务部',parentOrganizationId:null,responsibilities:'维护客户关系，负责合同登记和商务交付。',managerPersonId:null,managerDisplayName:null,managerAssigned:false,managerAvailable:null,actions:['organization.edit','position.create']}
const directory={people:Array.from({length:8},(_,i)=>({id:'ML-00'+(i+1),displayName:['王晨','陈思雨','刘浩','林悦','赵一鸣','周宁','许知远','沈佳'][i],username:['wangchen','chensiyu','liuhao','linyue','zhaoyiming','zhouning','xuzhiyuan','shenjia'][i],enabled:true,superAdmin:false,actions:['profile.read','profile.edit','account.manage','employee.offboard'],profile:{homeOrganizationId:'sales',gender:'UNSPECIFIED',employmentStatus:'ACTIVE',workPhone:null,workEmail:null,hireDate:'2023-01-01',specialties:[],tags:[],notes:null}})),organizations:[team],positions:[{id:'s1',displayName:'商务经理',organizationId:'sales',actions:['position.edit']}],appointments:[]}

const id='00000000-0000-0000-0000-000000000399'
let job={id,filename:'合同原件.pdf',version:1,registered:null,referenceOn:'2026-11-23',fields:{
  review, suggested:review, retryId:'00000000-0000-0000-0000-000000000145',
  customer:{id:'fixture',name:'客户档案',organizationId:'sales'}, customerConfirmed:true,
  notices:[], result:{engine:'desktop-harness-direct',modelName:'隔离测试模型',referenceOn:'2026-11-23',
  progress:{phase:'complete',totalPages:24,recognizedPages:23,batch:3,totalBatches:3,batchPages:[],failedPages:[24]}}
}}
let registerCalls=0, approvalCalls=0, rangeCalls=0, history=[{id:1,question:'保留的历史消息',answer:'已读取原文，请核对。',changes:[]}], saveCalls=0, saveFail=false, contextAllowed=true, createCalls=0, uploadCalls=0
let serverFulfillment='IN_PROGRESS'
const registered=[]
const organizationEntries=new Map()
window.__TAURI_INTERNALS__={transformCallback:()=>1,unregisterCallback:()=>{},invoke: async (name,args)=>{
  if(name==='conversation_organization_request'){
    const {operation,kind,id,input}=args.request
    const key=kind+':'+id
    const entry=organizationEntries.get(key)||{kind,subjectId:id,version:0,category:null,projectId:null,state:'ACTIVE',updatedAt:null,conversationStarted:false}
    if(operation==='list')return [...organizationEntries.values()]
    if(operation==='recover-local')return {recovered:0}
    if(operation==='history'){
      const items=[...organizationEntries.values()].filter(e=>e.conversationStarted&&e.state==='ACTIVE').map(e=>({organization:e,subject:{kind:e.kind,id:e.subjectId,title:job.registered?.title||job.fields?.review.title||job.filename,detail:'合同对话',updatedAt:e.updatedAt}}))
      return {items,total:items.length,nextOffset:items.length,hasMore:false,categories:[]}
    }
    if(operation==='read')return structuredClone(entry)
    if(operation==='start'||operation==='save'||operation==='activity'){
      const saved={...entry,...input,version:entry.version+1,updatedAt:new Date().toISOString(),conversationStarted:operation!=='save'||entry.conversationStarted}
      organizationEntries.set(key,saved);return structuredClone(saved)
    }
    throw Error('Unexpected conversation organization operation '+operation)
  }
  if(name==='current_session')return manager
  if(name==='list_general_conversations')return []
  if(name==='sign_in')return employee
  if(name==='read_crm_context')return {readableOrganizations:[{id:'sales',name:'商务部'}],managedOrganizations:[{id:'sales',name:'商务部'}],classifications:[],canConfigure:false,customerScopes:{PERSON:{readable:[{id:'sales',name:'商务部'}],managed:[{id:'sales',name:'商务部'}],importable:[]},COMPANY:{readable:[{id:'sales',name:'商务部'}],managed:[{id:'sales',name:'商务部'}],importable:[]}},unitNatures:[],canManageUnitNatures:false}
  if(name==='read_access_roles') return [{id:'sales',name:'商务人员',permissions:['contracts.manage'],enabled:true,version:1}]
  if(name==='read_access_actions') return ['contracts.manage']
  if(name==='read_permission_modules') return [{id:'contracts',name:'合同管理',permissions:[{code:'contracts.manage',name:'维护合同'}]}]
  if(name==='read_model_configuration') return {providers:[{id:'deepseek',name:'DeepSeek'},{id:'glm',name:'GLM'}],routes:[{id:'global',name:'DeepSeek',providerId:'deepseek',modelId:'deepseek-chat',modelName:'全局指定模型',enabled:true,available:true,needsKey:false,version:1}],defaultRouteId:'global'}
  if(name==='list_crm_customers') return {items:[{id:'customer-1',name:'李明',type:'PERSON',organizationId:'sales',categoryId:null,contactName:null,phone:'13800000000',email:'li@example.invalid',notes:null,enabled:true,version:1,companyId:null,aliases:[],rating:null,customerNumber:'KH-001'}],hasMore:false,companyNames:{}}
  if(name==='read_directory')return structuredClone(directory)
  if(name==='read_my_work_tasks')return {active:[]}

  if (name==='read_contract_intake_context' && !contextAllowed) return {managedOrganizations:[],materialOrganizations:[],registrationUnavailableReason:'当前任职没有合同办理资格'}
  if (name==='read_contract_intake_context') return {managedOrganizations:['sales'],materialOrganizations:['sales'],registrationUnavailableReason:null}
  if (name==='search_contract_customers') return {items:[],hasMore:false}
  if (name==='list_intake_contracts') return structuredClone(registered)
  if (name==='list_contract_working_drafts') return [{id:job.id,title:job.fields?.review.title,filename:job.filename,registered:!!job.registered}]
  if (name==='get_contract_working_draft') { if(args.id!==job.id)throw Error('事项编号不一致'); return structuredClone(job) }
  if (name==='read_contract_harness_history') return structuredClone(history)
  if (name==='ask_contract_harness') { const turn={id:10,question:args.question,answer:'已准备质保金期限的修改，请核对。',section:'payments',changes:[{group:'payments',row:3,label:'质保金 · 5%',field:'due',before:'验收合格满一年',after:'验收合格后6年',originalDue:'验收合格满一年',originalSource:'第5页'}],rejected:false}; history.push(turn); return structuredClone(turn) }
  if (name==='save_contract_working_draft') { saveCalls++;if(saveFail)throw {status:403,message:'服务器拒绝保存，保留草稿输入',requestId:null}; job=structuredClone({...job,fields:args.input.fields,version:job.version+1}); return structuredClone(job) }
  if (name==='prepare_contract_pdf') return Number(await (await fetch('/__pdf_length'+(window.__textPdf?'?text=1':''))).text())
  if (name==='read_contract_pdf_range') { rangeCalls++; return (await fetch('/__pdf_range?begin='+args.begin+'&end='+args.end+(window.__textPdf?'&text=1':''))).arrayBuffer() }
  if (name==='calculate_contract_schedule') {
    approvalCalls++
    const res=await fetch('/__schedule',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify(args.input)})
    if(!res.ok)throw Error('Java schedule response: '+res.status)
    return res.json()
  }
  if (name==='register_contract_working_draft') {
    registerCalls++; if(args.id!==job.id)throw Error('登记换了事项编号')
    job.registered={id:job.id,number:args.input.number,title:args.input.title,customerId:args.input.customerId}
    registered.push({...job.registered,status:'DRAFT',revision:1,canViewDraft:true,canOpenOriginal:true,canMaintainFulfillment:true,canDelete:true,canFinance:true,fulfillmentStatus:'IN_PROGRESS',signedOn:'2021-06-08'})
    return structuredClone(job.registered)
  }
  if(name==='read_contract_fulfillment')return {state:{status:serverFulfillment,version:1,history:[]},nextStatuses:[]}
  if(name==='read_contract_follow_up')return {contractId:job.id,title:job.registered?.title,number:job.registered?.number,nodes:[],canEditPlans:true}
  if(name==='read_contract_follow_up_questions')return []
  if(name==='read_intake_contract')return {contract:registered[0],filename:job.filename,intake:{...job.fields.review.content,partyA:job.fields.review.partyA,partyB:job.fields.review.partyB},amount:job.fields.review.content.amount,currency:'CNY'}
  if(name==='create_contract_working_draft'){createCalls++;job={id:'00000000-0000-0000-0000-000000000400',filename:'未上传原件',version:0,fields:null,registered:null,hasOriginal:false};return structuredClone(job)}
  if(name==='attach_contract_working_original') { require(args.id===job.id && args.version===job.version,'补传原件更换了草稿或版本'); job={...job,filename:args.filename,hasOriginal:true,version:job.version+1}; return structuredClone(job) }
  if(['open_contract_attachment','append_contract_attachment','close_contract_attachment'].includes(name))return
  if(name==='read_contract_working_draft')throw {status:503,message:'隔离检查：识别暂不可用',requestId:null}
  if(name==='upload_contract_working_draft'){uploadCalls++;throw Error('本检查不另行上传原件')}
  throw Error('Unexpected command '+name)
}}
function require(value, description) { if(!value)throw Error(description) }
const byAria = s => document.querySelector('[aria-label="'+s+'"]')
async function waitFor(check, description) {
  for(let i=0;i<180;i++){await nextTick();const value=check();if(value)return value;await new Promise(r=>setTimeout(r,32))}
  throw Error(description + ' ' + (document.querySelector('.contract-original-panel .el-alert')?.textContent || ''))
}
async function renderVisible() {
  return await waitFor(()=>{
    const canvas=byAria('合同原件第 7 页')
    if(!canvas || canvas.width<200 || canvas.height<200 || !canvas.getBoundingClientRect().width)return false
    const data=canvas.getContext('2d').getImageData(0,0,canvas.width,canvas.height).data
    let seen=0
    for(let i=0;i<data.length;i+=16)if(data[i+3] && data[i]<125)seen++
    return seen>80
  },'Original PDF page did not render')
}
const checkpoint = phase => new Promise(resolve=>{window.continueFixture=resolve;document.body.dataset.stage=phase})

;(async()=>{
  await restoreSession(); await router.push({name:'contract-intake',query:{view:'agent',draft:id}})
  const app=createApp(App);app.use(router);app.mount('#test');await router.isReady()
  await waitFor(()=>byAria('合同核对卡片'),'URL未恢复指定草稿')
  await waitFor(()=>document.body.textContent.includes('保留的历史消息'),'会话没有恢复')
  const originalId=job.id
  const titleInput=byAria('合同标题');titleInput.value='同一事项切换检查';titleInput.dispatchEvent(new Event('input',{bubbles:true}))
  const composer=byAria('合同消息');composer.value='尚未发送的消息';composer.dispatchEvent(new Event('input',{bubbles:true}))
  const source=document.querySelector('.mw-amount-line .mw-source button')||document.querySelector('.mw-amount-line button[data-contract-source]')||document.querySelector('.mw-amount-line .mw-source')
  require(source,'原件出处入口缺失');source.click()
  await waitFor(()=>document.querySelector('.contract-original-panel canvas')?.width>100,'原件未打开')
  const originalCanvas=document.querySelector('.contract-original-panel canvas')
  const modeButton=text=>[...document.querySelectorAll('.mw-mode-link')].find(el=>el.textContent.trim()===text)
  const isContractChat=()=>router.currentRoute.value.name==='contract-conversation'
  async function continueContractChat(){
    byAria('合同录入其他操作').click()
    const button=await waitFor(()=>[...document.querySelectorAll('button')].find(el=>el.textContent.trim()==='继续对话'&&el.getClientRects().length),'缺少明确的继续对话入口')
    button.click()
  }
  modeButton('业务').click()
  await waitFor(()=>router.currentRoute.value.query.view==='ledger'&&document.querySelector('[data-presentation=business]'),'业务模式没有切到合同事项')
  require(router.currentRoute.value.query.draft===originalId,'切换丢失草稿编号')
  require(job.fields.review.title==='同一事项切换检查'&&saveCalls===1,'切换前未保存草稿')
  require(byAria('合同标题').value==='同一事项切换检查','业务界面未复用表单')
  require(document.querySelector('.contract-original-panel canvas')===originalCanvas,'切换重新创建原件预览')
  require(!composer.getClientRects().length,'业务模式仍以聊天输入为主')
  await checkpoint('mode-business')
  const party=byAria('甲方');party.value='业务模式修改甲方';party.dispatchEvent(new Event('input',{bubbles:true}))
  await continueContractChat()
  await waitFor(()=>isContractChat()&&byAria('合同消息')?.getClientRects().length,'对话模式未恢复')
  require(job.fields.review.partyA==='业务模式修改甲方'&&saveCalls===2,'业务修改没有保存到共同草稿')
  require(byAria('合同消息').value==='尚未发送的消息','切换丢失未发送消息')
  require(document.body.textContent.includes('保留的历史消息'),'切换丢失会话')
  require(createCalls===0&&uploadCalls===0&&registerCalls===0,'模式切换创建或提交了合同')
  await checkpoint('mode-conversation')
  saveFail=true
  titleInput.value='保存失败仍保留输入';titleInput.dispatchEvent(new Event('input',{bubbles:true}));modeButton('业务').click()
  await waitFor(()=>document.body.textContent.includes('服务器拒绝保存'),'保存失败未提示')
  require(isContractChat()&&byAria('合同标题').value==='保存失败仍保留输入','保存失败仍跳走或丢输入')
  saveFail=false;modeButton('业务').click();await waitFor(()=>router.currentRoute.value.query.view==='ledger','恢复保存后不能切换')
  const submit=[...document.querySelectorAll('button')].find(button=>button.textContent.includes('确认登记'))
  require(submit&&!submit.disabled,'共用登记入口不可用')
  submit.click();submit.click()
  await waitFor(()=>byAria('合同登记回执'),'登记回执未显示')
  require(registerCalls===1&&job.registered.id===originalId,'登记不幂等或更换编号')
  require(router.currentRoute.value.query.contract===originalId&&job.fields.review.title==='保存失败仍保留输入','登记后失去关联或草稿字段')
  await waitFor(()=>byAria('合同登记回执')?.textContent.includes('履行中'),'未从服务器读取履约状态')
  await checkpoint('mode-registered')
  serverFulfillment='COMPLETED'
  await continueContractChat();await waitFor(()=>isContractChat(),'登记后不能返回会话')
  await waitFor(()=>byAria('合同登记回执')?.textContent.includes('已完结'),'模式切换后没有更新实际履约状态')
  require(registerCalls===1&&createCalls===0&&document.body.textContent.includes('保留的历史消息'),'返回会话重复登记或历史丢失')
  const registeredId=job.id
  await router.push({name:'contract-intake',query:{view:'ledger',scope:'list',draft:registeredId,contract:registeredId}})
  await waitFor(()=>[...document.querySelectorAll('button')].some(button=>button.textContent.trim()==='打开合同对话'),'台账没有打开合同对话入口')
  ;[...document.querySelectorAll('button')].find(button=>button.textContent.trim()==='打开合同对话').click()
  await waitFor(()=>isContractChat()&&router.currentRoute.value.params.draftId===registeredId,'台账不能返回原对话')
  require(registerCalls===1,'台账返回对话重复登记')
  // New manual work starts from Java-issued draft ID; switching does not allocate another one.
  await router.push({name:'contract-intake',query:{view:'ledger',scope:'list'}})
  const manualStart=[...document.querySelectorAll('button')].find(button=>button.textContent.includes('手工录入合同')); manualStart.click();manualStart.click()
  await waitFor(()=>createCalls===1&&router.currentRoute.value.query.draft===job.id,'手工入口未建立共用草稿')
  const manualId=job.id;await continueContractChat();await waitFor(()=>isContractChat(),'手工录入不能切到对话')
  require(createCalls===1&&router.currentRoute.value.params.draftId===manualId&&uploadCalls===0,'手工录入切换重复新建或要求上传')
  await waitFor(()=>!byAria('合同消息').disabled,'手工草稿尚未完成初始化')
  const manualTitle=byAria('合同标题');manualTitle.value='补传前填写的合同';manualTitle.dispatchEvent(new Event('input',{bubbles:true}))
  const manualComposer=byAria('合同消息');manualComposer.value='补传后继续这个问题';manualComposer.dispatchEvent(new Event('input',{bubbles:true}))
  const attachment=document.querySelector('.contract-composer-dock input[type=file]'), transfer=new DataTransfer()
  transfer.items.add(new File(['isolated fixture'],'隔离原件.pdf',{type:'application/pdf'}));attachment.files=transfer.files;attachment.dispatchEvent(new Event('change',{bubbles:true}))
  await waitFor(()=>document.body.textContent.includes('隔离检查：识别暂不可用'),'补传未进入同一事项识别')
  require(job.id===manualId&&job.hasOriginal&&job.fields.review.title==='补传前填写的合同','补传丢失原草稿或字段')
  require(manualComposer.value==='补传后继续这个问题','补传清空未发送消息')
  modeButton('业务').click();await waitFor(()=>router.currentRoute.value.query.view==='ledger','补传后不能切回业务')
  require(byAria('合同核对卡片').getClientRects().length&&byAria('合同标题').value==='补传前填写的合同','业务模式没有展开已有核对卡')
  contextAllowed=false
  await router.push({name:'people'});await router.push({name:'contract-intake',query:{view:'agent'}})
  await waitFor(()=>document.body.textContent.includes('当前账号暂不能办理合同录入对话'),'无权限提示缺失')
  require(isContractChat(),'权限不足被悄悄跳转到业务页')
  require(registerCalls===1&&uploadCalls===0&&createCalls===1,'权限变化触发业务写入')
  await checkpoint('mode-permission')
  const generalStart=await waitFor(()=>document.querySelector('.mw-sidebar .mw-new'),'合同权限不足时缺少全局新建入口')
  generalStart.click()
  await waitFor(()=>byAria('普通消息'),'合同权限不足也应能发起普通对话')
  require(!byAria('合同消息')&&registerCalls===1&&uploadCalls===0&&createCalls===1,'通用入口打开了合同或创建了业务数据')
  document.body.dataset.result='passed'
})().catch(error=>document.body.dataset.result=error?.message||String(error))
