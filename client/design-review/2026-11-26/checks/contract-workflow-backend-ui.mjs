// 隔离 Java/PostgreSQL/MongoDB + 产品 Vue 页面，测试数据只进临时容器。
import assert from 'node:assert/strict'
import {createServer} from 'vite'
import {createRequire} from 'node:module'
import {homedir,tmpdir} from 'node:os'
import {join} from 'node:path'
import {randomBytes,randomUUID} from 'node:crypto'
import {writeFile} from 'node:fs/promises'
import {fileURLToPath} from 'node:url'
const require=createRequire(import.meta.url),{withIsolatedWorkbench}=require('E:/mailuo-workbench/dev/verify-sop.cjs')
const {chromium}=require(join(homedir(),'.cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright'))
const report={realJava:true,realDatabases:true,productionWrites:false,physicalDevices:false,checks:[],errors:[]},pass=t=>{report.checks.push(t);console.log('通过：'+t)}
try{await withIsolatedWorkbench(async({base,admin,request,login})=>{
 const manager=await login(admin),dept='workflow-qa-org',position='workflow-qa-position',users={}
 const call=async(route,data,token=manager,method)=>{const response=await request(route,{token,data,method});const body=await response.text();return body?JSON.parse(body):null}
 await call('/admin/organizations',{id:dept,displayName:'合同验收临时部门'})
 await call('/admin/positions',{id:position,displayName:'合同经办',organizationId:dept})
 for(const [key,permissions,labels] of [
  ['seller',['contracts.manage','contracts.original.read','contracts.delete'],['FINANCE','TECHNICAL']],
  ['reviewer',['approvals.review','contracts.original.read'],['FINANCE','TECHNICAL']],
  ['outsider',[],[]]
 ]){
  const username='workflow-qa-'+key,password=randomBytes(24).toString('hex')
  await call('/admin/accounts',{username,password,personId:username,displayName:key,profile:{homeOrganizationId:dept}})
  await call('/admin/appointments',{personId:username,positionId:position,effectiveFrom:'2020-01-01T00:00:00Z'})
  if(permissions.length){await call('/admin/access/roles',{id:username,name:username,permissions,version:0,enabled:true});await call('/admin/access/grants',{personId:username,roleId:username,scope:'DEPARTMENT',organizationIds:[dept]})}
  await call('/admin/content-labels?subjectType=PERSON&subjectId='+username,{version:0,labels},manager,'PUT')
  users[key]=await login({username,password})
 }
 await call('/admin/crm/positions/'+position,{version:0,capabilities:['CUSTOMER_MAINTAINER']},manager,'PUT')
 await call('/crm/customers',{id:'workflow-client',name:'隔离验收客户',organizationId:dept,version:0,enabled:true},users.seller)
 const draft=await call('/contracts/intake/working-drafts',{},users.seller),path='/contracts/intake/working-drafts/'+draft.id
 const fields={title:'工作流联调合同',partyA:'隔离验收客户',partyB:'隔离供应商'}
 const saved=await call(path,{version:draft.version,fields},users.seller,'PUT');assert.equal(saved.version,draft.version+1)
 await request(path,{token:users.seller,method:'PUT',data:{version:draft.version,fields},expected:[409]});pass('手工录入草稿可保存并继续填写，过期版本不能覆盖已保存内容')
 const content={summary:'隔离验收合同摘要',amount:'123456.78',currency:'CNY',amountSource:'第二条',technicalExcerpt:'研发与验收',technicalSource:'第三条',milestones:[{text:'验收',due:'交付后15个工作日内',source:'第7页'}],payments:[{text:'验收款 · 65%',due:'验收合格后15天内',source:'第5页'}]}
 const registration={version:saved.version,number:'QA-WORKFLOW-01',noNumber:false,title:fields.title,customerId:'workflow-client',partyA:fields.partyA,partyB:fields.partyB,ourSide:'B',content,lifecycle:{signedOn:'2021-06-08',status:'IN_PROGRESS',effectiveOn:'2021-06-08',note:'隔离样本'}}
 const receipt=await call(path+'/register',registration,users.seller);assert.equal(receipt.id,draft.id);assert.deepEqual(await call(path+'/register',registration,users.seller),receipt)
 const id=receipt.id,contract='/contracts/'+id
 assert.equal((await call('/contracts/ledger',undefined,users.seller)).length,1);pass('草稿登记生成唯一台账合同，重复登记返回同一回执')
 await request(contract+'/follow-up',{token:users.outsider,expected:[404]});await request(contract+'/draft',{token:users.outsider,expected:[404]})
 const plan=await call(contract+'/follow-up',undefined,users.seller);assert.equal(plan.contract.amount,'123456.78');assert.equal(plan.contract.summary,content.summary);assert.equal(plan.contract.technicalExcerpt,content.technicalExcerpt);pass('真实跟进上下文带有已授权金额、摘要及技术内容');const acceptance=plan.nodes.find(n=>n.label==='验收');assert.ok(acceptance.canEditActual)
 await request(contract+'/follow-up/'+acceptance.id+'/actual',{token:users.seller,method:'PUT',data:{actualOn:'2099-01-01',evidence:'不能把未来日期登记为实际'},expected:[400]});pass('真实服务隐藏无权合同，并拒绝未来实际日期')
 let role='seller',server,browser
 const source=`
 import{createApp,h}from'vue';import{createRouter,createMemoryHistory,RouterView}from'vue-router';import Page from'/src/ui/contract-intake/ContractFollowUpPage.vue';import Ledger from'/src/ui/contract-intake/ContractIntakePage.vue';import{replyAutoRead}from'/src/application/reply-speech.ts';import'/src/ui/theme.css';import'/src/ui/admin-theme.css';replyAutoRead.value=false;
 window.__TAURI_INTERNALS__={invoke:async(name,args)=>{if(name==='conversation_organization_request')return{state:'ACTIVE',version:1,conversationStarted:true};const response=await fetch('/__rpc',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({name,args})});const data=await response.json();if(!response.ok)throw{status:response.status,...data};return data}};
 const router=createRouter({history:createMemoryHistory(),routes:[{path:'/',component:Page},{path:'/chat/contracts/:contractId/follow-up',name:'contract-follow-up-chat',component:Page},{path:'/contracts',name:'contract-intake',component:Ledger}]});window.__qa={ledger:()=>router.push({name:'contract-intake'})};const app=createApp({render:()=>h(RouterView)}).use(router);await router.replace({name:'contract-follow-up-chat',params:{contractId:'${id}'}});app.mount('#test');`
 server=await createServer({root:process.cwd(),cacheDir:join(tmpdir(),'mailuo-contract-workflow-real'),server:{host:'127.0.0.1',port:58442,strictPort:true,hmr:false},plugins:[{name:'workflow-real',resolveId:key=>key==='virtual:workflow-real'?key:null,load:key=>key==='virtual:workflow-real'?source:null,configureServer(s){
  s.middlewares.use('/__workflow',(_req,res)=>{res.setHeader('Content-Type','text/html;charset=utf-8');res.end('<!doctype html><meta charset="UTF-8"><style>html,body,#test{height:100%;margin:0}</style><div id="test"></div><script type="module" src="/@id/virtual:workflow-real"></script>')})
  s.middlewares.use('/__rpc',async(req,res)=>{try{let body='';for await(const chunk of req)body+=chunk;const {name,args}=JSON.parse(body);let route,method='GET',data
   if(name==='read_contract_follow_up')route='/contracts/'+args.id+'/follow-up'
   else if(name==='read_contract_follow_up_questions')route='/contracts/'+args.id+'/follow-up/questions'
   else if(name==='read_intake_contract')route='/contracts/'+args.id+'/draft'
   else if(name==='read_contract_intake_context')route='/contracts/access/context'
   else if(name==='list_intake_contracts')route='/contracts/ledger?offset='+args.offset
   else if(name==='list_contract_working_drafts')route='/contracts/intake/working-drafts?offset='+args.offset+'&includeRegistered=false'
   else if(name==='save_follow_up_date'){assert.equal(args.id,id);route=contract+'/follow-up/'+args.nodeId+(args.planned?'/plan':'/actual');method='PUT';data={actualOn:args.date,evidence:args.evidence}}
   else if(name==='read_contract_fulfillment')route='/contracts/'+args.id+'/fulfillment'
   else throw Error('受控桥拒绝未声明操作 '+name)
   const upstream=await fetch(base+'/api/v1'+route,{method,headers:{Authorization:'Bearer '+users[role],'Content-Type':'application/json'},...(data?{body:JSON.stringify(data)}:{})});res.statusCode=upstream.status;res.setHeader('Content-Type','application/json');res.end(await upstream.text())
  }catch(error){res.statusCode=500;res.end(JSON.stringify({message:error.message}))}})
 }}]})
 try{
  await server.listen();browser=await chromium.launch({headless:true,executablePath:'C:/Program Files/Google/Chrome/Application/chrome.exe',args:['--mute-audio']});const page=await browser.newPage({viewport:{width:1280,height:900}});page.on('pageerror',e=>report.errors.push(e.message))
  await page.goto('http://127.0.0.1:58442/__workflow');await page.getByRole('textbox',{name:'合同消息',exact:true}).waitFor();await page.getByRole('button',{name:'修改履约记录',exact:true}).click();const form=page.getByRole('dialog',{name:'核对并修改履约记录'});await form.locator('.chat-actual-select .el-select').click();await page.getByRole('option',{name:'验收',exact:true}).click();const date=form.locator('.el-date-editor input');await date.fill('2022-10-08');await date.press('Tab');await page.getByRole('textbox',{name:'实际日期依据'}).fill('隔离验收单，受疫情影响于该日验收')
  assert.equal((await call(contract+'/follow-up',undefined,users.seller)).nodes.find(n=>n.id===acceptance.id).actualOn,null);await page.screenshot({path:fileURLToPath(new URL('../真实合同联调-确认前.png',import.meta.url))});await form.getByRole('button',{name:'确认并重算'}).click();await page.getByText('履约记录已保存，相关预计期限已重新计算。',{exact:true}).waitFor();pass('产品对话内打开真实履约表单，确认前无写入，确认后真实Java保存并重算')
  const changed=await call(contract+'/follow-up',undefined,users.seller);assert.equal(changed.nodes.find(n=>n.id===acceptance.id).actualOn,'2022-10-08');const pay=changed.nodes.find(n=>n.kind==='PAYMENT');assert.equal(pay.plannedOn,'2022-10-23');assert.equal(pay.actualOn,null)
  await page.getByRole('button',{name:'合同详情',exact:true}).click();const detail=page.getByRole('dialog',{name:'合同详情',exact:true});await detail.getByRole('article',{name:'合同详情'}).waitFor();await detail.getByRole('tab',{name:'时间节点与验收',exact:false}).click();assert.match(await detail.innerText(),/2022-10-08/);await detail.getByRole('tab',{name:'付款安排',exact:false}).click();assert.match(await detail.innerText(),/2022-10-23/);await page.waitForTimeout(300);await page.screenshot({path:fileURLToPath(new URL('../真实合同联调-重算详情.png',import.meta.url))});await page.getByRole('button',{name:'Close this dialog'}).click();pass('对话详情从真实后端回读新验收日和重算款项，未把预计付款标成实际付款')
  await page.evaluate(()=>__qa.ledger());await page.getByRole('button',{name:'合同详情',exact:true}).click();await detail.getByRole('article',{name:'合同详情'}).waitFor();await detail.getByRole('tab',{name:'时间节点与验收',exact:false}).click();assert.match(await detail.innerText(),/2022-10-08/);await page.getByRole('button',{name:'Close this dialog'}).click();await page.getByRole('button',{name:'打开合同对话',exact:true}).click();await page.getByRole('textbox',{name:'合同消息',exact:true}).waitFor();pass('台账详情与对话详情回读一致；台账重新进入完整对话仍有统一输入框')
  role='outsider';await page.getByRole('button',{name:'修改履约记录',exact:true}).click();await form.getByRole('alert').waitFor();assert.equal(await form.getByRole('button',{name:'确认并重算'}).count(),0);pass('表单打开时真实服务重新裁决权限，权限丢失后不能修改')
  assert.deepEqual(report.errors,[])
 }finally{await browser?.close();await server?.close()}
 report.contractId=id;report.passed=true
})}catch(error){report.error=error.stack;throw error}finally{await writeFile(new URL('../contract-workflow-backend-ui-results.json',import.meta.url),JSON.stringify(report,null,2))}
