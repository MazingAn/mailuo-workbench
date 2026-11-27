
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
let registerCalls=0, approvalCalls=0, rangeCalls=0, history=[]
let ordinaryChat, askCalls=0, saveAttempts=0
const ordinaryId='00000000-0000-0000-0000-000000000401'
const organizationEntries=new Map()
window.__TAURI_INTERNALS__={invoke: async (name,args)=>{
  if(name==='conversation_organization_request'){
    const {operation,kind,id,input}=args.request
    const key=kind+':'+id,entry=organizationEntries.get(key)||{kind,subjectId:id,version:0,category:null,projectId:null,state:'ACTIVE',updatedAt:null,conversationStarted:false}
    if(operation==='list')return [...organizationEntries.values()]
    if(operation==='recover-local')return {recovered:0}
    if(operation==='history'){
      const items=[...organizationEntries.values()].filter(e=>e.conversationStarted&&e.state==='ACTIVE').map(e=>({organization:e,subject:{kind:e.kind,id:e.subjectId,title:job.fields?.review.title||job.filename,detail:'合同对话',updatedAt:e.updatedAt}}))
      if(ordinaryChat)items.unshift({organization:{kind:'GENERAL',subjectId:ordinaryId,state:'ACTIVE'},subject:{kind:'GENERAL',id:ordinaryId,title:ordinaryChat.title,detail:'普通对话',updatedAt:new Date().toISOString()}})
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
  if(name==='sign_in')return employee
  if(name==='read_crm_context')return {readableOrganizations:[{id:'sales',name:'商务部'}],managedOrganizations:[{id:'sales',name:'商务部'}],classifications:[],canConfigure:false,customerScopes:{PERSON:{readable:[{id:'sales',name:'商务部'}],managed:[{id:'sales',name:'商务部'}],importable:[]},COMPANY:{readable:[{id:'sales',name:'商务部'}],managed:[{id:'sales',name:'商务部'}],importable:[]}},unitNatures:[],canManageUnitNatures:false}
  if(name==='read_access_roles') return [{id:'sales',name:'商务人员',permissions:['contracts.manage'],enabled:true,version:1}]
  if(name==='read_access_actions') return ['contracts.manage']
  if(name==='read_permission_modules') return [{id:'contracts',name:'合同管理',permissions:[{code:'contracts.manage',name:'维护合同'}]}]
  if(name==='read_model_configuration') return {providers:[{id:'deepseek',name:'DeepSeek'},{id:'glm',name:'GLM'}],routes:[{id:'global',name:'DeepSeek',providerId:'deepseek',modelId:'deepseek-chat',modelName:'全局指定模型',enabled:true,available:true,needsKey:false,version:1}],defaultRouteId:'global'}
  if(name==='list_crm_customers') return {items:[{id:'customer-1',name:'李明',type:'PERSON',organizationId:'sales',categoryId:null,contactName:null,phone:'13800000000',email:'li@example.invalid',notes:null,enabled:true,version:1,companyId:null,aliases:[],rating:null,customerNumber:'KH-001'}],hasMore:false,companyNames:{}}
  if(name==='read_directory')return structuredClone(directory)
  if(name==='read_my_work_tasks')return {active:[]}
  if(name==='list_general_conversations')return ordinaryChat ? [structuredClone(ordinaryChat)] : []
  if(name==='create_general_conversation') {
    ordinaryChat={id:ordinaryId,title:args.title,turns:[],createdAt:'2026-11-25T01:00:00Z',updatedAt:'2026-11-25T01:00:00Z'}
    return structuredClone(ordinaryChat)
  }
  if(name==='read_general_conversation' && args.id===ordinaryId)return structuredClone(ordinaryChat)
  if(name==='ask_general_conversation' && args.id===ordinaryId) {
    askCalls++
    return {modelId:'qa-model',response:'**普通答复**'}
  }
  if(name==='append_general_turn' && args.id===ordinaryId) {
    if(++saveAttempts===1)throw {status:503,message:'隔离模拟保存失败'}
    const saved={...args.turn,createdAt:'2026-11-25T01:01:00Z'}
    ordinaryChat.turns.push(saved)
    return structuredClone(saved)
  }

  if (name==='read_contract_intake_context') return {managedOrganizations:['sales'],materialOrganizations:['sales'],registrationUnavailableReason:null}
  if (name==='search_contract_customers') return {items:[],hasMore:false}
  if (name==='list_intake_contracts') return []
  if (name==='list_contract_working_drafts') return [{id,title:review.title,filename:job.filename}]
  if (name==='get_contract_working_draft') return structuredClone(job)
  if (name==='read_contract_harness_history') return structuredClone(history)
  if (name==='ask_contract_harness') { const turn={id:10,question:args.question,answer:'已准备质保金期限的修改，请核对。',section:'payments',changes:[{group:'payments',row:3,label:'质保金 · 5%',field:'due',before:'验收合格满一年',after:'验收合格后6年',originalDue:'验收合格满一年',originalSource:'第5页'}],rejected:false}; history.push(turn); return structuredClone(turn) }
  if (name==='save_contract_working_draft') { job=structuredClone({...job,fields:args.input.fields,version:job.version+1}); return structuredClone(job) }
  if (name==='prepare_contract_pdf') return Number(await (await fetch('/__pdf_length'+(window.__textPdf?'?text=1':''))).text())
  if (name==='read_contract_pdf_range') { rangeCalls++; return (await fetch('/__pdf_range?begin='+args.begin+'&end='+args.end+(window.__textPdf?'&text=1':''))).arrayBuffer() }
  if (name==='calculate_contract_schedule') {
    approvalCalls++
    const res=await fetch('/__schedule',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify(args.input)})
    if(!res.ok)throw Error('Java schedule response: '+res.status)
    return res.json()
  }
  if (name==='register_contract_working_draft') { registerCalls++;throw Error('Unexpected registration') }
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
  await restoreSession()
  await router.push({name:'contract-intake',query:{view:'agent'}})
  createApp(App).use(router).mount('#test')
  await router.isReady()
  const list=await waitFor(()=>document.querySelector('.agent-conversation-list nav button'),'conversation list missing')
  list.click()
  await waitFor(()=>byAria('待核实清单'),'pending list missing')
  if(byAria('关闭原件预览'))byAria('关闭原件预览').click()
  await nextTick()
  require(document.querySelector('.agent-conversation-list').closest('.mw-sidebar'),'sessions are outside the main sidebar')
  require(document.querySelectorAll('.contract-working-toolbar').length===0,'duplicate toolbar still visible')
  const attached=document.querySelector('.mw-attachment')
  require(getComputedStyle(attached).borderTopWidth==='1px','attachment border differs from approved design')
  const work=byAria('合同核对卡片')
  require(work.closest('.agent-message-assistant')&&work.querySelector('.contract-working-footer'),'draft is not inline')
  const signedInput=byAria('签订日期').matches('input') ? byAria('签订日期') : byAria('签订日期').querySelector('input')
  window.__signedBounds=signedInput.getBoundingClientRect().toJSON()
  await checkpoint('open-calendar')
  const calendar=await waitFor(()=>[...document.querySelectorAll('.el-picker-panel,.el-date-picker')].find(e=>e.getClientRects().length),'calendar missing')
  require(calendar.textContent.includes('年')&&calendar.textContent.includes('月')&&!/Sun|Mon|Today|January/.test(calendar.textContent),'calendar is not Chinese')
  await checkpoint('calendar-zh')
  document.querySelector('.contract-thread-heading').click()
  const todo=byAria('待核实清单')
  const actual=[...todo.querySelectorAll('button')].find(b=>b.getAttribute('aria-label')==='补录验收')
  require(actual,'acceptance pending action missing')
  actual.click()
  const editor=await waitFor(()=>byAria('补录实际记录'),'inline editor missing')
  require(editor.closest('[aria-label="合同核对卡片"]')&&!editor.closest('.el-dialog'),'actual editor is still a modal')
  const date=editor.querySelector('[aria-label="实际日期"]')
  date.value='2022-03-15';date.dispatchEvent(new Event('input',{bubbles:true}));date.dispatchEvent(new Event('change',{bubbles:true}));date.blur()
  const proof=editor.querySelector('[aria-label="实际日期依据"]')
  proof.value='隔离核对用验收单';proof.dispatchEvent(new Event('input',{bubbles:true}));proof.dispatchEvent(new Event('change',{bubbles:true}))
  await waitFor(()=>editor.textContent.includes('2028-03-15'),'inline date impact did not use Java calculation')
  await checkpoint('inline-actual')
  technicalClick: {
    const other=[...document.querySelectorAll('.contract-card-tabs button')].find(b=>b.textContent.includes('技术事项'))
    other.click();await nextTick()
    const basic=[...document.querySelectorAll('.contract-card-tabs button')].find(b=>b.textContent.includes('登记信息'))
    basic.click();await nextTick()
    require(byAria('实际日期依据').value==='隔离核对用验收单','tab switch lost inline input')
  }
  const save=[...editor.querySelectorAll('button')].find(b=>b.textContent.includes('确认并重算'))
  require(save&&!save.disabled,'inline confirmation disabled unexpectedly');save.click()
  await waitFor(()=>job.fields.review.content.milestones[2].actualOn==='2022-03-15','actual date did not persist')
  require(job.fields.review.content.payments[1].plannedOn==='2022-03-30','65% payment was not recomputed')
  require(job.fields.review.content.milestones[3].plannedOn==='2028-03-15','warranty was not recomputed')
  const pendingLink=document.querySelector('.contract-inline-warning')
  pendingLink.click();await nextTick()
  require(document.activeElement===document.querySelector('[data-review-section="pending"]'),'pending link did not focus its section')
  document.querySelector('.chat-thread').scrollTop=0
  Object.defineProperty(navigator,'clipboard',{configurable:true,value:{writeText:async value=>window.__copiedReply=value}})
  byAria('复制回复').click()
  await waitFor(()=>window.__copiedReply?.includes(review.title),'copy action did not copy the draft')
  const hint=[...document.querySelectorAll('.contract-suggestions button')].find(e=>e.textContent.includes('核对付款节点'))
  hint.click();await nextTick()
  require(byAria('合同消息').value.includes('付款节点')&&document.activeElement===byAria('合同消息')&&history.length===0,'suggestion did not focus without sending')
  byAria('合同消息').value='';byAria('合同消息').dispatchEvent(new Event('input',{bubbles:true}))
  require(!document.querySelector('.agent-composer .contract-secondary-entry'),'business entries still crowd the composer')
  await new Promise(resolve=>setTimeout(resolve,3100))
  const firstAssistant=document.querySelector('.agent-message-assistant')
  require(Math.abs(firstAssistant.querySelector('.contract-worksheet').getBoundingClientRect().left-firstAssistant.querySelector('.agent-message-byline').getBoundingClientRect().left)<1,'draft and assistant byline are not aligned')
  await checkpoint('focus')
  const technical=[...document.querySelectorAll('.contract-card-tabs button')].find(b=>b.textContent.includes('技术事项'))
  technical.click();await nextTick()
  await checkpoint('technical')
  const scheduleTab=[...document.querySelectorAll('.contract-card-tabs button')].find(b=>b.textContent.includes('付款与节点'))
  scheduleTab.click()
  await nextTick()
  document.querySelectorAll('.contract-schedule [class*=contract-row-source]').forEach(e=>e.open=true)
  await nextTick()
  const cite=await waitFor(()=>[...document.querySelectorAll('[aria-label="打开合同原件第 7 页"]')].find(e=>e.getClientRects().length),'acceptance source has no direct link')
  cite.click()
  await renderVisible()
  const basic=[...document.querySelectorAll('.contract-card-tabs button')].find(b=>b.textContent.includes('登记信息'))
  basic.click(); await nextTick()
  await checkpoint('review-identity')
  scheduleTab.click(); await nextTick()
  require(byAria('原件页码').value==='7'||byAria('原件页码').querySelector('input')?.value==='7','original toolbar page does not match canvas')
  const pdfViewport=document.querySelector('.contract-original-viewport')
  require(pdfViewport.scrollWidth<=pdfViewport.clientWidth+1,'fit width has horizontal overflow')
  require(document.querySelector('.contract-payment-summary').textContent.includes('1,251,250'),'65% reference amount missing')
  require(document.querySelector('.contract-payment-summary').textContent.includes('96,250'),'5% reference amount missing')
  require(rangeCalls>1,'ranged PDF IPC did not run')
  require(byAria('合同原件预览').getAttribute('role')==='complementary','wide preview not side by side')
  require(document.querySelector('.mw-sidebar').getBoundingClientRect().width===56,'review rail not 56px')
  byAria('展开或收起侧栏').click()
  await nextTick()
  require(document.querySelector('.mw-sidebar').getBoundingClientRect().width===184,'expanded review sidebar differs')
  require(document.querySelector('.mw-mode-link span').getClientRects().length,'expanded sidebar lost its labels')
  byAria('展开或收起侧栏').click()
  await nextTick()
  document.querySelectorAll('.contract-row-source').forEach(element=>element.open=false)
  await nextTick()
  await checkpoint('wide')
  await waitFor(()=>byAria('合同原件预览')?.getAttribute('role')==='dialog','narrow preview not a drawer')
  require(document.querySelector('.chat-thread').inert,'narrow background still interactive')
  await checkpoint('narrow')
  byAria('关闭原件预览').click()
  await waitFor(()=>!byAria('合同原件预览'),'closing preview failed')
  require(document.activeElement===cite || document.activeElement===cite.closest('details')?.querySelector('summary') || document.activeElement.getAttribute('aria-label')==='打开合同原件第 7 页' || document.activeElement===byAria('合同对话'),'source focus was not restored')
  await checkpoint('before')
  const input=await waitFor(()=>{const control=byAria('合同消息');return control&&!control.disabled&&control},'composer unavailable')
  input.value='把质保金改成验收合格后6年'
  input.dispatchEvent(new Event('input',{bubbles:true}))
  await nextTick()
  byAria('发送').click()
  const card=await waitFor(()=>byAria('草稿变更'),'structured changes did not appear in chat')
  require(card.textContent.includes('验收合格满一年') && card.textContent.includes('验收合格后6年'),'before and after were not visible')
  require(job.fields.review.content.payments[2].due==='验收合格满一年','changed before human applied it')
  const apply=[...card.querySelectorAll('button')].find(b=>b.textContent.includes('应用到草稿'))
  require(apply&&!apply.disabled,'change not available')
  apply.click()
  await waitFor(()=>job.fields.review.content.payments[2].due==='验收合格后6年','draft did not persist')
  require((job.fields.review.content.payments[2].expectedOn || job.fields.review.content.payments[2].plannedOn)==='2028-03-15','new six-year payment date was not calculated')
  require(job.fields.review.content.payments[1].due==='验收合格后15天内','acceptance payment was touched')
  require(job.fields.review.content.milestones[3].due==='验收合格后6年','warranty was touched')
  require(!job.fields.review.content.payments[2].source && approvalCalls>=1 && registerCalls===0,'source, recalculation or registration sequence invalid')
  require(card.textContent.includes('已应用到草稿'),'applied status is absent')
  await checkpoint('impact')
  const newConversation=[...document.querySelectorAll('.agent-conversation-list button')].find(b=>b.textContent.includes('新建对话'))
  newConversation.click()
  const ordinaryInput=await waitFor(()=>byAria('普通消息'),'新建对话未打开普通消息输入')
  require(!byAria('合同消息')&&!document.querySelector('.chat-welcome'),'普通对话仍显示合同办理控件')
  ordinaryInput.value='请解释**复利**';ordinaryInput.dispatchEvent(new Event('input',{bubbles:true}));await nextTick()
  byAria('发送').click()
  const retrySave=await waitFor(()=>[...document.querySelectorAll('button')].find(b=>b.textContent.trim()==='重试保存'),'未保留待保存的回复')
  retrySave.click()
  await waitFor(()=>ordinaryChat?.turns.length===1&&!ordinaryInput.disabled,'重试保存失败')
  require(askCalls===1&&saveAttempts===2,'重试生成了新回答或重复保存')
  document.querySelector('.agent-conversation-list .mw-new').click()
  await waitFor(()=>router.currentRoute.value.name==='general-chat'&&!router.currentRoute.value.params.id,'未开启另一段普通对话')
  document.querySelector('.agent-conversation-list nav button').click()
  await waitFor(()=>document.querySelector('.agent-message-user strong')?.textContent==='复利'&&document.querySelector('.agent-message-assistant .message-markdown strong')?.textContent==='普通答复','恢复历史后用户或助手 Markdown 丢失')
  document.querySelector('.mw-side-links a[href*="contracts/intake"]').click()
  const newContractChat=await waitFor(()=>[...document.querySelectorAll('button')].find(b=>b.textContent.trim()==='新建合同录入对话'),'台账缺少合同录入对话入口')
  newContractChat.click()
  await waitFor(()=>document.querySelector('.chat-welcome'),'new conversation did not clear the thread')
  require([...document.querySelectorAll('.chat-welcome button')].some(b=>b.textContent.includes('手工录入')),'manual entry unavailable before upload')
  const restore=await waitFor(()=>document.querySelector('.agent-conversation-list nav button'),'conversation disappeared')
  restore.click()
  await waitFor(()=>byAria('草稿变更')?.textContent.includes('已应用到草稿'),'restored history lost the proposal state')
  await router.push({name:'people'})
  await waitFor(()=>document.querySelector('.employee-table tbody tr'),'employee page missing')
  require(getComputedStyle(document.querySelector('.admin-department .el-select__input')).backgroundColor==='rgba(0, 0, 0, 0)','Element Plus input covers department placeholder')
  require(document.querySelectorAll('.employee-table thead th').length===6,'employee columns diverged from reference')
  require(getComputedStyle(document.querySelector('.employee-table tbody .el-table__cell')).height==='56px','employee row height differs')
  require(!byAria('合同原件预览'),'preview remained on business page')
  await new Promise(r=>setTimeout(r,2600))
  const picker=document.querySelector('.admin-department .el-select__wrapper')
  picker.click();await nextTick()
  const departmentInput=document.querySelector('.admin-department .el-select__input')
  departmentInput.value='不存在的部门';departmentInput.dispatchEvent(new Event('input',{bubbles:true}))
  const emptySelect=await waitFor(()=>[...document.querySelectorAll('.el-select-dropdown__empty')].find(e=>e.getClientRects().length),'empty dropdown missing')
  require(emptySelect.textContent.includes('无匹配数据'),'search dropdown is not Chinese')
  await checkpoint('select-zh')
  departmentInput.value='';departmentInput.dispatchEvent(new Event('input',{bubbles:true}));picker.click()
  await checkpoint('employees')
  byAria('查看员工 王晨 的详情').click()
  await waitFor(()=>document.querySelector('.employee-detail-drawer'),'employee drawer missing')
  await checkpoint('employee-detail')
  document.querySelector('.employee-detail-drawer .el-drawer__close-btn').click()
  await router.push({name:'contract-intake',query:{view:'ledger'}})
  await waitFor(()=>document.querySelector('.intake-page-ledger'),'ledger route ignored query')
  await checkpoint('ledger')
  await router.push({name:'contract-intake',query:{view:'manual'}})
  await waitFor(()=>document.querySelector('.intake-form'),'manual entry inaccessible')
  await checkpoint('manual')
  await router.push({name:'organization-structure'})
  await waitFor(()=>document.querySelector('.org-tree-item'),'organization page missing')
  await checkpoint('organization')
  await router.push({name:'positions'})
  await waitFor(()=>document.querySelector('.admin-table')?.textContent.includes('商务经理'),'positions missing')
  await checkpoint('positions')
  await router.push({name:'appointment-records'})
  await waitFor(()=>document.querySelector('#appointment-records-title'),'appointments missing')
  await checkpoint('appointments')
  await router.push({name:'crm-customers'})
  await waitFor(()=>document.querySelector('.admin-table')?.textContent.includes('李明'),'CRM missing')
  await checkpoint('crm')
  await router.push({name:'access'})
  await waitFor(()=>document.querySelector('.admin-table')?.textContent.includes('商务人员'),'roles missing')
  await checkpoint('access')
  await router.push({name:'model-configuration'})
  await waitFor(()=>document.querySelector('#model-title'),'settings missing')
  await checkpoint('models')
  byAria('管理员，账号菜单').click()
  await waitFor(()=>document.querySelector('.account-menu-logout')?.getClientRects().length,'logout menu missing')
  document.querySelector('.account-menu-info').click()
  const accountPanel=await waitFor(()=>[...document.querySelectorAll('.el-dialog')].find(e=>e.getClientRects().length&&e.textContent.includes('账号信息')),'account info entry missing')
  require(/[\u4e00-\u9fff]/.test(accountPanel.querySelector('.el-dialog__headerbtn').getAttribute('aria-label')),'dialog close label is not Chinese')
  await checkpoint('account-info')
  accountPanel.querySelector('.el-dialog__headerbtn').click()
  byAria('管理员，账号菜单').click()
  await checkpoint('account')
  byAria('管理员，账号菜单').click()
  await signIn('fixture-employee','fixture')
  await router.push({name:'people'})
  await waitFor(()=>byAria('普通员工，账号菜单'),'ordinary viewer missing')
  require(!byAria('权限配置')&&!byAria('系统配置')&&!byAria('合同台账')&&byAria('智能体对话'),'普通账号应可使用通用对话，合同和管理入口应按权限隐藏')
  await checkpoint('employee-access')
  const originals=directory.people.slice()
  directory.people=Array.from({length:35},(_,i)=>({...originals[i%8],id:'T-'+String(i+1).padStart(3,'0')}))
  document.querySelector('.employee-refresh').click()
  await waitFor(()=>document.querySelector('.admin-pagination-summary')?.textContent.includes('35'),'employee refresh did not update pagination')
  require(document.querySelectorAll('.employee-table tbody tr').length===20,'default page is not 20 rows')
  await checkpoint('short-table')
  const scroll=document.querySelector('.employee-table .el-scrollbar__wrap')
  require(scroll.scrollHeight>scroll.clientHeight,'short window does not scroll rows')
  const second=[...document.querySelectorAll('.admin-pagination .number')].find(b=>b.textContent.trim()==='2')
  second.click()
  await waitFor(()=>document.querySelectorAll('.employee-table tbody tr').length===15,'page 2 does not contain remaining employees')
  const filter=byAria('搜索员工')
  filter.value='T-001';filter.dispatchEvent(new Event('input',{bubbles:true}))
  await waitFor(()=>document.querySelectorAll('.employee-table tbody tr').length===1,'search did not reset pagination')
  require(document.querySelector('.employee-table tbody').textContent.includes('T-001'),'filtered row not correct')
  await restoreSession()
  window.__textPdf=true
  job.fields.review.content.amountSource='第1页'
  job.fields.review.evidence=[{field:'amount',source:'第1页',quote:'The total contract price is 1280000 CNY.'}]
  await router.push({name:'contract-intake',query:{view:'agent'}})
  const item=await waitFor(()=>document.querySelector('.agent-conversation-list nav button'),'evidence conversation missing')
  item.click()
  await waitFor(()=>byAria('合同核对卡片'),'evidence draft missing')
  const unfold=[...document.querySelectorAll('button')].find(b=>b.textContent.includes('展开核对卡'))
  if(unfold)unfold.click()
  const basicFinal=[...document.querySelectorAll('.contract-card-tabs button')].find(b=>b.textContent.includes('登记信息'))
  basicFinal.click();await nextTick()
  const proofLink=await waitFor(()=>document.querySelector('.mw-amount-line [aria-label="打开合同原件第 1 页"]'),'amount source missing')
  proofLink.click()
  await waitFor(()=>document.querySelector('.contract-original-highlight'),'exact original quote was not highlighted')
  require(byAria('合同原件预览').textContent.includes('对应原文已高亮'),'reader did not describe evidence match')
  require(registerCalls===0,'UI verification registered a contract')
  await checkpoint('evidence-text')
  document.body.dataset.result='passed'  
})().catch(e=>document.body.dataset.result=(e?.message || String(e)).replaceAll('"',''))
