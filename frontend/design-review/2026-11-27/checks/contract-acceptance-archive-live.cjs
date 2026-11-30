'use strict';
// node contract-acceptance-archive-live.cjs [isolated-JAR] [baseline|final]
// Baseline uses the pre-change Vue bundle from MAILUO_FULFILLMENT_BASELINE_DIST.
// MAILUO_FULFILLMENT_MODEL_URL selects a real loopback OpenAI-compatible /v1 API.
// MAILUO_FULFILLMENT_QA_OUTPUT may override the evidence directory.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const { once } = require('node:events');
const { createHash, randomUUID, randomBytes } = require('node:crypto');
const { setTimeout: delay } = require('node:timers/promises');
const { native } = require('../../2026-11-25/checks/projects-live.cjs');
const { withIsolatedWorkbench } = require('../../../../dev/verify-sop.cjs');
const root = path.resolve(__dirname, '../../../..');
const mode = process.argv[3] || 'final';
assert.ok(['final', 'baseline'].includes(mode));
const baseline = mode === 'baseline';
const localModel = process.env.MAILUO_FULFILLMENT_MODEL_URL;
if(localModel) assert.equal(new URL(localModel).hostname,'127.0.0.1','真实模型夹具仅接受本地回环服务');
const out = path.resolve(process.env.MAILUO_FULFILLMENT_QA_OUTPUT || path.join(root, 'acceptance/product-report/2026-11-27/fulfillment',localModel?'local-model':mode));
const jar = path.resolve(process.argv[2] || path.join(root, 'backend/target/mailuo-workbench-0.1.0-SNAPSHOT.jar'));
const exe = path.resolve(process.env.MAILUO_UI_CLIENT || path.join(root, 'frontend/src-tauri/target/debug/mailuo-workbench-desktop.exe'));
const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const formTitle = '核对并修改履约记录';
const contractName = '青岚巡检交付合同';
const projectName = '青岚巡检交付项目';
const contractNumber = 'QL-JF-2026-09';
const paymentLabel = '验收款 · 65%';
const question = '双方于2026年11月10日签署验收单，请更新实际验收日期。';
const actual = '2026-11-10', deadline = '2026-11-25';
const fileName = '青岚巡检现场验收单.txt';
const materialSummary = '2026年11月10日双方完成现场验收，签字单归入项目交付档案。';
const fileBytes = Buffer.from('青岚巡检交付项目\n现场验收记录 QL-YS-1110\n设备巡检、异常闭环和资料交接三项现场核对完成。\n签署日期 2026-11-10\n');
const report = { mode, started: new Date().toISOString(), status: 'running', checks: [], steps: [], screenshots: [], model: { protocol: '本机固定模型返回一个 record_actual 建议；Java、桌面 IPC、DSH、工作库和文件存储为真实实现', calls: 0 } };
if(localModel) report.model={protocol:'本地 llama.cpp 的实际 Chat Completions，响应原样转发；Java、桌面 IPC、DSH、工作库和文件存储为真实实现',url:localModel,calls:0,responses:[]};
fs.mkdirSync(out, {recursive: true});
const persist = () => fs.writeFileSync(path.join(out, 'result.json'), JSON.stringify(report, null, 2) + '\n');
const check = text => { report.checks.push(text); console.log(text); persist(); };
let stage = '建立隔离数据';
function modelServer() {
  const server = http.createServer(async (req, res) => {
    try {
      let body = '';
      for await (const chunk of req) body += chunk;
      const payload = JSON.parse(body);
      assert.match(JSON.stringify(payload.messages), /签署验收单/);
      assert.ok(report.fixture.acceptanceId);
      report.model.calls += 1;
      if(localModel) {
        const started=Date.now(), modelUrl=localModel.replace(/\/$/,'')+'/chat/completions';
        const upstream=await fetch(modelUrl,{method:'POST',headers:{'content-type':'application/json'},body,signal:AbortSignal.timeout(120000)});
        const type=upstream.headers.get('content-type')||'application/json';
        const chunks=[];
        res.writeHead(upstream.status,{'Content-Type':type});
        for await(const chunk of upstream.body){chunks.push(chunk);res.write(chunk);}
        res.end();
        const text=Buffer.concat(chunks).toString('utf8');
        const record={httpStatus:upstream.status,elapsedMs:Date.now()-started,format:type};
        if(upstream.ok && type.includes('text/event-stream')) {
          const frames=text.split(/\r?\n/).filter(s=>s.startsWith('data:')&&!s.includes('[DONE]')).map(s=>JSON.parse(s.slice(5)));
          record.model=frames[0]?.model;
          record.content=frames.map(s=>s.choices?.[0]?.delta?.content||'').join('');
          record.reason=frames.map(s=>s.choices?.[0]?.finish_reason).filter(Boolean).at(-1);
        } else if(upstream.ok) {
          const data=JSON.parse(text);
          Object.assign(record,{model:data.model,reason:data.choices?.[0]?.finish_reason,content:data.choices?.[0]?.message?.content});
        } else record.upstreamError=text.slice(0,400);
        report.model.responses.push(record);persist();
        return;
      }
      const response = { answer: '请核对验收单上的日期和依据，再确认保存。', changes: [],
        actions: [{ type: 'record_actual', nodeId: report.fixture.acceptanceId, date: actual }] };
      res.writeHead(200, {'Content-Type':'application/json'}).end(JSON.stringify({
        id: randomUUID(), object: 'chat.completion', model:'qa-contract', choices: [{ index:0, message:{role:'assistant',content:JSON.stringify(response)}, finish_reason:'stop'}],
        usage:{prompt_tokens:80,completion_tokens:32,total_tokens:112}
      }));
    } catch (error) {
      report.model.error = error.message;persist();
      if(!res.headersSent)res.writeHead(500);
      res.end();
    }
  });
  return server;
}
async function seed({base, request, admin, login}, provider) {
  const adminToken = await login(admin);
  const write = async (route, data, token = adminToken, method = 'POST') => {
    const body = await (await request(route, {data, token, method})).text();
    return body ? JSON.parse(body) : undefined;
  };
  const org = 'fulfillment-qa-org', pos = 'fulfillment-qa-position';
  const owner = {username: 'qa-fulfill-' + randomUUID().slice(0,8),password: randomBytes(26).toString('hex')};
  await write('/admin/organizations', {id:org,displayName:'项目交付部'});
  await write('/admin/positions', {id:pos,displayName:'项目经办',organizationId:org});
  await write('/admin/crm/positions/'+pos,{version:0,capabilities:['CUSTOMER_MAINTAINER']},adminToken,'PUT');
  await write('/admin/accounts',{...owner,personId:owner.username,displayName:'林嘉',profile:{homeOrganizationId:org}});
  await write('/admin/appointments',{personId:owner.username,positionId:pos,effectiveFrom:'2020-01-01T00:00:00Z'});
  const permissions=['contracts.manage','contracts.original.read','contracts.finance.read','projects.read','projects.manage','knowledge.read','knowledge.manage'];
  const role={id:'fulfillment-handler',name:'合同与项目经办',version:0,enabled:true,permissions};
  await write('/admin/access/roles',role);
  await write('/admin/access/grants',{personId:owner.username,roleId:'fulfillment-handler',scope:'DEPARTMENT',organizationIds:[org]});
  await write('/admin/content-labels?subjectType=PERSON&subjectId='+owner.username,{version:0,labels:['FINANCE','TECHNICAL']},adminToken,'PUT');
  await write('/admin/models/save',{id:'fulfillment-model',name:'验收演练模型',baseUrl:provider+'/v1',model:'qa-contract',apiKey:'fixture-only',enabled:true,version:0,inputPrice:0,outputPrice:0,currency:'CNY',maxOutput:2048});
  await write('/admin/models/default',{routeId:'fulfillment-model'},adminToken,'PUT');
  await write('/admin/models/allowances',{personId:owner.username,routeId:'fulfillment-model',dailyLimit:1000000,enabled:true});
  const token = await login(owner);
  const read = async route => (await request(route,{token})).json();
  const customerId = 'ql-customer';
  await write('/crm/customers',{id:customerId,name:'青岚制造',organizationId:org,version:0,enabled:true},token);
  const draft = await write('/contracts/intake/working-drafts',{},token);
  const receipt = await write('/contracts/intake/working-drafts/'+draft.id+'/register',{version:draft.version,number:contractNumber,noNumber:false,title:contractName,customerId,partyA:'青岚制造',partyB:'巡检技术服务中心',ourSide:'B',
    content:{summary:'交付现场巡检平台并完成验收。',amount:'120000',currency:'CNY',amountSource:'合同第二条',technicalExcerpt:'现场巡检与交付验收',technicalSource:'合同第三条',milestones:[{text:'验收',due:'交付后15个工作日内',source:'合同第五条'}],payments:[{text:paymentLabel,due:'验收合格后15天内',source:'合同第六条'}]},
    lifecycle:{signedOn:'2026-09-01',status:'IN_PROGRESS',effectiveOn:'2026-09-01',note:'启动项目交付'}},token);
  const contractPath = '/contracts/'+receipt.id;
  const plan = () => read(contractPath+'/follow-up');
  const original = await plan(), acceptance = original.nodes.find(n=>n.label==='验收'), payment = original.nodes.find(n=>n.label===paymentLabel);
  assert.ok(acceptance.canEditActual && payment.canEditActual);
  assert.equal(acceptance.actualOn,null); assert.equal(payment.actualOn,null);
  const template = (await read('/projects/templates')).find(t=>t.id==='software-development');
  const createProject = async (name, linked) => {
    const id=randomUUID(), route='/projects/'+id;
    const p=await write(route,{version:0,name,organizationId:org,ownerId:owner.username,customerId,templateId:template.id,templateVersion:template.version,status:'ACTIVE',values:{},required:Object.fromEntries(template.fields.map(f=>[f.code,false])),customFields:[]},token,'PUT');
    if(linked) await write(route+'/contracts/'+receipt.id,{version:p.project.version,contractRevision:original.contract.revision,role:'主合同',confirmed:true},token,'PUT');
    return id;
  };
  const projectId=await createProject(projectName,true);
  const unrelatedId=await createProject('青岚巡检二期预研',false);
  const materialPath='/projects/'+projectId+'/materials';
  const section=(await read('/projects/'+projectId+'/knowledge-space')).sections.find(s=>s.code==='closure');
  assert.ok(section);
  report.fixture={contractName,contractId:receipt.id,projectName,projectId,sameCustomerUnlinkedProject:unrelatedId,acceptanceId:acceptance.id,paymentId:payment.id,section,javaUrl:base,spoofedBusinessCalls:0};
  report.beforeNodes = [acceptance,payment];
  persist();
  return {owner,plan,payment,acceptance,projectId,materialPath,section,token,read,unrelatedId,contractPath,
    linkSecond: async () => {
      const path = '/projects/'+unrelatedId, p=(await read(path)).project;
      return write(path+'/contracts/'+receipt.id,{version:p.version,contractRevision:(await plan()).contract.revision,role:'协作项目',confirmed:true},token,'PUT');
    },
    unlinkSecond: async () => {
      const path='/projects/'+unrelatedId, p=(await read(path)).project;
      return request(path+'/contracts/'+receipt.id+'?version='+p.version,{token,method:'DELETE'});
    },
    unlinkPrimary: async () => {
      const path='/projects/'+projectId, p=(await read(path)).project;
      return request(path+'/contracts/'+receipt.id+'?version='+p.version,{token,method:'DELETE'});
    },
    createProjectReader:async()=>{
      const reader={username:'qa-project-reader-'+randomUUID().slice(0,8),password:randomBytes(24).toString('hex')};
      await write('/admin/accounts',{...reader,personId:reader.username,displayName:'陈平',profile:{homeOrganizationId:org}});
      await write('/admin/appointments',{personId:reader.username,positionId:pos,effectiveFrom:'2020-01-01T00:00:00Z'});
      await write('/admin/access/roles',{id:'project-doc-reader',name:'项目资料阅读',version:0,enabled:true,permissions:['projects.read','knowledge.read']});
      await write('/admin/access/grants',{personId:reader.username,roleId:'project-doc-reader',scope:'DEPARTMENT',organizationIds:[org]});
      return {...reader,token:await login(reader)};
    },
    revokeUpload: async () => {
      const roles=await (await request('/admin/access/roles',{token:adminToken})).json();
      const current=roles.find(r=>r.id===role.id);assert.ok(current);
      await write('/admin/access/roles',{...role,version:current.version,permissions:permissions.filter(p=>p!=='knowledge.manage')});
    }};
}
async function frozenVue(page) {
  const dir = fs.realpathSync(process.env.MAILUO_FULFILLMENT_BASELINE_DIST);
  const types={'.html':'text/html','.js':'text/javascript','.css':'text/css','.woff2':'font/woff2','.svg':'image/svg+xml'};
  await page.route('http://127.0.0.1:1420/**',async route=>{
    const uri = decodeURIComponent(new URL(route.request().url()).pathname);
    const file = path.resolve(dir, '.'+(uri==='/'?'/index.html':uri));
    if(!file.startsWith(dir+path.sep)||!fs.existsSync(file))return route.fulfill({status:404,body:''});
    await route.fulfill({path:file,contentType:types[path.extname(file)]||'application/octet-stream'});
  });
  report.frozenAssets=Object.fromEntries(fs.readdirSync(path.join(dir,'assets')).filter(s=>/^(ContractFollowUpPage|ContractIntakePage|ProjectPage|index)-.*\.js$/.test(s)).map(s=>[s,sha(fs.readFileSync(path.join(dir,'assets',s)))]));
  await page.reload();
}
async function runClient(wb, f) {
  await native(wb.base,wb.scratch,async page=>{
    const exact = name=>({name,exact:true});
    const btn = (name, scope=page)=>scope.getByRole('button',exact(name));
    const link = (name, scope=page)=>scope.getByRole('link',exact(name));
    const editor = page.getByRole('dialog',exact(formTitle));
    const row = name => page.getByRole('row').filter({hasText:name});
    const step = text=>{ report.steps.push({text,url:page.url()}); persist(); };
    const shot=async(name,desc)=>{
      await page.evaluate(()=>document.fonts.ready);
      await page.screenshot({path:path.join(out,name+'.png'),scale:'css',animations:'disabled'});
      report.screenshots.push({file:name+'.png',purpose:desc,url:page.url(),sha256:sha(fs.readFileSync(path.join(out,name+'.png')))});
      persist();
    };
    try {
      await page.setViewportSize({width:1200,height:820});
      if(baseline)await frozenVue(page);
      await page.locator('#username').fill(f.owner.username);
      await page.locator('#password').fill(f.owner.password);
      await btn('登录').click();
      await page.locator('#workspace-navigation').waitFor();
      await link('业务').click();
      await link('合同台账',page.locator('.mw-business-nav')).click();
      await btn('打开合同对话',row(contractName)).click();
      const textbox=page.getByRole('textbox',exact('合同消息'));
      await textbox.waitFor();
      await page.waitForFunction(()=>document.querySelector('textarea[aria-label="合同消息"]')?.disabled===false);
      await btn('朗读方式').click();
      const auto=page.getByRole('menuitem',{name:/随回复朗读/});
      if((await auto.textContent()).includes('✓'))await auto.click(); else await page.keyboard.press('Escape');
      step('业务 → 合同台账 → 青岚巡检交付合同 → 打开合同对话');
      await shot('01-contract-entry','合同对话首次打开，尚未登记实际日期');
      if(!baseline) await testEntry(page,editor,f,step,shot);
      stage='经实际对话提出更新';
      await textbox.fill(question);
      await btn('发送').click();
      await editor.waitFor({timeout:localModel?125000:30000});
      assert.equal(await editor.locator('.el-date-editor input').inputValue(),actual);
      assert.match(await editor.getByRole('textbox',exact('实际日期依据')).inputValue(),/双方.*签署验收单/);
      assert.equal((await f.plan()).nodes.find(n=>n.id===f.acceptance.id).actualOn,null);
      step('发送原话，核对 DSH 建议预填的实际日期和依据，确认前服务端仍为空');
      await shot('02-acceptance-proposal','核对日期、原话和影响的款项，尚未保存');
      await btn('确认并重算',editor).click();
      await editor.waitFor({state:'hidden'});
      const updated=await f.plan(), acceptance=updated.nodes.find(n=>n.id===f.acceptance.id),payment=updated.nodes.find(n=>n.id===f.payment.id);
      assert.equal(acceptance.actualOn,actual); assert.equal(payment.plannedOn,deadline); assert.equal(payment.actualOn,null);
      report.afterNodes=[acceptance,payment];
      check('真实消息触发预填建议；确认后 Java 保存验收日 11-10，验收款期限重算到 11-25，实际付款仍为空');
      if(baseline){
        await page.getByText('履约记录已保存，相关预计期限已重新计算。',{exact:true}).waitFor();
        assert.equal(await btn('归档验收材料').count(),0);
        await shot('03-after-confirm','旧流程仅显示保存提示，未列实际日或重算款项');
        await btn('合同详情').click(); const detail=page.getByRole('dialog',exact('合同详情'));
        await detail.getByRole('tab',{name:/付款安排/}).click();
        await detail.getByText(deadline,{exact:true}).first().waitFor();
        assert.match(await detail.getByRole('tabpanel').filter({hasText:paymentLabel}).innerText(),/实际日期\s*待补填/);
        step('确认后打开合同详情 → 付款安排，核对重算期限和空的实际付款日');
        await shot('04-payment-detail','旧流程须打开合同详情并切换至付款安排');
        await page.keyboard.press('Escape');
        await detail.waitFor({state:'hidden'});
        await link('业务').click();
        await link('项目管理',page.locator('.mw-business-nav')).click();
        await btn(projectName).click();
        await page.getByRole('tab',exact('关联合同')).click();
        await page.getByText(contractName,{exact:true}).first().waitFor();
        step('业务 → 项目管理 → 选择项目 → 关联合同核对目标');
        await shot('05-manual-project','旧流程须在项目内核对关联合同');
        await page.getByRole('tab',exact('项目知识库')).click();
        await page.getByRole('navigation',exact('知识分区')).getByRole('button',{name:new RegExp(f.section.name)}).click();
        await btn('补充项目资料').click();
        step('项目知识库 → 验收与复盘 → 补充项目资料');
      } else {
        await testReceiptAndOpen(page,f,stage=>step(stage),shot);
      }
      stage='上传及下载项目原件';
      const picker=page.getByLabel('选择项目资料文件',{exact:true});
      await picker.waitFor();
      const projectUrl=page.url(); assert.ok(projectUrl.includes(f.projectId));
      const select=page.getByRole('combobox',exact('资料知识分区')).locator('xpath=ancestor::div[contains(@class,"el-select__wrapper")][1]');
      assert.match(await select.innerText(),new RegExp(f.section.name));
      fs.writeFileSync(path.join(wb.scratch,fileName),fileBytes);
      await picker.setInputFiles(path.join(wb.scratch,fileName));
      const title=fileName.replace(/\.txt$/,'');
      assert.equal(await page.getByRole('textbox',exact('项目资料标题')).inputValue(),title);
      await page.getByRole('textbox',exact('项目资料摘要')).fill(materialSummary);
      await page.getByRole('textbox',exact('项目资料标签')).fill('验收,签字单');
      assert.deepEqual(await f.read(f.materialPath),[]);
      await shot('06-archive-form','目标项目、验收分区、原件与人工摘要，提交前未写入');
      await btn('上传到项目').click();
      await row(title).waitFor();
      const records=await f.read(f.materialPath);
      assert.equal(records.length,1); const stored=records[0];
      assert.equal(stored.section,f.section.code); assert.equal(stored.summary,materialSummary);
      if(!baseline){
        const storedSource=wb.mongoFixture('JSON.parse(db.project_knowledge_documents.findOne({_id:'+JSON.stringify(stored.id)+'}).data).sourceContractId');
        assert.equal(storedSource,report.fixture.contractId);
        report.storedSourceContract=storedSource;
      }
      assert.deepEqual(await f.read('/projects/'+f.unrelatedId+'/materials'),[]);
      await btn('查看摘要',row(title)).click();
      const preview=page.getByRole('dialog',exact('项目资料'));
      await preview.getByText(materialSummary,{exact:true}).waitFor();
      await preview.getByText(/设备巡检、异常闭环和资料交接三项现场核对完成/).waitFor();
      if(!baseline){
        await preview.getByText('来源合同 · '+contractNumber+' '+contractName,{exact:true}).waitFor();
        const detail=await f.read(f.materialPath+'/'+stored.id);
        assert.equal(detail.sourceContract.id,report.fixture.contractId);
        assert.equal(detail.sourceContract.number,contractNumber);
        assert.equal(detail.sourceContract.title,contractName);
        report.authorizedSource=detail.sourceContract;
      }
      await shot('07-archive-detail','已归入验收分区的原件、人工摘要和正文节选');
      const downloadDir=path.join(wb.scratch,'downloads');fs.mkdirSync(downloadDir);
      const cdp=await page.context().newCDPSession(page);
      try {
        await cdp.send('Browser.setDownloadBehavior',{behavior:'allow',downloadPath:downloadDir});
        await btn('下载原件',preview).click();
        const downloaded=path.join(downloadDir,fileName);
        for(let i=0;i<150&&!fs.existsSync(downloaded);i++)await delay(100);
        const fromUi=sha(fs.readFileSync(downloaded));
        const originalUrl=f.materialPath+'/'+stored.id+'/original';
        const fromApi=sha(Buffer.from(await(await wb.request(originalUrl,{token:f.token})).arrayBuffer()));
        assert.equal(fromUi,sha(fileBytes));assert.equal(fromApi,fromUi);
        report.file={name:fileName,bytes:fileBytes.length,inputSha256:sha(fileBytes),nativeDownloadSha256:fromUi,serverDownloadSha256:fromApi,url:wb.base+'/api/v1'+originalUrl,projectPage:projectUrl,stored:{id:stored.id,section:stored.section,summary:stored.summary,filename:stored.filename}};
        step('选择验收单 → 填人工摘要 → 上传到项目 → 查看摘要 → 下载原件，核对字节');
        check('目标项目仅新增一份，验收分区、摘要和节选正确；无关项目无写入；真实客户端和 Java 下载原件 SHA-256 与提交文件一致');
      } finally {await cdp.detach();}
      if(!baseline) {
        stage='实付确认及多目标、撤权边界';
        await testExplicitPayment(page,f,step,shot);
        await testArchiveBoundaries(page,f,wb,step,shot);
        await testSourceAccess(page,f,wb,step,shot);
      }
    } catch(error){
      report.failure={stage,error:error.message,url:page.url(),visible:(await page.locator('body').innerText()).slice(-3200)};
      await shot('failure','复现中止时的实际页面').catch(()=>{});
      throw error;
    }
  });
}
function button(page,name){return page.getByRole('button',{name,exact:true});}
async function testEntry(page,editor,f,step,shot) {
  const priorities=page.getByRole('region',{name:'履约待跟进',exact:true});
  const pay=priorities.getByRole('listitem').filter({hasText:paymentLabel});
  const before=(await f.plan()).nodes.find(n=>n.id===f.payment.id);
  assert.equal(before.prerequisiteNodeId,f.acceptance.id);
  assert.match(await pay.innerText(),/验收的实际日期/);
  const edit=button(pay,'补录验收日期');
  await page.setViewportSize({width:760,height:820});
  await edit.waitFor();
  assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
  await shot('01b-entry-narrow','760 像素窗口中的待办、依赖原因与补录按钮');
  await edit.click();
  await editor.locator('.el-date-editor input').waitFor();
  assert.match(await editor.locator('.chat-actual-select .el-select').innerText(),/验收/);
  assert.match(await editor.locator('.contract-actual-caption').innerText(),/^验收\s*·/);
  assert.equal(await editor.locator('.el-date-editor input').inputValue(),'');
  await button(editor,'取消').click(); await editor.waitFor({state:'hidden'});
  assert.equal((await f.plan()).nodes.find(n=>n.id===f.acceptance.id).actualOn,null);
  await page.setViewportSize({width:1200,height:820});
  step('款项待跟进中点击补录验收日期，直达前置验收事项，取消后仍为空');
  check('等待款项的首屏按钮在 760 像素窗口可用，所选 Java 前置节点为验收，取消无写入');
}
async function testReceiptAndOpen(page,f,step,shot) {
  const receipt=page.getByRole('region',{name:'履约保存结果',exact:true});
  await receipt.waitFor();
  assert.match(await receipt.innerText(),new RegExp(actual));
  const pay=receipt.getByRole('listitem').filter({hasText:paymentLabel});
  assert.match(await pay.innerText(),/预计期限\s*2026-11-25/);
  assert.match(await pay.innerText(),/实际收付未登记/);
  assert.equal((await f.plan()).nodes.find(n=>n.id===f.payment.id).prerequisiteNodeId,f.acceptance.id);
  await page.waitForFunction(()=>document.activeElement===document.querySelector('[aria-label="履约保存结果"]'));
  await shot('03-after-confirm','确认回执获得焦点，同时显示实际验收日、相关款项期限和空的实际收付');
  step('确认后直接在回执核对验收日、款项期限和未登记的实付状态');
  await button(receipt,'归档验收材料').click();
  await page.getByLabel('选择项目资料文件',{exact:true}).waitFor();
  assert.ok(page.url().includes(f.projectId) && page.url().includes('archiveContract='+report.fixture.contractId));
  assert.equal(await page.getByRole('tab',{name:'项目知识库',exact:true}).getAttribute('aria-selected'),'true');
  assert.equal(await page.getByRole('dialog',{name:'选择验收材料归档项目',exact:true}).count(),0);
  step('从回执点击归档验收材料，直接打开唯一确认项目的验收分区上传表单');
  check('回执同步给出 Java 关联款项与真实实付状态并获得焦点；单一已关联项目直接打开验收与复盘分区表单');
}
async function openContract(page) {
  await page.getByRole('link',{name:'业务',exact:true}).click();
  await page.locator('.mw-business-nav').getByRole('link',{name:'合同台账',exact:true}).click();
  await button(page.getByRole('row').filter({hasText:contractName}),'打开合同对话').click();
  await page.getByRole('textbox',{name:'合同消息',exact:true}).waitFor();
}
async function testExplicitPayment(page,f,step,shot) {
  await page.keyboard.press('Escape'); await page.getByRole('dialog',{name:'项目资料',exact:true}).waitFor({state:'hidden'});
  await openContract(page);
  const pay=page.getByRole('region',{name:'履约待跟进'}).getByRole('listitem').filter({hasText:paymentLabel});
  const editor=page.getByRole('dialog',{name:formTitle,exact:true});
  const overdueDays=(Date.parse((await f.plan()).referenceOn)-Date.parse(deadline))/86400000;
  assert.ok(overdueDays>=1);assert.ok((await pay.innerText()).includes('预计期限已过 '+overdueDays+' 天'));
  assert.match(await pay.innerText(),/缺实际收付日期/);
  await button(pay,'核对收付').click();
  const date=editor.locator('.el-date-editor input'); await date.waitFor();
  assert.equal(await date.inputValue(),'');
  const paymentOn='2026-11-26', evidence='银行电子回单 QL-FK-1126，财务已核对到账。';
  async function enter(){
    await date.fill(paymentOn); await date.press('Tab');
    await editor.getByRole('textbox',{name:'实际日期依据'}).fill(evidence);
  }
  await enter(); await button(editor,'取消').click(); await editor.waitFor({state:'hidden'});
  assert.equal((await f.plan()).nodes.find(n=>n.id===f.payment.id).actualOn,null);
  await button(pay,'核对收付').click();
  await enter();
  assert.equal((await f.plan()).nodes.find(n=>n.id===f.payment.id).actualOn,null);
  await shot('08-actual-payment-confirmation','输入财务回单和实际付款日期，点击确认前仍未入库');
  await button(editor,'确认并重算').click(); await editor.waitFor({state:'hidden'});
  const plan=await f.plan(), payment=plan.nodes.find(n=>n.id===f.payment.id);
  assert.equal(payment.actualOn,paymentOn); assert.match(payment.actualSource,/QL-FK-1126/);
  assert.equal(plan.nodes.find(n=>n.id===f.acceptance.id).actualOn,actual);
  report.confirmedPayment=payment;
  step('重新打开合同，款项补录中输入实付日期和回单，先取消核对无写入，再人工确认并读回');
  check('单独录入实际付款日期 11-26 和财务回单，取消与确认前均为空，只有明确确认后付款实绩写入');
}
async function testArchiveBoundaries(page,f,wb,step,shot) {
  const targets=()=>f.read('/projects/contract-archive-targets?contractId='+report.fixture.contractId);
  const initial=await targets(); assert.deepEqual(initial.map(t=>t.id),[f.projectId]);
  await f.linkSecond();
  assert.deepEqual((await targets()).map(t=>t.id).sort(),[f.projectId,f.unrelatedId].sort());
  await button(page,'归档验收材料').click();
  const chooser=page.getByRole('dialog',{name:'选择验收材料归档项目',exact:true});
  await chooser.waitFor();
  await button(chooser,projectName).waitFor();
  await shot('09-multiple-projects','两项正式确认关联时须选择目标项目');
  await button(chooser,'青岚巡检二期预研').click();
  const picker=page.getByLabel('选择项目资料文件',{exact:true}); await picker.waitFor();
  assert.ok(page.url().includes(f.unrelatedId));
  await picker.setInputFiles({name:'二期验收报告.txt',mimeType:'text/plain',buffer:fileBytes});
  await page.getByRole('textbox',{name:'项目资料摘要',exact:true}).fill(materialSummary);
  await f.unlinkSecond();
  await button(page,'上传到项目').click();
  const rejection=page.getByRole('form',{name:'补充项目资料'}).getByRole('alert');
  await rejection.waitFor();
  report.boundaries={staleAssociationError:await rejection.innerText()};
  assert.deepEqual(await f.read('/projects/'+f.unrelatedId+'/materials'),[]);
  assert.equal((await f.read(f.materialPath)).length,1);
  await shot('10-stale-link','打开表单后解除关联，实际提交被拒绝且二期仍无资料');
  await openContract(page);
  await button(page,'归档验收材料').click();
  const form=page.getByRole('form',{name:'补充项目资料'});
  await form.locator('.archive-origin').filter({hasText:contractName}).waitFor();
  await button(form,'取消').click();
  await page.waitForURL(url=>url.hash.includes('step=knowledge') && !url.hash.includes('archiveContract='));
  await button(page,'补充项目资料').click();
  assert.equal(await form.locator('.archive-origin').count(),0);
  const ordinaryTitle='例行交接事项', ordinaryName=ordinaryTitle+'.txt';
  await picker.setInputFiles({name:ordinaryName,mimeType:'text/plain',buffer:Buffer.from('项目普通资料：本周已完成例行交接。')});
  await form.getByRole('textbox',{name:'项目资料摘要',exact:true}).fill('项目交接资料，独立保存。');
  await button(form,'上传到项目').click();
  const ordinaryRow=page.getByRole('row').filter({hasText:ordinaryTitle});
  await ordinaryRow.waitFor();
  const ordinary=(await f.read(f.materialPath)).find(r=>r.filename===ordinaryName);
  assert.ok(ordinary);
  const ordinaryDetail=await f.read(f.materialPath+'/'+ordinary.id);
  assert.ok(!Object.hasOwn(ordinaryDetail,'sourceContract'));
  const ordinaryHasSource=wb.mongoFixture('JSON.parse(db.project_knowledge_documents.findOne({_id:'+JSON.stringify(ordinary.id)+'}).data).sourceContractId != null');
  assert.equal(ordinaryHasSource,'false');
  await button(ordinaryRow,'查看摘要').click();
  const ordinaryDialog=page.getByRole('dialog',{name:'项目资料',exact:true});
  await ordinaryDialog.getByText('项目交接资料，独立保存。',{exact:true}).waitFor();
  assert.doesNotMatch(await ordinaryDialog.innerText(),/来源合同|QL-JF-2026-09|青岚巡检交付合同/);
  await shot('11a-independent-material','取消归档后普通上传的交接资料，其摘要和正文可读，未带合同来源');
  report.boundaries.ordinaryAfterCancel={id:ordinary.id,projectUrl:page.url(),sourcePersisted:false};
  await page.keyboard.press('Escape'); await ordinaryDialog.waitFor({state:'hidden'});
  await openContract(page);
  await f.revokeUpload();
  assert.deepEqual(await targets(),[]);
  await button(page,'归档验收材料').click();
  const empty=page.getByText(/暂无可归档的关联项目/); await empty.waitFor();
  report.boundaries.noUploadPermission=await empty.innerText();
  assert.ok(page.url().includes('/chat/contracts/'));
  await shot('11-permission','收回知识库上传权限后无法进入归档流程');
  step('两项均已关联时选择二期，提交前解除关联被拒；收回上传权限后，无可归档的目标');
  check('同客户未关联项目不出现；有两个确认目标时须人工选项目；解除关联后旧表单拒绝写入，收回上传权限后无可归档目标');
  check('取消归档后来源合同从地址及表单移除，普通上传在 MongoDB 没有来源合同，详情可读并无来源字段');
}
async function testSourceAccess(page,f,wb,step,shot){
  const reader=await f.createProjectReader(), detailPath=f.materialPath+'/'+report.file.stored.id;
  const noContract=await wb.request(f.contractPath+'/follow-up',{token:reader.token,expected:[403,404]});
  async function signIn(user){
    await page.locator('.mw-account').click();
    await page.getByText('退出登录',{exact:true}).click();
    await page.locator('#username').fill(user.username);
    await page.locator('#password').fill(user.password);
    await button(page,'登录').click();
    await page.locator('#workspace-navigation').waitFor();
  }
  async function verifyHidden(token,file,purpose){
    const detail=await(await wb.request(detailPath,{token})).json();
    assert.ok(!Object.hasOwn(detail,'sourceContract'));
    assert.doesNotMatch(JSON.stringify(detail),/QL-JF-2026-09|青岚巡检交付合同/);
    assert.equal(detail.summary,materialSummary);
    await page.getByRole('link',{name:'业务',exact:true}).click();
    await page.locator('.mw-business-nav').getByRole('link',{name:'项目管理',exact:true}).click();
    await button(page,projectName).click();
    await page.getByRole('tab',{name:'项目知识库',exact:true}).click();
    const docRow=page.getByRole('row').filter({hasText:fileName.replace(/\.txt$/,'')});
    await button(docRow,'查看摘要').click();
    const dialog=page.getByRole('dialog',{name:'项目资料',exact:true});
    await dialog.getByText(materialSummary,{exact:true}).waitFor();
    await dialog.getByText(/设备巡检、异常闭环和资料交接三项现场核对完成/).waitFor();
    assert.doesNotMatch(await dialog.innerText(),/来源合同|QL-JF-2026-09|青岚巡检交付合同/);
    await shot(file,purpose);
    await page.keyboard.press('Escape'); await dialog.waitFor({state:'hidden'});
  }
  await signIn(reader);
  await verifyHidden(reader.token,'12-reader-source-hidden','项目阅读者可看同一验收资料，无合同权限时不展示来源');
  await f.unlinkPrimary();
  await signIn(f.owner);
  await verifyHidden(f.token,'13-unlinked-source-hidden','原经办仍有合同权限，解除项目关联后同一资料不再显示来源');
  report.boundaries.sourceVisibility={readerContractStatus:noContract.status,readerCanReadMaterial:true,unlinkedOwnerCanReadMaterial:true,authorizedSourceNumber:contractNumber};
  step('换项目阅读者查看同一资料；解除项目关联合同后再由原经办查看，两次都可读资料且无合同来源');
  check('合同可见且关联有效时显示来源编号、名称；无合同权限和解除关联两种情形中项目资料均可读，详情及接口均无来源字段');
}
async function main() {
  report.binaries={jar:sha(fs.readFileSync(jar)),tauri:sha(fs.readFileSync(exe))}; persist();
  const provider=modelServer(); provider.listen(0,'127.0.0.1'); await once(provider,'listening');
  try {
    await withIsolatedWorkbench(async wb=>{
      const f=await seed(wb,'http://127.0.0.1:'+provider.address().port);
      await runClient(wb,f);
    });
    report.status='passed';
  } catch(error){report.status='failed';report.error=error.message;throw error;}
  finally { report.finished=new Date().toISOString(); persist(); await new Promise(r=>provider.close(r)); }
}
main().catch(error=>{console.error(error.stack);process.exitCode=1;});
