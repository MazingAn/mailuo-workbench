"use strict";
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const http = require("node:http");
const {once} = require("node:events");
const {randomBytes,randomUUID} = require("node:crypto");
const {native,option} = require("./projects-live.cjs");
const {withIsolatedWorkbench} = require("../../../../dev/verify-sop.cjs");
const output = path.resolve(process.env.MAILUO_NAVIGATION_EVIDENCE || path.join(__dirname,".."));
fs.mkdirSync(output,{recursive:true});
const report={checks:[],screenshots:[],modelRequests:0};
const pass=text=>{report.checks.push(text);console.log("通过 "+text);};
const answer="登记后的合同对话可以继续";
const provider=http.createServer(async(req,res)=>{
  let body="";for await(const chunk of req)body+=chunk;
  const data=JSON.parse(body);assert.ok(data.messages?.length);report.modelRequests++;
  res.writeHead(200,{"Content-Type":"application/json"});
  res.end(JSON.stringify({id:randomUUID(),object:"chat.completion",model:"qa",choices:[{index:0,
    message:{role:"assistant",content:JSON.stringify({answer,section:null,changes:[]})},finish_reason:"stop"}],
    usage:{prompt_tokens:50,completion_tokens:30,total_tokens:80}}));
});
async function screenshot(page,name){await page.screenshot({path:path.join(output,name),scale:"css",animations:"disabled"});report.screenshots.push(name);}
async function run(){
  provider.listen(0,"127.0.0.1");await once(provider,"listening");
  try {await withIsolatedWorkbench(async({request,login,admin,base,scratch,mongoFixture})=>{
    const adminToken=await login(admin),user={username:"navigation-owner",password:randomBytes(24).toString("hex")};
    const colleague={username:"navigation-colleague",password:randomBytes(24).toString("hex")};
    const post=(route,data,token=adminToken,method="POST")=>request(route,{token,method,data});
    const read=async(route,token)=>(await request(route,{token})).json();
    await post("/admin/organizations",{id:"nav-sales",displayName:"联调商务部"});
    await post("/admin/positions",{id:"nav-position",displayName:"商务经办",organizationId:"nav-sales"});
    for(const person of [user,colleague]) {
      await post("/admin/accounts",{...person,personId:person.username,displayName:person.username,profile:{homeOrganizationId:"nav-sales"}});
      await post("/admin/appointments",{personId:person.username,positionId:"nav-position",effectiveFrom:"2020-01-01T00:00:00Z"});
    }
    await post("/admin/crm/positions/nav-position",{version:0,capabilities:["CUSTOMER_MAINTAINER"]},adminToken,"PUT");
    await post("/admin/access/roles",{id:"nav-manager",name:"合同经办",version:0,enabled:true,
      permissions:["contracts.manage","contracts.original.read","projects.read","projects.manage"]});
    for(const person of [user,colleague]) {
      await post("/admin/access/grants",{personId:person.username,roleId:"nav-manager",scope:"DEPARTMENT",organizationIds:["nav-sales"]});
      await post("/admin/content-labels?subjectType=PERSON&subjectId="+person.username,{version:0,labels:["FINANCE","TECHNICAL"]},adminToken,"PUT");
    }
    await post("/admin/models/save",{id:"navigation-model",name:"联调模型",baseUrl:"http://127.0.0.1:"+provider.address().port+"/v1",
      model:"qa",apiKey:"fixture-only",enabled:true,version:0,inputPrice:0,outputPrice:0,currency:"CNY",maxOutput:2048});
    await post("/admin/models/default",{routeId:"navigation-model"},adminToken,"PUT");
    for(const person of [user,colleague])await post("/admin/models/allowances",{personId:person.username,routeId:"navigation-model",dailyLimit:1000000,enabled:true});
    const token=await login(user);
    await post("/crm/customers",{id:"nav-customer",name:"联调客户",version:0,organizationId:"nav-sales",enabled:true},token);
    const registered=await(await post("/contracts/intake/working-drafts",{},token)).json();
    const contract=await(await post("/contracts/intake/working-drafts/"+registered.id+"/register",{version:0,noNumber:false,
      number:"NAV-001",title:"已登记的服务合同",customerId:"nav-customer",partyA:"联调客户",partyB:"联调服务商",
      ourSide:"B",content:null,lifecycle:{status:"UNRECORDED"}},token)).json();
    assert.equal(contract.id,registered.id);
    const draft=await(await post("/contracts/intake/working-drafts",{},token)).json();
    const review={number:"",noNumber:false,title:"尚未完成的合同表单",partyA:"",partyB:"",ourSide:null,confirmedFields:[],
      content:{summary:null,technicalExcerpt:null,technicalSource:null,milestones:[],amount:null,currency:null,amountSource:null,payments:[],deliveryCycle:null},
      signedSource:null,fulfillment:null,evidence:[],lifecycle:{signedOn:null,status:"UNRECORDED",effectiveOn:null,note:null}};
    await post("/contracts/intake/working-drafts/"+draft.id,{version:0,fields:{review,suggested:review,customer:null,customerConfirmed:false,retryId:null,result:null,notices:[]}},token,"PUT");
    await post("/agent/conversation-organization/CONTRACT_DRAFT/"+draft.id,{version:0,category:"表单暂存",projectId:null,state:"ACTIVE"},token,"PUT");
    for(let i=1;i<=52;i++)await post("/agent/conversations",{title:"往期讨论 "+String(i).padStart(2,"0")},token);
    const general=await(await post("/agent/conversations",{title:"正常的普通对话"},token)).json();
    await post("/agent/conversations/"+general.id+"/turns",{id:randomUUID(),prompt:"测试普通消息",response:"## 普通对话记录\n\n继续交流",modelId:null},token);
    const history=()=>read("/agent/conversation-organization/history?state=ACTIVE",token);
    const registeredHistory=async state=>(await read("/agent/conversation-organization/history?state="+state+"&query="+encodeURIComponent(contract.title),token)).items.filter(item=>item.subject.id===contract.id);
    assert.equal((await history()).total,53);
    assert.equal((await history()).items.some(i=>i.subject.id===draft.id||i.subject.id===registered.id),false);
    pass("新建和分类合同表单都不会自动混入对话历史，旧 JSON 无开始标记仍可读取");
    await native(base,scratch,async page=>{
      report.environment={base};
      let stage="登录";
      const chatMode=()=>page.locator(".mw-mode").getByRole("link",{name:"对话",exact:true});
      const historyLink=()=>page.locator(".mw-chat-nav").getByRole("link",{name:"会话管理",exact:true});
      const ledgerLink=()=>page.locator(".mw-business-nav").getByRole("link",{name:"合同台账",exact:true}); async function openLedger(){await page.getByRole("link",{name:"业务",exact:true}).click();await ledgerLink().click();}
      const input=()=>page.getByRole("textbox",{name:"合同消息",exact:true});
      async function assertChatRoute(){await page.waitForURL(/#\/chat\/contracts\//);assert.equal(await chatMode().getAttribute("aria-pressed"),"true");await input().waitFor();await page.waitForFunction(()=>{const el=document.querySelector('textarea[aria-label="合同消息"]');return el&&!el.disabled;});}
      async function send(text){await input().fill(text);await page.getByRole("button",{name:"发送",exact:true}).click();await page.getByText(answer,{exact:true}).last().waitFor({timeout:30000});await page.waitForFunction(()=>{const el=document.querySelector('textarea[aria-label="合同消息"]');return el&&!el.disabled;},{},{timeout:30000});}
      try {
        await page.locator("#username").fill(user.username);await page.locator("#password").fill(user.password);
        await page.getByRole("button",{name:"登录",exact:true}).click();await page.locator("#workspace-navigation").waitFor();
        report.environment.pageUrl=page.url();
        stage="普通入口与历史";
        await chatMode().click();await page.getByRole("textbox",{name:"普通消息",exact:true}).waitFor();assert.match(page.url(),/#\/chat$/);
        stage="统一最近列表与分页搜索";
        const recent=page.getByRole("navigation",{name:"最近对话",exact:true});
        await recent.getByRole("button",{name:"正常的普通对话",exact:true}).waitFor();
        assert.equal(await recent.locator("li").count(),50);
        await recent.getByRole("button",{name:"加载更早的对话",exact:true}).click();
        await recent.getByRole("button",{name:"往期讨论 01",exact:true}).waitFor();assert.equal(await recent.locator("li").count(),53);
        await page.getByRole("textbox",{name:"查找对话",exact:true}).fill("往期讨论 01");
        await page.waitForFunction(()=>document.querySelectorAll('[aria-label="最近对话"] li').length===1);
        await recent.getByRole("button",{name:"往期讨论 01",exact:true}).click();await page.getByRole("textbox",{name:"普通消息",exact:true}).waitFor();
        await page.getByRole("textbox",{name:"查找对话",exact:true}).fill("");await recent.getByRole("button",{name:"正常的普通对话",exact:true}).waitFor();
        pass("统一最近列表加载 50 条、继续加载更早记录、搜索并打开分页以外的真实会话");
        stage="侧栏拖动与持久化";
        const separator=page.getByRole("separator",{name:"调整侧栏宽度",exact:true});
        const navWidth=()=>page.locator(".mw-sidebar").evaluate(el=>Math.round(el.getBoundingClientRect().width));
        const drag=async delta=>{const box=await separator.boundingBox();await page.mouse.move(box.x+3,box.y+150);await page.mouse.down();await page.mouse.move(box.x+3+delta,box.y+150,{steps:8});await page.mouse.up();};
        await drag(900);assert.equal(await navWidth(),400);
        await page.reload();await page.getByRole("textbox",{name:"普通消息",exact:true}).waitFor();assert.equal(await navWidth(),400);
        await drag(-800);assert.equal(await navWidth(),220);
        await separator.focus();await page.keyboard.press("End");assert.equal(await navWidth(),400);
        await page.getByRole("button",{name:"展开或收起侧栏",exact:true}).click();await page.locator(".mw-sidebar").waitFor({state:"hidden"});
        await page.getByRole("button",{name:"展开或收起侧栏",exact:true}).click();assert.equal(await navWidth(),400);
        await page.setViewportSize({width:800,height:760});await page.waitForFunction(()=>Math.round(document.querySelector('.mw-sidebar').getBoundingClientRect().width)===240);assert.equal(await navWidth(),240);assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
        await screenshot(page,"sidebar-recent-narrow.png");
        await page.setViewportSize({width:1200,height:820});await page.waitForFunction(()=>innerWidth===1200&&Number(document.querySelector('[aria-label="调整侧栏宽度"]').getAttribute('aria-valuemax'))===400);await separator.dblclick();assert.equal(await navWidth(),260);
        await screenshot(page,"sidebar-recent-unified.png");
        pass("真实拖动上下限 220/400、键盘调整、刷新记忆、收起恢复、窄屏限制及双击复位均通过");
        stage="普通入口与历史";
        await historyLink().click();await page.locator(".history-page").waitFor();assert.equal(await chatMode().getAttribute("aria-pressed"),"true");
        assert.equal(await page.getByRole("row").filter({hasText:"尚未完成的合同表单"}).count(),0);
        await page.locator(".history-page").getByRole("button",{name:"正常的普通对话",exact:true}).click();await page.getByRole("heading",{name:"普通对话记录",exact:true}).waitFor();
        assert.equal(await page.getByRole("textbox",{name:"普通消息",exact:true}).isEnabled(),true);
        pass("对话入口和历史重开都留在对话区，普通对话保留可用输入框");
        stage="未完成录入与打开对话";
        await openLedger();await page.getByRole("button",{name:"未完成录入",exact:true}).click();
        const raw=page.getByRole("row").filter({hasText:"尚未完成的合同表单"});
        await raw.getByRole("button",{name:"继续填写",exact:true}).click();
        await page.locator('[data-presentation="business"]').waitFor({state:"visible"});assert.match(page.url(),/#\/contracts\/intake/);
        assert.equal((await history()).items.some(i=>i.subject.id===draft.id),false);
        await page.getByRole("button",{name:"继续对话",exact:true}).click();await assertChatRoute();
        assert.ok(page.url().includes(draft.id));
        assert.equal((await history()).items.some(i=>i.subject.id===draft.id),true);
        await historyLink().click();await page.locator(".history-page").getByRole("button",{name:"尚未完成的合同表单",exact:true}).click();await assertChatRoute();
        await screenshot(page,"conversation-unfinished-input.png");
        pass("继续填写明确打开业务表单，继续对话和历史重开明确打开有输入框的合同会话");
        stage="已登记合同发送";
        await openLedger();const row=page.getByRole("row").filter({hasText:"已登记的服务合同"});
        await row.getByRole("button",{name:"打开合同对话",exact:true}).click();await assertChatRoute();
        await send("登记后能继续询问合同吗");await screenshot(page,"conversation-registered-sent.png");
        assert.equal(report.modelRequests,1);
        pass("真实台账打开已登记合同后有输入框，实际通过本地 DSH 和模型接口发送并收到回复");
        stage="登记后重开、删除和恢复";
        await historyLink().click();const registeredRow=page.getByRole("row").filter({hasText:"已登记的服务合同"});
        await registeredRow.getByRole("button",{name:"已登记的服务合同",exact:true}).click();await assertChatRoute();
        await page.getByText(answer,{exact:true}).waitFor();
        await historyLink().click();await registeredRow.getByRole("button",{name:"删除",exact:true}).click();
        await page.locator(".el-message-box").getByRole("button",{name:"删除",exact:true}).click();await registeredRow.waitFor({state:"hidden"});
        await option(page,"历史状态","已删除");await registeredRow.getByRole("button",{name:"恢复",exact:true}).click();await registeredRow.waitFor({state:"hidden"});
        await option(page,"历史状态","当前对话");await registeredRow.getByRole("button",{name:"已登记的服务合同",exact:true}).click();await assertChatRoute();
        await page.getByText(answer,{exact:true}).waitFor();
        await send("恢复对话后再次确认");assert.equal(report.modelRequests,2);
        assert.equal((await history()).items.filter(i=>i.subject.id===contract.id).length,1);
        pass("登记后历史重开保留回复，删除恢复后能继续发送，未重复生成跟进历史条目");
        stage="回到普通对话";
        await chatMode().click();await page.getByRole("textbox",{name:"普通消息",exact:true}).waitFor();assert.match(page.url(),/#\/chat$/);
        await screenshot(page,"conversation-general-entry.png");
        pass("合同对话中点击顶部对话返回普通新对话，不再跳入合同业务表单");
        const metadataPath="/agent/conversation-organization/CONTRACT_FOLLOW_UP/"+contract.id;
        const entry=await read(metadataPath,token);
        await post(metadataPath,{version:entry.version,category:"合同核对",projectId:null,state:"ACTIVE"},token,"PUT");
        function legacyMetadata(state){
          // Recreate a single legacy intake key from the real employee's current entry in the isolated fixture.
          const key=kind=>JSON.stringify([user.username,kind,contract.id]);
          const current=JSON.stringify(key("CONTRACT_FOLLOW_UP")),old=JSON.stringify(key("CONTRACT_DRAFT"));
          const changed=JSON.parse(mongoFixture('const rows=db.conversation_organization;const row=rows.findOne({_id:'+current+'});const data=JSON.parse(row.data);delete data.conversationStarted;data.kind="CONTRACT_DRAFT";data.state='+JSON.stringify(state)+';row._id='+old+';row.data=JSON.stringify(data);delete row.includesDraft;rows.replaceOne({_id:row._id},row,{upsert:true});rows.deleteOne({_id:'+current+'});JSON.stringify(data)'));
          assert.equal(changed.category,"合同核对");
        }
        legacyMetadata("ACTIVE");assert.equal((await registeredHistory("ACTIVE")).length,0);
        stage="同部门同事的合同对话";
        await page.locator(".mw-account").click();await page.getByText("退出登录",{exact:true}).click();await page.locator("#username").waitFor();
        await page.locator("#username").fill(colleague.username);await page.locator("#password").fill(colleague.password);
        await page.getByRole("button",{name:"登录",exact:true}).click();await page.locator("#workspace-navigation").waitFor();
        await openLedger();
        await page.getByRole("row").filter({hasText:"已登记的服务合同"}).getByRole("button",{name:"打开合同对话",exact:true}).click();
        await page.waitForURL(/\/follow-up$/);await assertChatRoute();
        assert.equal(await page.getByText(answer,{exact:true}).count(),0);
        await send("同事核对已登记的合同");assert.equal(report.modelRequests,3);
        await historyLink().click();await page.locator(".history-page").getByRole("button",{name:"已登记的服务合同",exact:true}).click();
        await assertChatRoute();await page.getByText(answer,{exact:true}).waitFor();
        await screenshot(page,"conversation-shared-contract.png");
        pass("无本人录入记录的授权同事也可打开合同对话、发送并从历史重开，双方消息隔离");
        stage="旧本地对话索引恢复";
        await page.locator(".mw-account").click();await page.getByText("退出登录",{exact:true}).click();await page.locator("#username").waitFor();
        await page.locator("#username").fill(user.username);await page.locator("#password").fill(user.password);
        await page.getByRole("button",{name:"登录",exact:true}).click();await page.locator("#workspace-navigation").waitFor();await chatMode().click();
        await page.getByRole("navigation",{name:"最近对话",exact:true}).getByRole("button",{name:"已登记的服务合同",exact:true}).waitFor();
        assert.equal((await read(metadataPath,token)).conversationStarted,true);
        assert.equal((await read(metadataPath,token)).category,"合同核对");
        assert.deepEqual((await registeredHistory("ACTIVE")).map(item=>item.subject.kind),["CONTRACT_FOLLOW_UP"]);
        legacyMetadata("DELETED");
        const recovery=await page.evaluate(()=>window.__TAURI_INTERNALS__.invoke("conversation_organization_request",{request:{operation:"recover-local"}}));
        assert.equal(recovery.recovered,0);assert.equal((await read(metadataPath,token)).state,"DELETED");
        assert.equal((await registeredHistory("ACTIVE")).length,0);
        assert.deepEqual((await registeredHistory("DELETED")).map(item=>[item.subject.kind,item.organization.category]),[["CONTRACT_FOLLOW_UP","合同核对"]]);
        pass("实际本地 DSH 旧会话自动补回最近索引，保留分类，同一记录不重复，已删除记录不被恢复");
      }catch(error){await screenshot(page,"conversation-navigation-failure.png").catch(()=>{});throw Error(stage+" | "+error.message+" | "+(await page.locator("body").innerText()).slice(-1400));}
    });
  },{javaEnv:{MAILUO_SPEECH_COMMAND:"[]",MAILUO_SPEECH_TTS_COMMAND:"[]",MAILUO_SPEECH_PROOFREAD_COMMAND:"[]"}});report.status="passed";
  fs.writeFileSync(path.join(process.env.MAILUO_NAVIGATION_EVIDENCE ? output : __dirname,"conversation-navigation-live-result.json"),JSON.stringify(report,null,2)+"\n");
  }finally{provider.closeAllConnections();await new Promise(resolve=>provider.close(resolve));}
}
run().catch(error=>{console.error(error.message);process.exitCode=1;});

