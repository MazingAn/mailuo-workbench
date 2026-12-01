"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const os = require("node:os");
const net = require("node:net");
const {spawn} = require("node:child_process");
const {once} = require("node:events");
const {randomBytes,randomUUID} = require("node:crypto");
const {setTimeout:delay} = require("node:timers/promises");
const root = path.resolve(__dirname,"../../..");
const backend = path.resolve(root,"..");
const {withIsolatedWorkbench} = require(path.join(backend,"dev/verify-sop.cjs"));
const {chromium} = require(path.join(os.homedir(),".cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright"));
const report={checks:[],screenshots:[]};
function pass(text) {report.checks.push(text);console.log("通过 "+text);}
async function native(base,scratch,run) {
  const socket=net.createServer();socket.listen(0,"127.0.0.1");await once(socket,"listening");
  const port=socket.address().port;await new Promise(resolve=>socket.close(resolve));
  const executable=process.env.MAILUO_UI_CLIENT || path.join(root,"src-tauri/target/debug/mailuo-workbench-desktop.exe");
  const app=spawn(executable,[],{cwd:path.dirname(executable),windowsHide:true,stdio:"ignore",env:{...process.env,
    MAILUO_SERVER_URL:base,WEBVIEW2_USER_DATA_FOLDER:path.join(scratch,"project-webview-"+randomUUID()),
    WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS:"--remote-debugging-address=127.0.0.1 --remote-debugging-port="+port+" --disable-background-timer-throttling "+(process.env.MAILUO_UI_BROWSER_ARGUMENTS||"")}});
  let browser;
  try {
    for(let i=0;i<100;i++) {
      if(app.exitCode!==null) throw Error("隔离客户端已退出");
      try { const tabs=await(await fetch("http://127.0.0.1:"+port+"/json/list")).json();if(tabs.some(t=>t.type==="page"))break; } catch {}
      await delay(200);
    }
    browser=await chromium.connectOverCDP("http://127.0.0.1:"+port);
    const page=browser.contexts()[0].pages()[0];page.setDefaultTimeout(12000);
    await page.bringToFront();
    const errors=[];page.on("pageerror",error=>errors.push(error.message));
    await run(page);
    assert.deepEqual(errors,[]);
  } finally {
    if(app.exitCode===null&&!app.signalCode){const exit=once(app,"exit");app.kill();await exit;}
    if(browser)await browser.close().catch(()=>{});
  }
}
async function option(page,label,value) {
  await page.getByRole("combobox",{name:label,exact:true}).locator("xpath=ancestor::div[contains(@class, 'el-select__wrapper')][1]").click();
  await page.getByRole("option",{name:value,exact:true}).click();
}
async function screenshot(page,name) {
  await page.screenshot({path:path.join(__dirname,"..",name),scale:"css",animations:"disabled"});
  report.screenshots.push(name);
}

function run() { return withIsolatedWorkbench(async ({request,login,admin,base,scratch})=>{
  const adminToken=await login(admin), user={username:"ui-project-owner",password:randomBytes(24).toString("hex")};
  const reader={username:"ui-project-reader",password:randomBytes(24).toString("hex")};
  const post=(route,data,token=adminToken,method="POST",expected)=>request(route,{token,method,data,...(expected&&{expected})});
  const read=async(route,token)=> (await request(route,{token})).json();
  await post("/admin/organizations",{id:"ui-sales",displayName:"项目商务部"});
  await post("/admin/positions",{id:"ui-position",displayName:"商务经办",organizationId:"ui-sales"});
  for(const person of [user,reader])await post("/admin/accounts",{...person,personId:person.username,displayName:person===user?"林知远":"周简",
    profile:{homeOrganizationId:"ui-sales"}});
  await post("/admin/appointments",{personId:user.username,positionId:"ui-position",effectiveFrom:"2020-01-01T00:00:00Z"});
  await post("/admin/crm/positions/ui-position",{version:0,capabilities:["CUSTOMER_MAINTAINER"]},adminToken,"PUT");
  await post("/admin/access/roles",{id:"ui-project-manager",name:"项目经办",version:0,enabled:true,
    permissions:["projects.read","projects.manage","knowledge.read","knowledge.manage","contracts.manage","contracts.original.read"]});
  await post("/admin/access/roles",{id:"ui-project-read",name:"项目只读",version:0,enabled:true,permissions:["projects.read","knowledge.read"]});
  for(const person of [user,reader])await post("/admin/access/grants",{personId:person.username,roleId:person===user?"ui-project-manager":"ui-project-read",scope:"DEPARTMENT",organizationIds:["ui-sales"]});
  await post("/admin/content-labels?subjectType=PERSON&subjectId="+user.username,{version:0,labels:["FINANCE","TECHNICAL"]},adminToken,"PUT");
  const token=await login(user), readerToken=await login(reader);
  await post("/crm/customers",{id:"ui-customer",name:"青川制造",version:0,organizationId:"ui-sales",enabled:true},token);
  const registeredDraft=await(await post("/contracts/intake/working-drafts",{},token)).json();
  const contract=await(await post("/contracts/intake/working-drafts/"+registeredDraft.id+"/register",{
    version:0,noNumber:false,number:"UI-HT-008",title:"巡检平台开发合同",customerId:"ui-customer",partyA:"青川制造",partyB:"启明技术",
    ourSide:"B",content:null,lifecycle:{status:"UNRECORDED"}},token)).json();
  const draft=await(await post("/contracts/intake/working-drafts",{},token)).json();
  await post("/contracts/intake/working-drafts/"+draft.id,{version:0,fields:{review:{title:"待核对的巡检合同"},customerConfirmed:false}},token,"PUT");
  await post("/agent/conversation-organization/CONTRACT_DRAFT/"+draft.id+"/start",{},token);
  const chat=await(await post("/agent/conversations",{title:"项目联调讨论"},token)).json();
  await post("/agent/conversations/"+chat.id+"/turns",{id:randomUUID(),prompt:"讨论巡检平台需求",response:"## 讨论结论\n\n确认用户与部署环境",modelId:null},token);
  for(let i=0;i<51;i++)await post("/agent/conversations",{title:"早期讨论 "+String(i+1).padStart(2,"0")},token);
  let projectId;
  await native(base,scratch,async page=>{
    let stage="登录";
    async function loginUi(account) {
      await page.locator("#username").fill(account.username);await page.locator("#password").fill(account.password);
      await page.getByRole("button",{name:"登录",exact:true}).click();await page.locator("#workspace-navigation").waitFor();
    }
    async function logout() {await page.locator(".mw-account").click();await page.getByText("退出登录",{exact:true}).click();await page.locator("#username").waitFor();}
    try {
      await loginUi(user);
      await page.getByRole("link",{name:"业务",exact:true}).click();
      await page.locator(".mw-business-nav").waitFor({state:"visible"});await page.locator(".mw-business-nav").getByRole("link",{name:"项目管理",exact:true}).click();
      stage="选模板新建项目";
      await page.getByRole("button",{name:"新建项目",exact:true}).click();
      await page.getByRole("button",{name:"手工填表",exact:true}).click();
      await page.getByRole("radio").first().waitFor();assert.equal(await page.getByRole("radio").count(),10);
      await screenshot(page,"projects-template-selection.png");
      await page.getByRole("radio",{name:/软件开发/}).check();await page.getByRole("button",{name:"使用此模板",exact:true}).click();
      await page.getByRole("textbox",{name:"项目名称",exact:true}).fill("巡检平台实施项目");
      await page.getByRole("checkbox",{name:"验收方式设为必填",exact:true}).locator("xpath=ancestor::label[1]").click();
      await page.getByRole("textbox",{name:"项目目标",exact:true}).fill("统一生产线巡检记录和异常处理");
      await page.getByRole("textbox",{name:"范围与边界",exact:true}).fill("覆盖试点产线，交付巡检管理平台");
      await page.getByRole("textbox",{name:"用户与使用场景",exact:true}).fill("巡检员登记设备情况，主管跟踪处理");
      await page.getByRole("textbox",{name:"功能范围",exact:true}).fill("资产、巡检记录、异常处理和报表");
      await page.getByRole("textbox",{name:"已知合同编号",exact:true}).fill("UI-HT-008");
      await page.getByRole("button",{name:"重选模板",exact:true}).click();
      await page.getByRole("radio",{name:/建设与施工/}).check();await page.getByRole("button",{name:"使用此模板",exact:true}).click();
      await page.getByRole("textbox",{name:"建设地点",exact:true}).fill("仅施工模板的地址");
      await page.getByRole("button",{name:"重选模板",exact:true}).click();
      await page.getByRole("radio",{name:/软件开发/}).check();await page.getByRole("button",{name:"使用此模板",exact:true}).click();
      assert.equal(await page.getByRole("textbox",{name:"用户与使用场景",exact:true}).inputValue(),"");
      await page.getByRole("textbox",{name:"用户与使用场景",exact:true}).fill("巡检员登记设备情况，主管跟踪处理");
      await page.getByRole("textbox",{name:"功能范围",exact:true}).fill("资产、巡检记录、异常处理和报表");
      await page.getByRole("button",{name:"添加自定义字段",exact:true}).click();
      const fieldDialog=page.getByRole("dialog",{name:"添加自定义字段"});
      await fieldDialog.getByRole("textbox",{name:"自定义字段名称"}).fill("上线批次");
      await fieldDialog.getByRole("button",{name:"添加字段",exact:true}).click();
      await page.getByRole("textbox",{name:"上线批次",exact:true}).fill("第一批");
      await screenshot(page,"projects-guided-form.png");
      await page.getByRole("button",{name:"保存草稿",exact:true}).click();
      await page.getByRole("button",{name:"编辑项目",exact:true}).waitFor();
      projectId=page.url().split("#/projects/")[1];assert.ok(projectId);
      let saved=await read("/projects/"+projectId,token);
      assert.equal(saved.project.template.id,"software-development");
      assert.equal(saved.project.information.required.acceptance,false);
      const custom=saved.project.information.customFields.find(f=>f.label==="上线批次");
      assert.equal(saved.project.information.values[custom.code],"第一批");
      assert.equal(saved.project.information.organizationId,"ui-sales");
      pass("真实 Tauri 选择模板、新建项目、调整必填、自定义字段，Java 读回一致");
      stage="编辑并启用项目";
      await page.getByRole("button",{name:"编辑项目",exact:true}).click();
      await page.getByRole("button",{name:"保存并启用",exact:true}).click();
      await page.getByRole("button",{name:"编辑项目",exact:true}).waitFor();
      assert.equal((await read("/projects/"+projectId,token)).project.information.status,"ACTIVE");
      stage="确认与解除合同";
      await page.getByRole("tab",{name:"关联合同",exact:true}).click();
      const candidateRow=page.getByRole("row").filter({hasText:"UI-HT-008"});await candidateRow.getByRole("button",{name:"核对关联",exact:true}).click();
      const dialog=page.getByRole("dialog",{name:"确认合同关联"});
      assert.equal(await dialog.getByRole("button",{name:"确认关联",exact:true}).isDisabled(),true);
      await dialog.getByRole("checkbox",{name:"已核对合同对应关系",exact:true}).locator("xpath=ancestor::label[1]").click();
      await dialog.getByRole("textbox",{name:"合同核对说明"}).fill("核对客户及供货范围");
      await dialog.getByRole("button",{name:"确认关联",exact:true}).click();await dialog.waitFor({state:"hidden"});
      await page.getByRole("button",{name:"解除关联",exact:true}).waitFor();
      assert.equal((await read("/projects/"+projectId,token)).project.contracts[0].contractId,contract.id);
      await screenshot(page,"projects-confirmed-contract.png");
      await page.getByRole("button",{name:"解除关联",exact:true}).click();
      await page.locator(".el-message-box").getByRole("button",{name:"确认",exact:true}).click();
      await page.getByRole("button",{name:"核对关联",exact:true}).waitFor();
      assert.equal((await read("/projects/"+projectId,token)).project.contracts.length,0);
      await candidateRow.getByRole("button",{name:"核对关联",exact:true}).click();
      await page.getByRole("checkbox",{name:"已核对合同对应关系",exact:true}).locator("xpath=ancestor::label[1]").click();
      await page.getByRole("dialog",{name:"确认合同关联"}).getByRole("button",{name:"确认关联",exact:true}).click();
      await page.getByRole("button",{name:"解除关联",exact:true}).waitFor();
      pass("候选理由、人工确认、取消勾选拦截、解除并重新关联走真实 Java");
      await page.getByRole("tab",{name:"项目知识库",exact:true}).click();await page.getByText("需求与设计",{exact:true}).waitFor();
      assert.equal((await read("/projects/"+projectId+"/knowledge-space",token)).id,"project:"+projectId);
      stage="统一历史分页";
      await page.getByRole("link",{name:"对话历史",exact:true}).click();
      await page.getByRole("button",{name:"下一页",exact:true}).click();await page.getByText(/第 2 页/).waitFor();
      await page.getByRole("button",{name:"上一页",exact:true}).click();
      await page.getByRole("textbox",{name:"搜索历史",exact:true}).fill("项目联调讨论");
      const row=page.getByRole("row").filter({hasText:"项目联调讨论"});await row.getByRole("button",{name:"整理",exact:true}).click();
      const organizer=page.getByRole("dialog",{name:"整理对话",exact:true});
      await organizer.getByLabel("对话分类",{exact:true}).fill("需求讨论");
      await option(page,"对话归属项目","巡检平台实施项目");
      await organizer.getByRole("button",{name:"保存整理",exact:true}).click();await organizer.waitFor({state:"hidden"});
      await row.getByText("需求讨论",{exact:true}).waitFor();
      assert.equal((await read("/agent/conversation-organization/GENERAL/"+chat.id,token)).projectId,projectId);
      await row.getByRole("button",{name:"删除",exact:true}).click();await page.locator(".el-message-box").getByRole("button",{name:"删除",exact:true}).click();
      await row.waitFor({state:"hidden"});assert.equal((await read("/agent/conversation-organization/GENERAL/"+chat.id,token)).state,"DELETED");
      await option(page,"历史状态","已删除");await row.getByRole("button",{name:"恢复",exact:true}).click();await row.waitFor({state:"hidden"});
      await option(page,"历史状态","当前对话");await row.getByRole("button",{name:"整理",exact:true}).waitFor();
      pass("统一历史跨 50 条分页、普通对话分类归属项目、删除与恢复已持久化");
      stage="合同历史草稿整理";
      await page.getByRole("textbox",{name:"搜索历史",exact:true}).fill("待核对的巡检合同");
      const draftRow=page.getByRole("row").filter({hasText:"待核对的巡检合同"});await draftRow.getByRole("button",{name:"整理",exact:true}).click();
      await page.getByLabel("对话分类",{exact:true}).fill("待核对");
      await option(page,"对话归属项目","巡检平台实施项目");
      await page.getByRole("button",{name:"保存整理",exact:true}).click();await page.getByRole("dialog",{name:"整理对话",exact:true}).waitFor({state:"hidden"});
      await draftRow.getByRole("button",{name:"删除",exact:true}).click();await page.locator(".el-message-box").getByRole("button",{name:"删除",exact:true}).click();await draftRow.waitFor({state:"hidden"});
      assert.equal((await read("/agent/conversation-organization/CONTRACT_DRAFT/"+draft.id,token)).state,"DELETED");
      await option(page,"历史状态","已删除");
      await draftRow.getByRole("button",{name:"恢复",exact:true}).click();await draftRow.waitFor({state:"hidden"});
      await option(page,"历史状态","当前对话");
      await draftRow.getByRole("button",{name:"删除",exact:true}).click();await page.locator(".el-message-box").getByRole("button",{name:"删除",exact:true}).click();await draftRow.waitFor({state:"hidden"});
      await page.getByRole("textbox",{name:"搜索历史",exact:true}).fill("");
      await option(page,"按项目筛选","巡检平台实施项目");await option(page,"按分类筛选","需求讨论");
      await row.getByRole("button",{name:"整理",exact:true}).waitFor();assert.equal(await page.getByRole("row").count(),2);
      await page.locator(".history-page .admin-toolbar-actions .el-button:not(.is-loading)").waitFor();
      await page.locator(".history-page .el-loading-mask").waitFor({state:"hidden"});
      await screenshot(page,"projects-history-classified.png");
      await page.setViewportSize({width:800,height:760});
      await screenshot(page,"projects-history-narrow.png");
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
      await page.setViewportSize({width:1200,height:820});
      stage="重新打开与权限隔离";
      await row.getByRole("button",{name:"项目联调讨论",exact:true}).click();
      await page.getByRole("heading",{name:"讨论结论",exact:true}).waitFor();
      await page.getByRole("link",{name:"合同台账",exact:true}).click();
      await page.getByRole("button",{name:"未完成录入",exact:true}).click();
      assert.equal(await page.getByRole("row").filter({hasText:"待核对的巡检合同"}).count(),0);
      await logout();await loginUi(reader);await page.getByRole("link",{name:"业务",exact:true}).click();await page.locator(".mw-business-nav").waitFor({state:"visible"});await page.locator(".mw-business-nav").getByRole("link",{name:"项目管理",exact:true}).click();
      assert.equal(await page.getByRole("button",{name:"新建项目",exact:true}).count(),0);
      await page.getByRole("button",{name:"巡检平台实施项目",exact:true}).click();
      assert.equal(await page.getByRole("button",{name:"编辑项目",exact:true}).count(),0);
      await page.getByRole("tab",{name:"关联合同",exact:true}).click();assert.equal((await read("/projects/"+projectId,readerToken)).project.contracts.length,0);
      await page.getByRole("link",{name:"对话历史",exact:true}).click();assert.equal(await page.getByRole("row").filter({hasText:"项目联调讨论"}).count(),0);
      pass("重开历史、合同台账同步隐藏已删除草稿、切换账号后个人历史及合同权限隔离");
    } catch(error) {
      await screenshot(page,"projects-failure.png").catch(()=>{});
      throw Error(stage+" | "+error.message+" | "+(await page.locator("body").innerText()).slice(-1100));
    }
  });
}).then(()=>{
  report.status="passed";fs.writeFileSync(path.join(__dirname,"projects-live-result.json"),JSON.stringify(report,null,2)+"\n");
}).catch(error=>{console.error(error.message);process.exitCode=1;}); }
module.exports={native,option};
if(require.main===module)run();
