"use strict";
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path'),http=require('node:http');
const {randomUUID,randomBytes}=require('node:crypto'),{once}=require('node:events');
const {spawn}=require('node:child_process');
const {native,option}=require('../../2026-11-25/checks/projects-live.cjs');
const {withIsolatedWorkbench}=require('../../../../dev/verify-sop.cjs');
const out=path.resolve(process.env.MAILUO_PROJECT_EVIDENCE || path.join(__dirname,'..')),edgeMode=process.env.MAILUO_QA_MODE==='edges';fs.mkdirSync(out,{recursive:true});
const report={rounds:[],cases:[],screenshots:[],modelRequests:[],limits:['固定模型响应验证 DSH 上下文、传输与失败重试','语音部分仅核对输入框和朗读控件']};
let modelFail=false;
const provider=http.createServer(async(req,res)=>{
  try {
    let body='';for await(const chunk of req)body+=chunk;
    const data=JSON.parse(body),stream=data.stream===true;
    report.modelRequests.push({stream,status:modelFail?503:200,messages:data.messages.map(m=>({role:m.role,content:m.content})),at:new Date().toISOString()});
    if(modelFail){res.writeHead(503,{'Content-Type':'application/json'});res.end('{}');return}
    const last=data.messages.findLast(m=>m.role==='user');
    let contract=false;try{contract=!!JSON.parse(last.content).contract}catch{}
    const content=contract?JSON.stringify({answer:'已读取当前授权资料，项目事实以最新状态为准。',section:null,changes:[]}):'## 项目核对\n\n已读取当前项目状态与授权来源。';
    const common={id:randomUUID(),created:Math.floor(Date.now()/1000),model:data.model};
    const usage={prompt_tokens:80,completion_tokens:30,total_tokens:110};
    if(stream){
      res.writeHead(200,{'Content-Type':'text/event-stream; charset=utf-8','Cache-Control':'no-cache'});
      const frame=(choices,extra={})=>res.write('data: '+JSON.stringify({...common,object:'chat.completion.chunk',choices,...extra})+'\n\n');
      frame([{index:0,delta:{role:'assistant'},finish_reason:null}]);
      frame([{index:0,delta:{content},finish_reason:null}]);
      frame([{index:0,delta:{},finish_reason:'stop'}]);
      if(data.stream_options?.include_usage)frame([],{usage});
      res.end('data: [DONE]\n\n');return;
    }
    res.writeHead(200,{'Content-Type':'application/json'});
    res.end(JSON.stringify({...common,object:'chat.completion',choices:[{index:0,message:{role:'assistant',content},finish_reason:'stop'}],usage}));
  }catch{res.writeHead(500);res.end('{}')}
});
function pass(round,feature,text){report.cases.push({round,feature,text});console.log(`通过 ${round} ${feature} ${text}`)}
async function openMaterialUpload(page) {
  await page.getByRole('tab', {name:'项目知识库', exact:true}).click();
  await page.getByRole('button', {name:'补充项目资料', exact:true}).click();
  await page.getByRole('button', {name:'上传到项目', exact:true}).waitFor();
}
function frame(meta,text){const json=Buffer.from(JSON.stringify(meta)),header=Buffer.alloc(4);header.writeUInt32BE(json.length);return Buffer.concat([header,json,Buffer.isBuffer(text)?text:Buffer.from(text)])}
async function run(){provider.listen(0,'127.0.0.1');await once(provider,'listening');try{await withIsolatedWorkbench(async({request,login,admin,base,scratch,restart,mongoFixture})=>{
 const at=await login(admin),user={username:'collaboration-owner',password:randomBytes(24).toString('hex')},reader={username:'collaboration-reader',password:randomBytes(24).toString('hex')},outsider={username:'collaboration-outsider',password:randomBytes(24).toString('hex')};
 const post=(url,data,token=at,method='POST',expected)=>request(url,{token,data,method,...(expected&&{expected})}),read=async(url,token)=>(await request(url,{token})).json();
 await post('/admin/organizations',{id:'collab-sales',displayName:'项目联调部'});await post('/admin/positions',{id:'collab-position',displayName:'项目经办',organizationId:'collab-sales'});
 for(const person of [user,reader,outsider])await post('/admin/accounts',{...person,personId:person.username,displayName:person.username,profile:{homeOrganizationId:'collab-sales'}});
 for(const person of [user,reader])await post('/admin/appointments',{personId:person.username,positionId:'collab-position',effectiveFrom:'2020-01-01T00:00:00Z'});
 await post('/admin/crm/positions/collab-position',{version:0,capabilities:['CUSTOMER_MAINTAINER']},at,'PUT');
 await post('/admin/access/roles',{id:'collab-manager',name:'项目经办',version:0,enabled:true,permissions:['projects.read','projects.manage','knowledge.read','knowledge.manage','contracts.manage','contracts.original.read']});
 await post('/admin/access/roles',{id:'collab-reader',name:'项目只读',version:0,enabled:true,permissions:['projects.read','knowledge.read']});
 for(const person of [user,reader])await post('/admin/access/grants',{personId:person.username,roleId:person===user?'collab-manager':'collab-reader',scope:'DEPARTMENT',organizationIds:['collab-sales']});
 await post('/admin/content-labels?subjectType=PERSON&subjectId='+user.username,{version:0,labels:['FINANCE','TECHNICAL']},at,'PUT');
 await post('/admin/models/save',{id:'collab-model',name:'上下文联调模型',baseUrl:'http://127.0.0.1:'+provider.address().port+'/v1',model:'qa',apiKey:'fixture-only',enabled:true,version:0,inputPrice:0,outputPrice:0,currency:'CNY',maxOutput:2048});await post('/admin/models/default',{routeId:'collab-model'},at,'PUT');
 await post('/admin/models/allowances',{personId:user.username,routeId:'collab-model',dailyLimit:1000000,enabled:true});
 const token=await login(user),rt=await login(reader),ot=await login(outsider);
 await post('/crm/customers',{id:'collab-customer',name:'巡检联调客户',version:0,organizationId:'collab-sales',enabled:true},token);
 const draft=await(await post('/contracts/intake/working-drafts',{},token)).json();const contract=await(await post('/contracts/intake/working-drafts/'+draft.id+'/register',{version:0,noNumber:false,number:'COLLAB-001',title:'巡检平台开发合同',customerId:'collab-customer',partyA:'巡检联调客户',partyB:'联调技术公司',ourSide:'B',content:null,lifecycle:{status:'UNRECORDED'}},token)).json();
 const intake=await(await post('/contracts/intake/working-drafts',{},token)).json();
 const templates=await read('/projects/templates',token);assert.equal(templates.length,10);assert.ok(templates.every(t=>t.phases.length&&t.knowledgeSections.length));
 let id,chatId,documentId;
 if(edgeMode){
   id=randomUUID();const template=templates.find(t=>t.id==='software-development');const values=Object.fromEntries(template.fields.map(field=>[field.code,field.kind==='DATE'?'2026-11-01':field.kind==='DECIMAL'?'100':field.kind==='SELECT'?field.options[0]:'已核对'+field.label]));
   await post('/projects/'+id,{version:0,name:'边界检查项目',organizationId:'collab-sales',ownerId:user.username,customerId:'collab-customer',templateId:template.id,templateVersion:template.version,status:'ACTIVE',values,required:{},customFields:[]},token,'PUT');
   await post('/projects/'+id+'/contracts/'+contract.id,{version:1,contractRevision:(await read('/projects/'+id+'/contract-candidates',token)).items.find(c=>c.contractId===contract.id).revision,role:'主合同',note:null,confirmed:true},token,'PUT');
 }
 const shot=async(page,name)=>{await page.screenshot({path:path.join(out,name),scale:'css',animations:'disabled'});report.screenshots.push(name)};
 await native(base,scratch,async page=>{
  let stage='登录';const navigate=async hash=>{await page.evaluate(hash=>{location.hash=hash},hash)};
  const input=()=>page.getByRole('textbox',{name:'普通消息',exact:true});
  async function stable(){await page.waitForFunction(()=>!document.querySelector('.mw-composer textarea')?.disabled)}
  async function send(text){await input().fill(text);await page.getByRole('button',{name:'发送',exact:true}).click();await stable();await page.getByRole('heading',{name:'项目核对',exact:true}).last().waitFor({timeout:30000});}
  try{
   await page.locator('#username').fill(user.username);await page.locator('#password').fill(user.password);await page.getByRole('button',{name:'登录',exact:true}).click();await page.locator('#workspace-navigation').waitFor();
   if(edgeMode){await edges(page,navigate,input,send);return;}
   stage='第1轮模板和入口';await page.getByRole('link',{name:'业务',exact:true}).click();assert.equal(await page.locator('.mw-business-nav').getByRole('link',{name:/智能体对话|对话历史/}).count(),0);await page.locator('.mw-business-nav').getByRole('link',{name:'项目管理',exact:true}).click();await page.getByRole('button',{name:'新建项目',exact:true}).click();await page.getByRole('radio').first().waitFor();assert.equal(await page.getByRole('radio').count(),10);
   await page.getByRole('button',{name:'手工填表',exact:true}).click();
   await page.getByRole('radio',{name:/软件开发/}).check();await page.getByRole('button',{name:'使用此模板',exact:true}).click();
   for(const [label,value] of [['项目名称','巡检项目五轮验收'],['项目目标','统一巡检记录'],['范围与边界','试点产线'],['用户与使用场景','巡检员与主管'],['功能范围','资产巡检异常处理'],['验收方式','现场验收'],['已知合同编号','COLLAB-001']])await page.getByRole('textbox',{name:label,exact:true}).fill(value);
   await page.getByRole('button',{name:'保存并启用',exact:true}).click();await page.getByRole('tab',{name:'执行引导',exact:true}).waitFor();await page.getByRole('button',{name:'保存执行进度',exact:true}).waitFor();id=page.url().match(/projects\/([a-f0-9-]+)/)[1];assert.equal(await page.getByRole('tab',{name:'执行引导',exact:true}).getAttribute('aria-selected'),'true');pass(1,'项目模板','十种模板可选，软件项目真实建档后进入执行引导');
   await page.getByRole('tab',{name:'关联合同',exact:true}).click();const row=page.getByRole('row').filter({hasText:'COLLAB-001'});await row.getByRole('button',{name:'核对关联',exact:true}).click();let dialog=page.getByRole('dialog',{name:'确认合同关联',exact:true});assert.equal(await dialog.getByRole('button',{name:'确认关联',exact:true}).isDisabled(),true);await dialog.getByRole('checkbox').locator('xpath=ancestor::label[1]').click();await dialog.getByRole('button',{name:'确认关联',exact:true}).click();await page.getByRole('button',{name:'解除关联',exact:true}).waitFor();pass(1,'合同对照','候选按编号出现，须人工核对才能关联');
   for(let round=1;round<=5;round++){
    stage=`第${round}轮执行`;await page.getByRole('tab',{name:'执行引导',exact:true}).click();await page.getByRole('button',{name:'保存执行进度',exact:true}).waitFor();
    const plan=await read('/projects/'+id+'/execution',token);const step=plan.plan.steps.find(s=>s.state==='TODO');if(step){await page.getByRole('button',{name:new RegExp(step.title)}).first().click();await option(page,'阶段执行状态','已完成');await page.getByLabel('阶段实际完成日期',{exact:true}).fill('2026-11-25');await page.getByRole('textbox',{name:'阶段完成依据',exact:true}).fill(`第${round}轮已核对交付资料`);await page.getByRole('button',{name:'保存执行进度',exact:true}).click();await page.getByText('执行进度已保存',{exact:true}).waitFor();const saved=await read('/projects/'+id+'/execution',token);assert.equal(saved.plan.version,round);assert.ok(saved.progress>plan.progress);pass(round,'执行状态','真实保存完成日期、证据、推进下一阶段');}
    stage=`第${round}轮资料复盘`;await openMaterialUpload(page);await page.getByLabel('选择项目资料文件',{exact:true}).setInputFiles({name:`第${round}轮资料.md`,mimeType:'text/markdown',buffer:Buffer.from(`# 巡检成果${round}\n\n本轮验收资料与问题清单`)});await page.getByRole('textbox',{name:'项目资料标题',exact:true}).fill(`第${round}轮验收资料`);await page.getByRole('textbox',{name:'项目资料摘要',exact:true}).fill(`第${round}轮实测问题已记录`);await page.getByRole('textbox',{name:'项目资料标签',exact:true}).fill('巡检,验收');await page.getByRole('button',{name:'上传到项目',exact:true}).click();const materialRow=page.getByRole('row').filter({hasText:`第${round}轮验收资料`});await materialRow.getByRole('button',{name:'查看摘要',exact:true}).waitFor();await materialRow.getByRole('button',{name:'查看摘要',exact:true}).click();await page.getByRole('heading',{name:`第${round}轮验收资料`,exact:true}).waitFor();await page.keyboard.press('Escape');const docs=await read('/projects/'+id+'/materials',token);assert.equal(docs.length,round);documentId=docs.find(d=>d.title===`第${round}轮验收资料`).id;const original=await request('/projects/'+id+'/materials/'+documentId+'/original',{token});assert.match(await original.text(),new RegExp('巡检成果'+round));pass(round,'历史资料','上传、预览、标签与原件读回一致');
    await page.getByRole('tab',{name:'项目复盘',exact:true}).click();await page.getByRole('textbox',{name:'原定目标与交付',exact:true}).waitFor();for(const label of ['原定目标与交付','实际结果与差异','问题与成因','可复用经验','后续改进行动'])await page.getByRole('textbox',{name:label,exact:true}).fill(`${label}：第${round}轮核对结论`);await page.getByRole('button',{name:'核对并发布复盘',exact:true}).click();await page.getByText('项目复盘已确认发布',{exact:true}).last().waitFor();assert.equal((await read('/projects/'+id+'/retrospective',token)).version,round);pass(round,'项目复盘','五部分发布后真实读回，版本递增');
    stage=`第${round}轮项目对话`;await page.getByRole('button',{name:'进入项目对话',exact:true}).first().click();await input().waitFor();await page.getByRole('button',{name:'语音输入',exact:true}).waitFor();await page.getByRole('button',{name:'添加对话附件',exact:true}).waitFor();await page.getByRole('button',{name:'引用资源',exact:true}).waitFor();assert.equal(await page.locator('.mw-chat-nav').getByRole('link',{name:'合同台账',exact:true}).count(),0);assert.equal(await page.getByRole('checkbox',{name:'把本轮讨论共享到项目',exact:true}).isChecked(),true);
    await page.locator('.mw-composer input[type=file]').setInputFiles({name:`本轮参考${round}.txt`,mimeType:'text/plain',buffer:Buffer.from(`附件标记ROUND-${round}`)});await page.getByText(`本轮参考${round}.txt`,{exact:true}).waitFor();await send(`第${round}轮，请依据当前项目和合同总结下一步`);chatId=page.url().match(/chat\/([a-f0-9-]+)/)[1];const item=await read('/agent/conversations/'+chatId,token);assert.ok(item.turns[0].references.some(r=>r.kind==='PROJECT'));assert.ok(item.turns[0].references.some(r=>r.kind==='CONTRACT'));assert.match(item.turns[0].prompt,new RegExp('ROUND-'+round));const last=report.modelRequests.at(-1);assert.ok(last.messages.some(m=>m.content.includes('执行状态')&&m.content.includes('COLLAB-001')));assert.ok(last.messages.some(m=>m.content.includes('ROUND-'+round)));pass(round,'引用与DSH','发送时包含最新执行状态、关联合同摘要、附件原文及来源记录');
    const shared=await read('/agent/resources/projects/'+id+'/discussion',token);assert.ok(shared.some(n=>n.question.includes('第'+round+'轮')));assert.equal((await read('/agent/resources/projects/'+id+'/discussion',rt)).length,0);pass(round,'共享权限','明确共享成功；无合同权限的项目读者看不到衍生讨论');
    await page.reload();await input().waitFor();await page.getByRole('heading',{name:'项目核对',exact:true}).waitFor();assert.ok((await read('/agent/conversation-organization/GENERAL/'+chatId,token)).projectId===id);pass(round,'持久化与统一输入','重开对话保留 Markdown、项目归属与相同输入框');
    await shot(page,`round-${round}-project-chat.png`);await navigate('/projects/'+id);await page.getByRole('tab',{name:'执行引导',exact:true}).waitFor();
    await shot(page,`round-${round}-project-state.png`);report.rounds.push({round,at:new Date().toISOString()});fs.writeFileSync(path.join(out,'project-collaboration-results.json'),JSON.stringify(report,null,2));
   }
   stage='项目共享讨论界面';await page.getByRole('tab',{name:'共享讨论',exact:true}).click();await page.getByRole('heading',{name:'项目核对',exact:true}).last().waitFor();assert.ok(await page.locator('.project-discussion article').count()>=5);await shot(page,'project-shared-discussion.png');
   stage='五种模板布局和窄屏';for(const width of [1280,1024,850,720,1440]){await page.setViewportSize({width,height:900});await page.waitForFunction(w=>innerWidth===w,width);assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));pass(report.cases.filter(c=>c.feature==='布局').length+1,'布局',`项目页面${width}px无横向溢出`)}await shot(page,'project-discussion-narrow.png');
   stage='侧栏整理归档删除';await navigate('/chat/'+chatId);await input().waitFor();const recent=page.getByRole('navigation',{name:'最近对话',exact:true});const li=recent.locator('li').filter({has:page.getByRole('button',{name:/第5轮/})}).first();await li.hover();await li.getByRole('button',{name:/操作|更多/}).click();await page.getByRole('menuitem',{name:'归档',exact:true}).click();await page.waitForURL(/#\/chat$/);await li.waitFor({state:'hidden'});assert.equal((await read('/agent/conversation-organization/GENERAL/'+chatId,token)).state,'ARCHIVED');pass(1,'会话整理','侧栏行菜单归档成功且离开当前会话');
   await page.locator('.mw-chat-nav').getByRole('link',{name:'会话管理',exact:true}).click();await page.locator('.history-page').waitFor();await option(page,'历史状态','已归档');const historyRow=page.getByRole('row').filter({hasText:'第5轮'});await historyRow.getByRole('button',{name:'移回当前',exact:true}).click();await historyRow.waitFor({state:'hidden'});await option(page,'历史状态','当前对话');await historyRow.getByRole('button',{name:'删除',exact:true}).click();await page.locator('.el-message-box').getByRole('button',{name:'删除',exact:true}).click();await historyRow.waitFor({state:'hidden'});await option(page,'历史状态','已删除');await historyRow.getByRole('button',{name:'恢复',exact:true}).click();await historyRow.waitFor({state:'hidden'});assert.equal((await read('/agent/conversation-organization/GENERAL/'+chatId,token)).state,'ACTIVE');assert.equal((await read('/projects/'+id,token)).project.contracts.length,1);pass(2,'会话整理','归档恢复、删除恢复不删除合同或项目');
   stage='统一三场景输入框';
   for(const [route,host] of [['/chat','.general-chat'],['/chat/contracts/'+intake.id,'[data-presentation="agent"]'],['/chat/contracts/'+contract.id+'/follow-up','.contract-follow-up-page']]){
     await navigate(route);await page.waitForURL(url=>url.hash==='#'+route);
     const composer=page.locator(host).locator('.mw-composer');
     await composer.locator('textarea:not(:disabled)').waitFor();
     for(const name of ['语音输入','添加对话附件','引用资源','朗读方式']){
       const button=composer.getByRole('button',{name,exact:true});await button.waitFor();assert.equal(await button.count(),1);
     }
     pass(3,'统一输入',route+'同一可用组件、麦克风、附件、引用、朗读方式齐全');
   }
   await shot(page,'registered-contract-unified-composer.png');
  }catch(error){report.failedStage=stage;await shot(page,'failure.png');report.pageText=(await page.locator('body').innerText()).slice(-18000);throw error}
 });
 if(edgeMode){report.finishedAt=new Date().toISOString();return;}
 // Service boundary checks complement desktop flows; all writes use isolated databases.
 const execution=await read('/projects/'+id+'/execution',token),change=structuredClone(execution.plan);delete change.projectId;delete change.updatedAt;delete change.updatedBy;
 await post('/projects/'+id+'/execution',{...change,version:0},token,'PUT',[409]);pass(2,'执行异常','并发旧版本被拒绝');
 const invalid=structuredClone(change);invalid.steps[0].evidence=null;await post('/projects/'+id+'/execution',invalid,token,'PUT',[400]);pass(3,'执行异常','已完成阶段缺证据被拒绝');
 const stranger=structuredClone(change);stranger.steps[0].ownerId=outsider.username;await post('/projects/'+id+'/execution',stranger,token,'PUT',[400]);pass(4,'执行权限','不能把阶段转派到不可分配人员');
 await post('/projects/'+id+'/execution',change,rt,'PUT',[403]);await request('/projects/'+id,{token:ot,expected:[404]});pass(5,'项目权限','只读不能保存，无项目权限不可读取');
 const review=await read('/projects/'+id+'/retrospective',token);await post('/projects/'+id+'/retrospective',{...review,version:0},token,'PUT',[409]);await post('/projects/'+id+'/retrospective',{version:review.version,published:true,documentIds:[]},token,'PUT',[400]);pass(2,'复盘异常','并发覆盖及空白发布被拒绝');
 const metadata={filename:'坏文件.pdf',title:'坏文件',section:(await read('/projects/'+id+'/knowledge-space',token)).sections[0].code,tags:[]};await request('/projects/'+id+'/materials',{token,bytes:frame(metadata,'not-pdf'),expected:[400]});const fallback=await(await request('/projects/'+id+'/materials',{token,bytes:frame({...metadata,summary:'手工核对的扫描资料摘要'},'not-pdf')})).json();assert.ok(fallback.extractionNote);await request('/projects/'+id+'/materials/'+documentId+'/original',{token:ot,expected:[404]});pass(2,'资料异常','不能提取时要求人工摘要，保留提取说明；无权者不能取原件');
 const search=await read('/agent/resources?q=巡检&kind=PROJECT&limit=10',token);assert.ok(search.items.some(x=>x.reference.id===id));assert.equal('text'in search.items[0],false);const before=Date.now();await read('/agent/resources?q=验收',token);report.searchLatencyMs=Date.now()-before;const denied=await(await post('/agent/resources/resolve',{references:[{kind:'PROJECT',id}]},ot)).json();assert.equal(denied.resources.length,0);assert.equal(denied.unavailable.length,1);pass(3,'综合搜索','搜索只含标签，未授权解析不返回摘要');
 const share={id:randomUUID(),question:'独立共享',answer:'共享答案',references:[{kind:'PROJECT',id}]};await post('/agent/resources/projects/'+id+'/discussion',share,token);await post('/agent/resources/projects/'+id+'/discussion',share,token);await post('/agent/resources/projects/'+id+'/discussion',{...share,answer:'篡改'},token,'POST',[409]);pass(4,'共享异常','重复提交幂等，同编号不同内容被拒绝');
 await post('/agent/resources/projects/'+id+'/discussion',{...share,id:randomUUID(),references:[]},token,'POST',[400]);pass(5,'共享边界','未明确引用目标项目不能共享');
 report.projectId=id;report.finishedAt=new Date().toISOString();
 async function edges(page,navigate,input,send){
   // Round 1: historical projects and state rules in the real execution editor.
   await navigate('/projects/'+id);await page.getByRole('tab',{name:'执行引导',exact:true}).click();await page.getByRole('button',{name:'保存执行进度',exact:true}).waitFor();
   const v=await read('/projects/'+id,token);await post('/projects/'+id,{...v.project.information,version:v.project.version,name:'独立乙项目',customerId:null,values:{...v.project.information.values,contractNumber:''}},token,'PUT');assert.equal((await read('/projects/'+id+'/contract-candidates',token)).items.length,0);await page.getByRole('tab',{name:'关联合同',exact:true}).click();await page.getByRole('cell',{name:/巡检平台开发合同/}).waitFor();pass(1,'已关联合同名称','没有候选匹配时，已确认关系仍显示真实合同名称及核对版本');const oldContract=await read('/contracts/'+contract.id+'/draft',token);mongoFixture('db.contract_register.updateOne({_id:'+JSON.stringify(contract.id)+'},{$inc:{"draft.revision":1}})');await page.reload();await page.getByRole('tab',{name:'关联合同',exact:true}).click();await page.getByText(/合同已更新，请重新核对/).waitFor();await page.getByRole('button',{name:'重新核对',exact:true}).click();const recheckDialog=page.getByRole('dialog',{name:'确认合同关联',exact:true});await recheckDialog.getByRole('checkbox').locator('xpath=ancestor::label[1]').click();await recheckDialog.getByRole('button',{name:'确认关联',exact:true}).click();await recheckDialog.waitFor({state:'hidden'});assert.equal((await read('/projects/'+id,token)).project.contracts[0].revision,oldContract.contract.revision+1);pass(3,'合同更新复核','隔离库模拟上游资料更新后提示复核；人工确认写回新版本');await page.getByRole('tab',{name:'执行引导',exact:true}).click();const plan=await read('/projects/'+id+'/execution',token);await page.getByRole('button',{name:new RegExp(plan.plan.steps[2].title)}).click();await option(page,'阶段执行状态','进行中');await page.getByRole('button',{name:'保存执行进度',exact:true}).click();await page.getByRole('alert').filter({hasText:'请先处理前面的阶段'}).waitFor();assert.equal((await read('/projects/'+id+'/execution',token)).plan.version,0);
   await page.getByRole('checkbox',{name:'补录过往项目',exact:true}).locator('xpath=ancestor::label[1]').click();await page.getByRole('button',{name:'保存执行进度',exact:true}).click();await page.getByText('执行进度已保存',{exact:true}).waitFor();assert.equal((await read('/projects/'+id+'/execution',token)).plan.historical,true);pass(1,'历史项目逻辑','顺序拦截在界面呈现；历史补录允许非顺序事实，失败不写入');const today=await page.evaluate(()=>{const parts=Object.fromEntries(new Intl.DateTimeFormat('en',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(new Date()).map(p=>[p.type,p.value]));return parts.year+'-'+parts.month+'-'+parts.day});await page.getByRole('button',{name:new RegExp(plan.plan.steps[2].title)}).click();await option(page,'阶段执行状态','已完成');await page.getByLabel('阶段实际完成日期',{exact:true}).fill(today);await page.getByRole('textbox',{name:'阶段完成依据',exact:true}).fill('按公司业务时区核对今日已完成');await page.getByRole('button',{name:'保存执行进度',exact:true}).click();await page.waitForFunction(()=>!document.querySelector('.project-execution .admin-toolbar-actions .el-button--primary')?.classList.contains('is-loading'));assert.equal((await read('/projects/'+id+'/execution',token)).plan.steps[2].completedOn,today);pass(3,'实际日期边界','公司时区的今天可保存，凌晨不按UTC误判未来');
   // Round 2: malformed files and retrospective publishing failures keep the form.
   await openMaterialUpload(page);await page.getByLabel('选择项目资料文件',{exact:true}).setInputFiles({name:'扫描记录.pdf',mimeType:'application/pdf',buffer:Buffer.from('broken')});await page.getByRole('button',{name:'上传到项目',exact:true}).click();await page.getByRole('alert').filter({hasText:'人工摘要'}).waitFor();assert.equal((await read('/projects/'+id+'/materials',token)).length,0);await page.getByRole('textbox',{name:'项目资料摘要',exact:true}).fill('已人工核对的历史资料');await page.getByRole('button',{name:'上传到项目',exact:true}).click();await page.getByRole('row').filter({hasText:'扫描记录'}).getByRole('button',{name:'查看摘要',exact:true}).waitFor();
   documentId=(await read('/projects/'+id+'/materials',token))[0].id;await page.getByRole('tab',{name:'项目复盘',exact:true}).click();await page.getByRole('button',{name:'核对并发布复盘',exact:true}).click();await page.getByRole('alert').filter({hasText:'补齐必要内容'}).waitFor();await page.getByRole('textbox',{name:'原定目标与交付',exact:true}).fill('部分复盘先保存');await page.getByRole('button',{name:'保存复盘',exact:true}).click();await page.getByText('复盘内容已保存',{exact:true}).waitFor();pass(2,'资料复盘恢复','损坏文件未伪造提取；补摘要后保留原件，复盘未齐不能发布但可保存');
   // Round 3: composite search and current-source preview never navigate out of chat.
   await page.getByRole('button',{name:'进入项目对话',exact:true}).first().click();await input().waitFor();await page.getByRole('button',{name:'引用资源',exact:true}).click();const picker=page.getByRole('dialog',{name:'引用资源',exact:true});await picker.getByRole('textbox',{name:'综合搜索资源',exact:true}).fill('扫描记录');await picker.getByRole('row').filter({hasText:'扫描记录'}).getByRole('button',{name:'引用',exact:true}).click();await send('结合扫描记录和项目讨论历史差异');chatId=page.url().match(/chat\/([a-f0-9-]+)/)[1];await page.getByRole('button',{name:/引用来源/}).click();const sources=page.getByRole('dialog',{name:'本轮引用来源',exact:true});await sources.getByRole('button',{name:/扫描记录/}).click();await sources.getByText(/已人工核对的历史资料/).waitFor();assert.ok(page.url().includes('/chat/'));await page.keyboard.press('Escape');pass(3,'引用来源界面','综合搜索资料标签、选择引用、重新读取来源摘要都留在对话');
   // Round 4: failed model calls preserve both typed text and attachment chips.
   modelFail=true;await page.locator('.mw-composer input[type=file]').setInputFiles({name:'失败保留.txt',mimeType:'text/plain',buffer:Buffer.from('失败后附件仍保留')});await input().fill('失败后仍需保留的消息');await page.getByRole('button',{name:'发送',exact:true}).click();await page.getByRole('alert').filter({hasText:/不可用|失败|响应|服务|未完成/}).last().waitFor({timeout:45000});await page.waitForFunction(()=>!document.querySelector('.mw-composer textarea').disabled);assert.equal(await input().inputValue(),'失败后仍需保留的消息');await page.getByText('失败保留.txt',{exact:true}).waitFor();modelFail=false;await page.getByRole('button',{name:'发送',exact:true}).click();await page.waitForFunction(()=>!document.querySelector('.mw-composer textarea').disabled);await page.getByRole('heading',{name:'项目核对',exact:true}).last().waitFor();assert.equal((await read('/agent/conversations/'+chatId,token)).turns.length,2);pass(4,'发送失败恢复','模型503后文字和附件保留，重试只写入一条成功消息');
   const version=(await read("/projects/"+id,token)).project.version;const revision=(await (await post("/agent/resources/labels",{references:[{kind:"CONTRACT",id:contract.id}]},token)).json())[0].version;const link={version,contractRevision:revision,role:"主合同",note:null,confirmed:true};await post("/projects/"+id+"/contracts/"+contract.id,{...link,confirmed:false},token,"PUT",[400]);await post("/projects/"+id+"/contracts/"+contract.id,{...link,version:0},token,"PUT",[409]);await post("/projects/"+id+"/contracts/"+contract.id,{...link,contractRevision:revision-1},token,"PUT",[409]);await post("/projects/"+id+"/contracts/"+contract.id,link,rt,"PUT",[403]);await post("/projects/"+id+"/contracts/"+contract.id,link,ot,"PUT",[404]);pass(4,"合同关联边界","未经确认、过期项目、过期合同、只读和跨范围五种写入均被拒绝");
   // Round 5: revoke a real source, then verify inherited provenance and shared context.
   await post('/agent/conversation-organization/GENERAL/'+chatId,{version:(await read('/agent/conversation-organization/GENERAL/'+chatId,token)).version,category:'复盘核对',projectId:id,state:'ACTIVE'},token,'PUT');
   await post('/admin/access/roles',{id:'collab-manager',name:'项目经办',version:1,enabled:true,permissions:['projects.read','projects.manage','knowledge.read','knowledge.manage']});
   const before=(await read('/agent/conversations/'+chatId,token)).turns.length;assert.equal(before,0);assert.equal((await read('/agent/conversations/'+chatId,token)).hiddenTurns,2);assert.equal((await read('/agent/resources/projects/'+id+'/discussion',token)).length,0);await page.reload();await input().waitFor();assert.equal(await page.getByRole('heading',{name:'项目核对',exact:true}).count(),0);pass(5,'来源撤权','撤掉合同权限后原轮次和承接历史的下一轮都从服务返回中过滤，共享讨论同样隐藏');
   await page.getByText(/有 2 轮对话引用的资料目前不可访问/).waitFor();await shot(page,'edge-revoked-source.png');await navigate('/projects/'+id);await page.getByRole('button',{name:'进入项目对话',exact:true}).first().click();await input().waitFor();await page.getByRole('checkbox',{name:'把本轮讨论共享到项目',exact:true}).locator('xpath=ancestor::label[1]').click();await send('项目中的私人讨论');const privateId=page.url().match(/chat\/([a-f0-9-]+)/)[1];assert.equal((await read('/agent/conversation-organization/GENERAL/'+privateId,token)).projectId,id);assert.equal((await read('/agent/resources/projects/'+id+'/discussion',token)).length,0);pass(5,'私人项目对话','取消共享后仍归属项目，内容不进入共享讨论');await shot(page,'edge-private-project-chat.png');
   // Template and sidebar checks across independent scopes and dimensions.
   for(const [index,template] of templates.filter(t=>['general','software-development','construction','professional-service','operations-service'].includes(t.id)).entries()){
    const projectId=randomUUID();await post('/projects/'+projectId,{version:0,name:template.name+'补录',organizationId:'collab-sales',ownerId:user.username,customerId:null,templateId:template.id,templateVersion:template.version,status:'DRAFT',values:{},required:{},customFields:[]},token,'PUT');await navigate('/projects/'+projectId);await page.getByRole('tab',{name:'执行引导',exact:true}).click();await page.getByRole('button',{name:'保存执行进度',exact:true}).waitFor();assert.equal(await page.locator('.execution-steps li').count(),template.phases.length);await page.setViewportSize({width:[1280,1024,850,720,1440][index],height:900});assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));await shot(page,'edge-template-'+template.id+'.png');pass(index+1,'模板布局',template.name+'阶段与模板对应，宽窄屏可用');
   }
 }
 });}finally{await new Promise(resolve=>provider.close(resolve));fs.writeFileSync(path.join(out,edgeMode?'project-edge-results.json':'project-collaboration-results.json'),JSON.stringify(report,null,2))}}
async function verify(){
  // WSL can suspend the isolated Docker databases between UI actions. Hold one stdin-bound command for this run.
  const keepAlive=spawn('wsl.exe',['-d',process.env.MAILUO_QA_DISTRO || 'MailuoDev','--exec','cat'],{
    windowsHide:true,stdio:['pipe','ignore','ignore'],
  });
  const finished=once(keepAlive,'close');
  try{await once(keepAlive,'spawn');await run()}
  finally{keepAlive.stdin.end();await finished}
}
verify().catch(error=>{console.error(error.stack);process.exitCode=1});











