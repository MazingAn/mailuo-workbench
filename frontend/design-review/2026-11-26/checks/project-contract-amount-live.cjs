"use strict";
const assert = require("node:assert/strict");
const fs = require("node:fs");
const http = require("node:http");
const path = require("node:path");
const { randomBytes, randomUUID } = require("node:crypto");
const { once } = require("node:events");
const { setTimeout: delay } = require("node:timers/promises");
const { native } = require("../../2026-11-25/checks/projects-live.cjs");
const { withIsolatedWorkbench } = require("E:/mailuo-workbench/dev/verify-sop.cjs");

const question = "虚拟演练与评估系统这个项目的合同造价是多少钱？";
const amount = "123456.78";
const report = { checks: [], timings: [], limits: ["隔离 Java 和真实 Tauri WebView，合成的合同及测试账号", "模型端采用固定流式回包，数字只反映本机受控验收"] };
let modelCalls = 0;
let onFinalize;
const received = [];
const provider = http.createServer(async (request, response) => {
  for await (const chunk of request) { void chunk; }
  modelCalls++;
  response.writeHead(200, { "Content-Type": "text/event-stream" });
  const frame = (delta, reason) => response.write("data: " + JSON.stringify({
    id: "qa", object: "chat.completion.chunk", created: 1, model: "qa",
    choices: [{ index: 0, delta, finish_reason: reason }],
  }) + "\n\n");
  await delay(180);
  frame({ role: "assistant", content: "已收到问题。" }, null);
  await delay(220);
  frame({ content: "这是联调模型的固定文本。" }, null);
  frame({}, "stop");
  response.end("data: [DONE]\n\n");
});
const listen = async server => {
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  return "http://127.0.0.1:" + server.address().port;
};
function check(name) { report.checks.push(name); console.log("通过 " + name); }
async function fixture({ request, login, admin }) {
  const manager = await login(admin);
  const write = async (route, data, token = manager, method = "POST") => {
    const body = await (await request(route, { token, method, data })).text();
    return body ? JSON.parse(body) : null;
  };
  const read = async (route, token) => (await request(route, { token })).json();
  const users = {};
  const dept = "amount-qa-org";
  await write("/admin/organizations", { id: dept, displayName: "价款联调部门" });
  await write("/admin/positions", { id: "amount-qa-position", displayName: "合同经办", organizationId: dept });
  for (const [key, actions, labels] of [
    ["seller", ["projects.read", "projects.manage", "contracts.manage", "contracts.original.read"], ["FINANCE", "TECHNICAL"]],
    ["reviewer", ["approvals.review", "contracts.original.read"], ["FINANCE", "TECHNICAL"]],
    ["reader", ["projects.read"], ["FINANCE"]],
  ]) {
    const username = "amount-qa-" + key;
    const password = randomBytes(24).toString("hex");
    await write("/admin/accounts", { username, password, personId: username, displayName: username, profile: { homeOrganizationId: dept } });
    await write("/admin/appointments", { personId: username, positionId: "amount-qa-position", effectiveFrom: "2020-01-01T00:00:00Z" });
    await write("/admin/access/roles", { id: username, name: username, permissions: actions, version: 0, enabled: true });
    await write("/admin/access/grants", { personId: username, roleId: username, scope: "DEPARTMENT", organizationIds: [dept] });
    await write("/admin/content-labels?subjectType=PERSON&subjectId=" + username, { version: 0, labels }, manager, "PUT");
    users[key] = { username, password, token: await login({ username, password }) };
  }
  await write("/admin/crm/positions/amount-qa-position", { version: 0, capabilities: ["CUSTOMER_MAINTAINER"] }, manager, "PUT");
  const seller = users.seller.token;
  const reviewer = users.reviewer.token;
  await write("/crm/customers", { id: "amount-qa-customer", name: "联调示例客户", organizationId: dept, version: 0, enabled: true }, seller);
  const contractId = randomUUID();
  const contractPath = "/contracts/" + contractId;
  await write("/contracts/register", { id: contractId, number: "QA-AMOUNT-01", title: "虚拟演练与评估系统联调合同", customerId: "amount-qa-customer", version: 0 }, seller);
  const draft = await write(contractPath + "/draft", { revision: 0, amount, currency: "CNY", amountSource: "第二条 合同总价", technicalExcerpt: "联调技术内容", technicalSource: "第三条" }, seller, "PUT");
  const original = await (await request(contractPath + "/original?revision=" + draft.contract.revision + "&filename=test.txt", {
    token: seller, method: "PUT", bytes: Buffer.from("第二条 合同总价 123456.78 CNY\n第三条 联调技术内容"),
  })).json();
  const submitted = await write(contractPath + "/submit", { contractId, revision: original.contract.revision, confirmed: true }, seller);
  assert.equal((await write(contractPath + "/decision", { revision: submitted.revision, approve: true, confirmed: true }, reviewer)).status, "APPROVED");
  const template = (await read("/projects/templates", seller)).find(row => row.id === "software-development");
  async function project(name, link) {
    const id = randomUUID();
    await write("/projects/" + id, { version: 0, name, organizationId: dept, ownerId: users.seller.username,
      customerId: "amount-qa-customer", templateId: template.id, templateVersion: template.version,
      status: "DRAFT", values: {}, required: {}, customFields: [] }, seller, "PUT");
    if (link) await write("/projects/" + id + "/contracts/" + contractId,
      { version: 1, contractRevision: submitted.revision, role: "主合同", confirmed: true }, seller, "PUT");
    return id;
  }
  const projectId = await project("虚拟演练与评估系统", true);
  await project("同名联调项目", false);
  await project("同名联调项目", false);
  await write("/admin/access/roles", { id: "amount-qa-finance", name: "联调金额查询", permissions: ["contracts.finance.read"], version: 0, enabled: true });
  await write("/admin/models/save", { id: "amount-qa-model", name: "联调固定模型", baseUrl: "http://127.0.0.1:" + provider.address().port + "/v1",
    model: "qa", apiKey: "fixture-only", enabled: true, version: 0, inputPrice: 0, outputPrice: 0, currency: "CNY", maxOutput: 2048 });
  await request("/admin/models/default", { token: manager, method: "PUT", data: { routeId: "amount-qa-model" } });
  await write("/admin/models/allowances", { personId: users.reader.username, routeId: "amount-qa-model", dailyLimit: 1000000, enabled: true });
  const grant = async () => {
    await write("/admin/access/grants", { personId: users.reader.username, roleId: "amount-qa-finance", scope: "DEPARTMENT", organizationIds: [dept] });
    const grants = await write("/admin/access/grants/list", { personId: users.reader.username });
    return grants.find(row => row.roleId === "amount-qa-finance");
  };
  const revoke = id => request("/admin/access/grants/revoke", { token: manager, data: { id } });
  return { users, grant, revoke, projectId, contractId, read, write };
}
async function proxyFor(base) {
  const proxy = http.createServer(async (request, response) => {
    try {
      const chunks = [];
      for await (const chunk of request) chunks.push(chunk);
      const data = Buffer.concat(chunks);
      const route = request.url;
      const record = { route, at: performance.now() };
      received.push(record);
      if (route.endsWith("/finalize") && onFinalize) {
        const hook = onFinalize;
        onFinalize = undefined;
        await hook();
      }
      const headers = { ...request.headers };
      delete headers.host;
      delete headers["content-length"];
      const upstream = await fetch(base + route, { method: request.method, headers, ...(data.length ? { body: data } : {}) });
      record.status = upstream.status;
      response.writeHead(upstream.status, Object.fromEntries([...upstream.headers].filter(([key]) =>
        !["connection", "content-encoding", "content-length", "transfer-encoding"].includes(key))));
      if (upstream.body) for await (const chunk of upstream.body) response.write(chunk);
      record.end = performance.now();
      response.end();
    } catch (error) {
      if (response.destroyed) return;
      report.proxyFailure = error.message;
      if (response.headersSent) response.destroy();
      else response.writeHead(502).end(String(error));
    }
  });
  return { proxy, url: await listen(proxy) };
}
async function signIn(page, user) {
  await page.locator("#username").fill(user.username);
  await page.locator("#password").fill(user.password);
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await page.locator("#workspace-navigation").waitFor();
  await page.getByRole("link", { name: "对话", exact: true }).click();
}
const assistant = page => page.locator(".agent-message-assistant .agent-message-content");
async function startQuestion(page, text) {
  await page.waitForFunction(() => !document.querySelector('.general-chat textarea[aria-label="普通消息"]')?.disabled);
  await page.getByRole("button", { name: "新建对话", exact: true }).click();
  await page.getByRole("textbox", { name: "普通消息", exact: true }).fill(text);
  await page.evaluate(() => {
    window.amountQa = {};
    window.amountQaObserver?.disconnect();
    const sample = () => {
      const replies = [...document.querySelectorAll(".agent-message-assistant .agent-message-content")];
      const state = window.amountQa;
      const now = performance.now() - state.start;
      if (replies.some(el => el.querySelector(".markdown-body, .message-markdown")) && state.first === undefined) state.first = now;
      if (replies.some(el => /固定文本|登记版本/.test(el.textContent)) && state.complete === undefined) state.complete = now;
      if (document.querySelector(".general-chat .speech-output-bars") && state.audio === undefined) state.audio = now;
    };
    window.amountQaObserver = new MutationObserver(sample);
    window.amountQaObserver.observe(document.body, { childList: true, characterData: true, subtree: true });
    document.addEventListener("click", () => { window.amountQa.start = performance.now(); }, { once: true, capture: true });
  });
  await page.getByRole("button", { name: "发送", exact: true }).click();
}
const chatId = page => page.url().match(/#\/chat\/([a-f0-9-]+)/)?.[1];
async function speechMode(page) {
  if (!process.env.MAILUO_AMOUNT_AUDIO) {
    await page.getByRole("button", { name: "朗读方式", exact: true }).click();
    const menu = page.getByRole("menuitem", { name: /随回复朗读/ });
    if ((await menu.textContent()).includes("✓")) await menu.click();
    else await page.keyboard.press("Escape");
  }
}
async function timing(page, text, expected, stage) {
  const start = received.length;
  await startQuestion(page, text);
  await assistant(page).getByText(expected, { exact: false }).waitFor();
  await page.waitForFunction(() => Number.isFinite(window.amountQa.complete));
  const first = await page.evaluate(() => window.amountQa.first ?? performance.now() - window.amountQa.start);
  if (process.env.MAILUO_AMOUNT_AUDIO) {
    if (stage !== "改造前合同问句") {
      await page.waitForFunction(() => window.amountQa.audio !== undefined || document.querySelector(".speech-notice"), { timeout: 90000 }).catch(() => {});
    }
  }
  const dom = await page.evaluate(() => ({ ...window.amountQa,
    audioError: document.querySelector(".general-chat .speech-notice")?.textContent?.trim(),
  }));
  const calls = received.slice(start);
  const finish = calls.find(call => call.route.endsWith("/finalize")) ??
    calls.find(call => call.route === "/api/v1/model/chat/completions");
  const backendMs = finish?.end && Math.round(finish.end - calls[0].at);
  const speech = calls.filter(call => call.route === "/api/v1/speech/stream").map(call => call.status);
  report.timings.push({ stage, firstTextMs: Math.round(first), completeTextMs: Math.round(dom.complete), firstPlaybackMs: dom.audio === undefined ? null : Math.round(dom.audio), audioError: dom.audioError, speech, backendMs, modelCalls });
  const stop = page.getByRole("button", { name: "停止朗读", exact: true });
  if (await stop.count()) await stop.last().click();
}
async function main() {
  await listen(provider);
  const audio = process.env.MAILUO_AMOUNT_AUDIO;
  const speechCommand = audio === 'windows' ? ['powershell.exe', '-NoProfile', '-NonInteractive', '-EncodedCommand',
    Buffer.from(fs.readFileSync(path.join(__dirname, 'amount-qa-windows-voice.ps1'), 'utf8'), 'utf16le').toString('base64')] : [
    'wsl.exe', '--cd', '/', '-e', 'env', 'MAILUO_SPEECH_DEVICE=cpu',
    '/mnt/e/AI/tools/mailuo-speech/tts-venv/bin/python', '-u', '/mnt/e/mailuo-workbench/backend/speech/qwen_worker.py',
  ];
  if (audio === 'windows') report.limits.push('使用隔离 Windows 中文语音合成器，首音为 WebView 播放状态，未测正式千问 CUDA 音色');
  try {
    await withIsolatedWorkbench(async context => {
      const { users, grant, revoke, read, contractId, projectId } = await fixture(context);
      const { proxy, url } = await proxyFor(context.base);
      try {
        const next = process.env.MAILUO_UI_CLIENT;
        const baseline = process.env.MAILUO_AMOUNT_BASELINE;
        if (baseline) {
          process.env.MAILUO_UI_CLIENT = baseline;
          await native(url, context.scratch, async page => {
            await signIn(page, users.reader);
            await speechMode(page);
            await timing(page, "你好，请简短答复", "已收到问题", "改造前普通对话");
            await timing(page, question, "已收到问题", "改造前合同问句");
          });
          process.env.MAILUO_UI_CLIENT = next;
        }
        await native(url, context.scratch, async page => {
          await signIn(page, users.reader);
          await speechMode(page);
          const token = users.reader.token;
          const deniedSpeech = received.filter(row => /speech.*stream/.test(row.route)).length;
          await startQuestion(page, question);
          await page.getByRole("alert").filter({ hasText: "无权" }).waitFor();
          assert.equal((await read("/agent/conversations/" + chatId(page), token)).turns.length, 0);
          assert.equal(await assistant(page).getByText(amount, { exact: false }).count(), 0);
          assert.equal(received.filter(row => /speech.*stream/.test(row.route)).length, deniedSpeech);
          check("真实客户端无金额权限，正文、朗读和历史无金额");
          await startQuestion(page, "同名联调项目这个项目的合同金额是多少？");
          await assistant(page).getByText(/找到同名项目/).waitFor();
          check("同名项目提示引用选择");
          const financialGrant = await grant();
          const oldModelCalls = modelCalls;
          await timing(page, question, amount, "改造后合同问句");
          const allowedPath = "/agent/conversations/" + chatId(page);
          const allowed = await read(allowedPath, token);
          assert.equal(allowed.turns.length, 1);
          assert.equal(allowed.turns[0].references[0].id, projectId + ":" + contractId);
          assert.equal(modelCalls, oldModelCalls);
          await page.getByRole("button", { name: /引用来源（1）/ }).click();
          await page.getByRole("button", { name: /合同金额依据.*QA-AMOUNT-01/ }).click();
          await page.getByText("金额依据：第二条 合同总价", { exact: false }).waitFor();
          await page.keyboard.press("Escape");
          check("正式金额、币种、合同编号和来源；Java保存且未调用模型");
          const beforeRevokeSpeech = received.filter(row => /speech.*stream/.test(row.route)).length;
          let observedPending = false;
          onFinalize = async () => {
            await page.getByText("正在查阅资料…", { exact: true }).waitFor();
            assert.equal(await assistant(page).getByText(amount, { exact: false }).count(), 0);
            assert.equal((await read("/agent/conversations/" + chatId(page), token)).turns.length, 0);
            observedPending = true;
            await revoke(financialGrant.id);
          };
          await startQuestion(page, question);
          await page.getByRole("alert").filter({ hasText: "无权" }).waitFor();
          assert.ok(observedPending);
          assert.equal(await assistant(page).getByText(amount, { exact: false }).count(), 0);
          assert.equal((await read("/agent/conversations/" + chatId(page), token)).turns.length, 0);
          assert.equal(received.filter(row => /speech.*stream/.test(row.route)).length, beforeRevokeSpeech);
          const hidden = await read(allowedPath, token);
          assert.equal(hidden.turns.length, 0);
          assert.equal(hidden.hiddenTurns, 1);
          check("真实撤权卡在前后处理之间，未发布未朗读未保存，历史也隐藏");
          await timing(page, "你好，请简短答复", "已收到问题", "改造后普通对话");
          check("普通对话保留客户端 Harness 流式入口");
        });
      } finally { proxy.closeAllConnections(); proxy.close(); }
    }, audio ? { javaEnv: { MAILUO_SPEECH_TTS_COMMAND: JSON.stringify(speechCommand) } } : {});
  } finally { provider.closeAllConnections(); provider.close(); }
}
main().catch(error => { report.error = error.message; console.error(error.stack); process.exitCode = 1; }).finally(() => {
  fs.writeFileSync(process.env.MAILUO_AMOUNT_REPORT || path.join(__dirname, "../project-contract-amount-live-results.json"), JSON.stringify(report, null, 2));
});
