"use strict";

// Windows: node contract-history-identity-live.cjs [JAR] [evidence-directory] [--baseline]
// MAILUO_UI_CLIENT may select a built Tauri executable. A dev build uses the repository's Vite on 1420.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const http = require("node:http");
const { once } = require("node:events");
const { createHash, randomBytes, randomUUID } = require("node:crypto");
const { native, option } = require("./projects-live.cjs");
const { withIsolatedWorkbench } = require("../../../../dev/verify-sop.cjs");
const root = path.resolve(__dirname, "../../../..");
const jar = path.resolve(process.argv[2] || path.join(root, "backend/target/mailuo-workbench-0.1.0-SNAPSHOT.jar"));
const output = path.resolve(process.argv[3] || path.join(root, "acceptance/product-report/2026-11-27/follow-up/history"));
const baseline = process.argv.includes("--baseline");
const title = "春和巡检服务合同", projectName = "春和巡检实施项目", category = "履约核对";
const turns = [
  ["登记前需要核对哪些资料？", "登记前核对服务范围和起止日期。"],
  ["登记后记录第一次回访。", "已确认第一次回访的讨论内容。"],
  ["恢复后继续核对回访。", "已继续核对本次回访的讨论内容。"],
  ["同部门另一位经办的独立核对。", "这是另一位经办的独立沟通记录。"],
];
const evidence = { mode: baseline ? "pre-fix reproduction" : "regression", model: "本机固定模型回包",
  fixture: {}, checkpoints: [], modelReplies: [], messageTransitions: [], screenshots: [] };
const hash = file => createHash("sha256").update(fs.readFileSync(file)).digest("hex");
function persist() {
  fs.writeFileSync(path.join(output, "readback.json"), JSON.stringify(evidence, null, 2) + "\n");
}
async function capture(page, name) {
  await page.screenshot({ path: path.join(output, name + ".png"), fullPage: true, scale: "css", animations: "disabled" });
  evidence.screenshots.push(name + ".png");
  persist();
}
function fixtureModel() {
  return http.createServer(async (req, res) => {
    try {
      let body = "";
      for await (const buffer of req) body += buffer;
      const messages = JSON.parse(body).messages;
      const latest = [...messages].reverse().find(message => message.role === "user");
      if (process.argv.includes("--reopen")) {
        const input = JSON.parse(latest.content);
        assert.ok(["公司有多少人？","当前有多少在职员工？"].includes(input.prompt));
        evidence.modelReplies.push({question:input.prompt,capability:"employee.count"});
        res.writeHead(200,{"Content-Type":"application/json"});
        res.end(JSON.stringify({id:randomUUID(),model:"history-test",choices:[{index:0,finish_reason:"stop",
          message:{role:"assistant",content:JSON.stringify({capability:"employee.count",subject:""})}}],
          usage:{prompt_tokens:50,completion_tokens:20,total_tokens:70}}));
        return;
      }
      const pair = turns.find(([question]) => JSON.stringify(latest).includes(question));
      assert.ok(pair, "模型应收到当前测试问题");
      evidence.modelReplies.push({ question: pair[0], answer: pair[1] });
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ id: randomUUID(), object: "chat.completion", model: "history-test",
        choices: [{ index: 0, message: { role: "assistant", content: JSON.stringify({ answer: pair[1], section: null, changes: [] }) }, finish_reason: "stop" }],
        usage: { prompt_tokens: 50, completion_tokens: 30, total_tokens: 80 } }));
    } catch (error) {
      evidence.providerError = error.message;
      res.writeHead(500); res.end();
    }
  });
}
async function execute(workbench, modelPort) {
  const { base, scratch, login, admin, request, mongoFixture } = workbench;
  const adminToken = await login(admin);
  const people = ["合同经办", "同部门同事"].map((displayName, index) => ({
    username: "history-" + index + "-" + randomUUID().slice(0, 8), displayName,
    password: randomBytes(24).toString("hex")
  }));
  const write = (route, data, token = adminToken, method = "POST") => request(route, { data, token, method });
  const read = async (route, token) => (await request(route, { token })).json();
  await write("/admin/organizations", { id: "history-team", displayName: "商务部" });
  await write("/admin/positions", { id: "history-position", displayName: "商务经办", organizationId: "history-team" });
  await write("/admin/crm/positions/history-position", { version: 0, capabilities: ["CUSTOMER_MAINTAINER"] }, adminToken, "PUT");
  await write("/admin/access/roles", { id: "history-role", name: "合同经办", version: 0, enabled: true,
    permissions: ["contracts.manage", "contracts.original.read", "projects.read", "projects.manage"] });
  await write("/admin/models/save", { id: "history-model", name: "验收模型", baseUrl: "http://127.0.0.1:" + modelPort + "/v1",
    model: "history-test", apiKey: "fixture-only", enabled: true, version: 0, inputPrice: 0, outputPrice: 0, currency: "CNY", maxOutput: 2048 });
  await write("/admin/models/default", { routeId: "history-model" }, adminToken, "PUT");
  for (const person of people) {
    await write("/admin/accounts", { ...person, personId: person.username, profile: { homeOrganizationId: "history-team" } });
    await write("/admin/appointments", { personId: person.username, positionId: "history-position", effectiveFrom: "2020-01-01T00:00:00Z" });
    await write("/admin/access/grants", { personId: person.username, roleId: "history-role", scope: "DEPARTMENT", organizationIds: ["history-team"] });
    await write("/admin/content-labels?subjectType=PERSON&subjectId=" + person.username, { version: 0, labels: ["FINANCE", "TECHNICAL"] }, adminToken, "PUT");
    await write("/admin/models/allowances", { personId: person.username, routeId: "history-model", dailyLimit: 1000000, enabled: true });
  }
  const [owner, colleague] = await Promise.all(people.map(login));
  await write("/crm/customers", { id: "history-customer", name: "春和巡检", organizationId: "history-team", version: 0, enabled: true }, owner);
  const projectId = randomUUID();
  await write("/projects/" + projectId, { version: 0, name: projectName, organizationId: "history-team", ownerId: people[0].username,
    customerId: "history-customer", templateId: "general", templateVersion: 1, status: "DRAFT", values: {}, required: {}, customFields: [] }, owner, "PUT");
  const draftRoute = "/contracts/intake/working-drafts";
  const draft = await (await write(draftRoute, {}, owner)).json();
  const id = draft.id, review = { number: "", noNumber: false, title, partyA: "", partyB: "", ourSide: null, confirmedFields: [],
    content: { summary: null, technicalExcerpt: null, technicalSource: null, milestones: [], amount: null, currency: null, amountSource: null, payments: [], deliveryCycle: null },
    signedSource: null, fulfillment: null, evidence: [], lifecycle: { signedOn: null, status: "UNRECORDED", effectiveOn: null, note: null } };
  await write(draftRoute + "/" + id, { version: draft.version, fields: { review, suggested: review, customer: null, customerConfirmed: false,
    retryId: null, result: null, notices: [] } }, owner, "PUT");
  const orgPath = "/agent/conversation-organization/";
  const states = ["ACTIVE", "DELETED", "ARCHIVED"];
  async function history(token) {
    return Object.fromEntries(await Promise.all(states.map(async state => {
      const result = await read(orgPath + "history?state=" + state, token);
      assert.equal(result.total, result.items.length);
      assert.ok(result.items.every(row => row.subject.id === id));
      return [state, result.items];
    })));
  }
  function seedLegacyPair() {
    // Replay the two independent storage keys produced by the old release. Only this harness owns the Mongo container.
    const documents = ["CONTRACT_DRAFT", "CONTRACT_FOLLOW_UP"].map((kind, index) => {
      const updatedAt = new Date(Date.now() - (2 - index) * 60000).toISOString();
      const data = { kind, subjectId: id, version: index === 0 ? 3 : 2, category: index === 0 ? category : null,
        projectId: index === 0 ? projectId : null, state: "ACTIVE", updatedAt };
      if (index === 1) data.conversationStarted = true;
      return { _id: JSON.stringify([people[0].username, kind, id]), owner: people[0].username, version: data.version, updatedAt, data: JSON.stringify(data) };
    });
    const actual = JSON.parse(mongoFixture('const docs=' + JSON.stringify(documents) +
      ';for(const row of docs){row.updatedAt=new Date(row.updatedAt);db.conversation_organization.replaceOne({_id:row._id},row,{upsert:true})};' +
      'JSON.stringify(db.conversation_organization.find({_id:{$in:docs.map(row=>row._id)}}).toArray().map(row=>JSON.parse(row.data)))'));
    assert.equal(actual.length, 2);
    evidence.fixture.legacy = actual;
    persist();
  }
  evidence.fixture = { contractId: id, projectId, category, projectName, title, server: base, accountDisplayNames: people.map(p => p.displayName) };
  // Tauri keeps DSH roots outside its WebView profile. Own only previously absent directories for these fresh accounts.
  const appData = path.join(process.env.LOCALAPPDATA, "cn.mailuo.workbench");
  const localRoots = people.flatMap(person => {
    const key = createHash("sha256").update(new URL(base).href + "\0" + person.username).digest("hex");
    return ["harness", "speech-lexicon"].map(name => path.join(appData, name, key));
  });
  for (const dir of localRoots) assert.equal(fs.existsSync(dir), false, "验收账号的本地目录必须是新目录");
  await native(base, scratch, async page => {
    const exact = name => ({ name, exact: true });
    const button = (name, area = page) => area.getByRole("button", exact(name));
    const historyPage = page.locator(".history-page");
    const recent = page.getByRole("navigation", exact("最近对话"));
    const row = historyPage.getByRole("row").filter({ hasText: title });
    async function signIn(person) {
      await page.locator("#username").fill(person.username);
      await page.locator("#password").fill(person.password);
      await button("登录").click();
      await page.locator("#workspace-navigation").waitFor();
    }
    async function switchUser(person) {
      await page.locator(".mw-account").click();
      await page.getByText("退出登录", { exact: true }).click();
      await signIn(person);
    }
    async function ledger() {
      await page.getByRole("link", exact("业务")).click();
      await page.locator(".mw-business-nav").getByRole("link", exact("合同台账")).click();
    }
    async function openHistory() {
      await page.locator(".mw-mode").getByRole("link", exact("对话")).click();
      await page.locator(".mw-chat-nav").getByRole("link", exact("会话管理")).click();
      await historyPage.waitFor();
    }
    async function ready() {
      await page.waitForFunction(() => {
        const input = document.querySelector('textarea[aria-label="合同消息"]');
        return input && !input.disabled;
      });
    }
    async function send(index) {
      await ready();
      await page.getByRole("textbox", exact("合同消息")).fill(turns[index][0]);
      await page.evaluate(([question, answer]) => {
        const peak = { question: 0, answer: 0 };
        const count = (role, text) => Array.from(document.querySelectorAll("article.agent-message-" + role))
          .filter(bubble => bubble.getClientRects().length && bubble.textContent.includes(text)).length;
        const sample = () => {
          peak.question = Math.max(peak.question, count("user", question));
          peak.answer = Math.max(peak.answer, count("assistant", answer));
        };
        const observer = new MutationObserver(sample);
        observer.observe(document.body, { childList: true, characterData: true, subtree: true });
        window.readHistoryQaTransition = () => { sample(); observer.disconnect(); return peak; };
      }, turns[index]);
      await button("发送").click();
      const reply = page.getByText(turns[index][1], { exact: true });
      await reply.first().waitFor({ timeout: 30000 });
      await ready();
      const peak = await page.evaluate(() => window.readHistoryQaTransition());
      evidence.messageTransitions.push({ pageUrl: page.url(), question: turns[index][0], peak }); persist();
      if (!baseline) assert.deepEqual(peak, { question: 1, answer: 1 }, "同一问答在发送到落盘期间最多各显示一个气泡");
      assert.equal(await reply.count(), 1, "发送完成后实际助手消息应只显示一次");
    }
    const recover = () => page.evaluate(() =>
      window.__TAURI_INTERNALS__.invoke("conversation_organization_request", { request: { operation: "recover-local" } }));
    async function checkpoint(name, token, expected, selectedState = "ACTIVE", wantOrganization = true) {
      const actual = await history(token);
      const counts = states.map(state => actual[state].length);
      const checkpoint = { name, counts: Object.fromEntries(states.map((state, i) => [state, counts[i]])), states: actual };
      evidence.checkpoints.push(checkpoint); persist();
      assert.deepEqual(counts, expected, name + " 服务读回");
      if (!baseline) for (const item of Object.values(actual).flat()) {
        assert.equal(item.subject.kind, "CONTRACT_FOLLOW_UP", name + " 登记后的会话入口");
        assert.equal(item.organization.kind, item.subject.kind);
      }
      if (wantOrganization) for (const item of Object.values(actual).flat()) {
        assert.equal(item.organization.category, category, name + " 分类");
        assert.equal(item.organization.projectId, projectId, name + " 项目");
      }
      const count = expected[states.indexOf(selectedState)];
      const selectedLabel = { ACTIVE: "当前对话", DELETED: "已删除", ARCHIVED: "已归档" }[selectedState];
      await historyPage.locator(".history-filters .el-select").filter({ hasText: selectedLabel }).waitFor();
      await page.waitForFunction(({ title, count, sidebarCount, projectName, category, organized }) => {
        const history = document.querySelector(".history-page");
        const rows = [...(history?.querySelectorAll(".el-table__row") || [])];
        const recent = [...document.querySelectorAll('[aria-label="最近对话"] .mw-session')];
        const pagination = history?.querySelector(".project-pagination > span")?.textContent ?? "";
        return pagination.includes("共 " + count + " 条") && !history.querySelector(".el-loading-mask:not([style*='display: none'])") &&
          rows.length === count && rows.every(row => row.innerText.includes(title) && (!organized || (row.innerText.includes(projectName) && row.innerText.includes(category)))) &&
          recent.filter(button => button.title === title).length === sidebarCount;
      }, { title, count, sidebarCount: expected[0], projectName, category, organized: wantOrganization });
      checkpoint.ui = { selectedLabel, footer: await historyPage.locator(".project-pagination > span").innerText(),
        rows: await row.allInnerTexts(), sidebar: await recent.locator(".mw-session").allInnerTexts() };
      await capture(page, name);
    }
    async function checkTurns(visible, absent) {
      await ready();
      const occurrences = [];
      for (const index of visible) for (const line of turns[index]) {
        const match = page.getByText(line, { exact: true });
        await match.first().waitFor();
        const count = await match.count(); occurrences.push({ text: line, count }); assert.equal(count, 1, line);
      }
      for (const index of absent) for (const line of turns[index]) {
        const count = await page.getByText(line, { exact: true }).count(); occurrences.push({ text: line, count }); assert.equal(count, 0, line);
      }
      return { pageUrl: page.url(), occurrences };
    }
    async function verifyContractReopen() {
      const follow = orgPath + "CONTRACT_FOLLOW_UP/" + id;
      const legacy = orgPath + "CONTRACT_DRAFT/" + id;
      const navigate = route => page.evaluate(value => { location.hash = value; }, route);
      async function checkState(state) {
        const data = await history(owner);
        const entries = states.flatMap(key => data[key]);
        assert.equal(entries.length,1);
        const entry = entries[0].organization;
        assert.equal(entry.subjectId,id); assert.equal(entry.state,state);
        assert.equal(entry.projectId,projectId); assert.equal(entry.category,category);
        evidence.checkpoints.push({state,kind:entry.kind,id,version:entry.version,projectId:entry.projectId});
      }
      await signIn(people[0]);
      const started = await (await write(legacy+"/start",{},owner)).json();
      await write(legacy,{version:started.version,category,projectId,state:"DELETED"},owner,"PUT");
      await navigate("/chat/contracts/"+id);
      await button("恢复合同录入对话").click();
      await button("恢复合同录入对话").waitFor({state:"hidden"});
      await checkState("ACTIVE");
      await navigate("/contracts/intake?view=ledger&scope=list");
      const info = await read(draftRoute+"/"+id,owner);
      const contract = await (await write(draftRoute+"/"+id+"/register",{version:info.version,noNumber:false,number:"HT-QA-001",
        title,customerId:"history-customer",partyA:"春和巡检",partyB:"合成服务商",ourSide:"B",content:null,lifecycle:{status:"UNRECORDED"}},owner)).json();
      assert.equal(contract.id,id);
      await navigate("/chat/contracts/"+id+"/follow-up");
      await ready();
      async function sendCount(question) {
        const previousCount = await page.locator("article.agent-message-assistant").count();
        await page.getByRole("textbox",exact("合同消息")).fill(question);
        await page.getByRole("textbox",exact("合同消息")).press("Enter");
        await ready();
        const bubble = page.locator("article.agent-message-assistant").nth(previousCount);
        await bubble.getByText(/当前可见的在职员工有/).first().waitFor();
        const reply = await bubble.innerText();
        assert.match(reply,/在职员工有\s*2\s*人/);
        evidence.messageTransitions.push({question,reply});
      }
      const originalQuestion="公司有多少人？", resumedQuestion="当前有多少在职员工？";
      await sendCount(originalQuestion);
      for (const route of ["ledger","legacy-link"]) {
        await button("删除对话").click();
        await button("删除",page.locator(".el-message-box")).click();
        await button("恢复跟进对话").waitFor();
        await checkState("DELETED");
        await navigate("/contracts/intake?view=ledger&scope=list");
        await button("打开合同对话").first().waitFor();
        if (route==="ledger") await button("打开合同对话").first().click();
        else await navigate("/chat/contracts/"+id);
        await button("恢复跟进对话").waitFor();
        assert.equal(await page.getByRole("textbox",exact("合同消息")).count(),0);
        await checkState("DELETED");
        await capture(page,"deleted-"+route);
        await button("恢复跟进对话").click();
        await ready();
        await checkState("ACTIVE");
        assert.equal((await read(follow,owner)).kind,"CONTRACT_FOLLOW_UP");
      }
      assert.equal(await page.getByText(originalQuestion,{exact:true}).count(),1);
      await sendCount(resumedQuestion);
      await navigate("/contracts/intake?view=ledger&scope=list");
      await button("打开合同对话").first().click();
      await ready();
      for (const question of [originalQuestion,resumedQuestion])
        assert.equal(await page.getByText(question,{exact:true}).count(),1);
      await checkState("ACTIVE");
      await capture(page,"restored");
      const canonical = await read(follow,owner);
      assert.deepEqual(await read(legacy,owner),canonical);
      assert.deepEqual((await history(colleague)).ACTIVE,[]);
    }
    try {
      if (process.argv.includes("--reopen")) return await verifyContractReopen();
      await signIn(people[0]); evidence.native.pageUrl = page.url(); await ledger();
      await button("未完成录入").click();
      await button("继续填写", page.getByRole("row").filter({ hasText: title })).click();
      await button("继续对话").click();
      await send(0); await openHistory();
      await button("整理", row).press("Enter");
      await page.getByRole("dialog", exact("整理对话")).getByLabel("对话分类", { exact: true }).fill(category);
      await option(page, "对话归属项目", projectName);
      await button("保存整理").click();
      await row.getByText(projectName, { exact: true }).waitFor();
      const info = await read(draftRoute + "/" + id, owner);
      const reg = await (await write(draftRoute + "/" + id + "/register", { version: info.version, noNumber: false, number: "HT-QA-001",
        title, customerId: "history-customer", partyA: "春和巡检", partyB: "合成服务商", ourSide: "B", content: null, lifecycle: { status: "UNRECORDED" } }, owner)).json();
      assert.equal(reg.id, id);
      await ledger();
      await button("打开合同对话", page.getByRole("row").filter({ hasText: title })).click();
      await send(1);
      seedLegacyPair();
      evidence.afterLegacyRepair = await recover();
      await openHistory();
      if (baseline) {
        await checkpoint("01-legacy-duplicate-current", owner, [2, 0, 0], "ACTIVE", false);
        // The blank category belongs to the newer follow-up row in the recorded legacy case.
        await button("删除", row.filter({ hasText: "未分类" })).click();
        await button("删除", page.locator(".el-message-box")).click();
        await row.filter({ hasText: "未分类" }).waitFor({ state: "hidden" });
        evidence.afterDeleteRepair = await recover();
        await checkpoint("02-legacy-current-after-delete", owner, [1, 1, 0], "ACTIVE", false);
        await option(page, "历史状态", "已删除");
        await checkpoint("03-legacy-deleted", owner, [1, 1, 0], "DELETED", false);
        return;
      }
      await checkpoint("01-current", owner, [1, 0, 0]);
      await button("删除", row).click();
      await button("删除", page.locator(".el-message-box")).click();
      await row.waitFor({ state: "hidden" });
      await checkpoint("02-deleted-current", owner, [0, 1, 0]);
      await option(page, "历史状态", "已删除");
      await checkpoint("03-deleted-list", owner, [0, 1, 0], "DELETED");
      evidence.afterDeleteRepair = await recover();
      assert.equal(evidence.afterDeleteRepair.recovered, 0);
      await button("刷新", historyPage).click();
      await checkpoint("04-deleted-after-recovery", owner, [0, 1, 0], "DELETED");
      await button("恢复", row).click(); await row.waitFor({ state: "hidden" });
      await checkpoint("05-restored-deleted-list", owner, [1, 0, 0], "DELETED");
      await option(page, "历史状态", "当前对话");
      await checkpoint("06-restored-current", owner, [1, 0, 0]);
      await page.reload(); await historyPage.waitFor();
      evidence.afterRestoreRepair = await recover();
      assert.equal(evidence.afterRestoreRepair.recovered, 0);
      await button("刷新", historyPage).click();
      await checkpoint("07-reloaded-recovered", owner, [1, 0, 0]);
      await button(title, row).click();
      await page.waitForURL(url => url.hash === "#/chat/contracts/" + id + "/follow-up");
      evidence.ownerReopenedFromHistory = await checkTurns([0, 1], [3]);
      await send(2);
      await openHistory(); await button(title, recent).click();
      evidence.ownerReopenedFromSidebar = await checkTurns([0, 1, 2], [3]);
      await capture(page, "08-owner-messages");
      await openHistory(); await button("归档", row).click(); await row.waitFor({ state: "hidden" });
      evidence.afterArchiveRepair = await recover(); await option(page, "历史状态", "已归档");
      assert.equal(evidence.afterArchiveRepair.recovered, 0);
      await checkpoint("09-archived", owner, [0, 0, 1], "ARCHIVED");
      await button("移回当前", row).click(); await row.waitFor({ state: "hidden" });
      await switchUser(people[1]); await openHistory();
      await checkpoint("10-colleague-initial", colleague, [0, 0, 0], "ACTIVE", false);
      await ledger(); await button("打开合同对话", page.getByRole("row").filter({ hasText: title })).click();
      await checkTurns([], [0, 1, 2]); await send(3);
      await openHistory(); await checkpoint("11-colleague-history", colleague, [1, 0, 0], "ACTIVE", false);
      const colleagueEntry = (await history(colleague)).ACTIVE[0].organization;
      assert.equal(colleagueEntry.category, null); assert.equal(colleagueEntry.projectId, null);
      await button(title, row).click();
      evidence.colleague = await checkTurns([3], [0, 1, 2]);
      await capture(page, "12-colleague-messages");
      await switchUser(people[0]); await openHistory();
      await checkpoint("13-owner-relogin", owner, [1, 0, 0]);
      await button(title, row).click();
      evidence.ownerAfterColleague = await checkTurns([0, 1, 2], [3]);
      assert.equal(evidence.modelReplies.length, 4);
    } catch (failure) {
      evidence.failure = String(failure.message);
      evidence.failureRoute = new URL(page.url()).hash;
      evidence.failureText = (await page.locator("body").innerText()).slice(-2500);
      await capture(page, "failure").catch(() => {});
      throw failure;
    }
  }).finally(() => {
    for (const dir of localRoots) fs.rmSync(dir, { recursive: true, force: true, maxRetries: 6, retryDelay: 150 });
    evidence.localTestProfilesRemoved = localRoots.every(dir => !fs.existsSync(dir));
  });
}
async function run() {
  fs.mkdirSync(output, { recursive: true });
  evidence.jar = { filename: path.basename(jar), sha256: hash(jar) };
  const exe = process.env.MAILUO_UI_CLIENT || path.join(root, "frontend/src-tauri/target/debug/mailuo-workbench-desktop.exe");
  evidence.native = { filename: path.basename(exe), sha256: hash(exe) };
  const model = fixtureModel();
  model.listen(0, "127.0.0.1"); await once(model, "listening");
  try {
    await withIsolatedWorkbench(workbench => execute(workbench, model.address().port), { javaEnv: {
      MAILUO_SPEECH_COMMAND: "[]", MAILUO_SPEECH_TTS_COMMAND: "[]", MAILUO_SPEECH_PROOFREAD_COMMAND: "[]"
    } });
    evidence.status = baseline ? "reproduced" : "passed";
  } catch (failure) { evidence.status = "failed"; evidence.failure ||= String(failure.message); throw failure; }
  finally { persist(); model.closeAllConnections(); await new Promise(resolve => model.close(resolve)); }
}
run().catch(error => { console.error(error.stack); process.exitCode = 1; });
