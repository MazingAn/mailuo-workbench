// Run with a Spring Boot JAR path and optional --baseline. All mutable business data is synthetic and isolated.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const { once } = require('node:events');
const { createHash, randomBytes } = require('node:crypto');
const { setTimeout: delay } = require('node:timers/promises');
const root = path.resolve(__dirname, '../../../..');
const { withIsolatedWorkbench } = require(path.join(root, 'dev/verify-sop.cjs'));
const { native } = require('../../2026-11-25/checks/projects-live.cjs');
const q = [
  '你好，你能识别我说的话吗？如果能识别我说的话，你告诉我，我们公司现在有多少人，分别是谁。',
  '那你帮我查一下市场部是谁在负责？目前。',
  '那研发部现在谁负责？',
];
const baseline = process.argv.includes('--baseline');
const workplaceOnly = process.argv.includes('--workplace');
const phase = baseline ? 'before' : workplaceOnly ? 'workplace' : 'after';
const folder = path.join(root, 'acceptance/用户与组织/2026-11-28/普通对话组织查询');
const jar = path.resolve(process.argv[2]);
const exe = process.env.MAILUO_UI_CLIENT || path.join(root, baseline
  ? 'runtime/workstation/releases/20261128-ledger-ui/mailuo-workbench-desktop.exe'
  : 'runtime/workstation/staging/20261128-directory-answers/mailuo-workbench-desktop.exe');
const marker = '这是本机验收模型的固定答复';
const ordinary = '请用一句话解释为什么秋天有些树叶会变黄。';
const staffNames = ['方桥', '孟禾', '舒榆', '祁杉', '兰桐'];
const report = { phase, at: new Date().toISOString(), input: '真实 Tauri WebView 输入框',
  databases: '一次性 PostgreSQL / MongoDB 容器', fixture: '合成人员和部门', runs: [] };
let modelCalls = 0;
const modelObservations = [];

async function listen(server) {
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  return 'http://127.0.0.1:' + server.address().port;
}
async function close(server) {
  const closed = once(server, 'close');
  server.close();
  server.closeAllConnections();
  await closed;
}
async function bodyOf(request) {
  const chunks = [];
  for await (const chunk of request) chunks.push(chunk);
  return Buffer.concat(chunks);
}
function modelProbe() {
  return http.createServer(async (request, response) => {
    const body = JSON.parse((await bodyOf(request)).toString('utf8') || '{}');
    modelCalls++;
    const serialized = JSON.stringify(body);
    modelObservations.push({ ordinary: serialized.includes(ordinary), leakedNames: staffNames.filter(name => serialized.includes(name)),
      containedSource: serialized.includes('WORKPLACE_DIRECTORY') });
    const head = { id: 'local-directory-probe', model: 'local-probe', created: 1 };
    if (!body.stream) {
      response.writeHead(200, { 'Content-Type': 'application/json' });
      return response.end(JSON.stringify({ ...head, object: 'chat.completion',
        choices: [{ index: 0, message: { role: 'assistant', content: marker }, finish_reason: 'stop' }] }));
    }
    response.writeHead(200, { 'Content-Type': 'text/event-stream' });
    for (const [delta, finish_reason] of [[{ role: 'assistant', content: marker }, null], [{}, 'stop']]) {
      response.write('data: ' + JSON.stringify({ ...head, object: 'chat.completion.chunk', choices: [{ index: 0, delta, finish_reason }] }) + '\n\n');
    }
    response.end('data: [DONE]\n\n');
  });
}
function observe(base, calls) {
  return http.createServer(async (request, response) => {
    try {
      const data = await bodyOf(request);
      const headers = { ...request.headers };
      delete headers.host; delete headers['content-length'];
      const upstream = await fetch(base + request.url, { method: request.method, headers, ...(data.length ? { body: data } : {}) });
      const responseHeaders = Object.fromEntries([...upstream.headers].filter(([name]) =>
        !['connection', 'content-length', 'content-encoding', 'transfer-encoding'].includes(name)));
      response.writeHead(upstream.status, responseHeaders);
      if (request.url.includes('/general-turn/')) {
        const body = await upstream.text();
        const op = request.url.endsWith('/prepare') ? 'prepare' : 'finalize';
        calls.push({ op, status: upstream.status, ...(op === 'prepare' ? { mode: JSON.parse(body).mode } : {}) });
        return response.end(body);
      }
      if (upstream.body) for await (const chunk of upstream.body) response.write(chunk);
      response.end();
    } catch (error) {
      if (response.headersSent) response.destroy();
      else response.writeHead(502).end('隔离转发失败');
    }
  });
}
async function fixture(context, providerUrl) {
  const admin = await context.login(context.admin);
  const write = (url, data, method = 'POST') => context.request(url, { token: admin, method, data });
  const dept = [{ id: 'qa-market', displayName: '市场营销部' }, { id: 'qa-dev', displayName: '研发部' }];
  for (const row of dept) await write('/admin/organizations', row);
  await write('/admin/access/roles', { id: 'qa-roster-read', name: '人员可读', permissions: ['directory.read'], version: 0, enabled: true });
  const accounts = {};
  for (const [id, displayName, organizationId, scope] of [
    ['qa-market-reader', '方桥', dept[0].id, 'EMPLOYEE'], ['qa-all-reader', '孟禾', dept[1].id, 'ALL'],
  ]) {
    const credentials = { username: id, password: randomBytes(24).toString('hex') };
    await write('/admin/accounts', { ...credentials, personId: id, displayName, profile: { homeOrganizationId: organizationId, employmentStatus: 'ACTIVE' } });
    if (scope === 'ALL') await write('/admin/access/grants', { personId: id, roleId: 'qa-roster-read', scope, organizationIds: [] });
    accounts[scope] = { ...credentials, token: await context.login(credentials) };
  }
  for (const [id, displayName, homeOrganizationId, employmentStatus] of [
    ['qa-marketing-head', '舒榆', dept[1].id, 'ACTIVE'], ['qa-other', '祁杉', dept[1].id, 'PROBATION'],
    ['qa-departed', '兰桐', dept[0].id, 'LEFT'],
  ]) await write('/admin/people', { id, displayName, profile: { homeOrganizationId, employmentStatus } });
  await write('/admin/organizations/update', { ...dept[0], managerPersonId: 'qa-marketing-head' });
  await write('/admin/positions', { id: 'qa-engineer', displayName: '应用工程师', organizationId: dept[1].id });
  await write('/admin/appointments', { personId: 'qa-marketing-head', positionId: 'qa-engineer', effectiveFrom: '2020-01-01T00:00:00Z' });
  await write('/admin/models/save', { id: 'local-directory-probe', name: '本机联调模型', baseUrl: providerUrl + '/v1',
    model: 'local-probe', apiKey: 'local-fixture', enabled: true, version: 0, inputPrice: 0, outputPrice: 0, currency: 'CNY', maxOutput: 1000 });
  await write('/admin/models/default', { routeId: 'local-directory-probe' }, 'PUT');
  for (const { username } of Object.values(accounts)) await write('/admin/models/allowances', {
    personId: username, routeId: 'local-directory-probe', dailyLimit: 1000000, enabled: true,
  });
  return accounts;
}
async function loginAndOpen(page, account) {
  await page.locator('#username').fill(account.username);
  await page.locator('#password').fill(account.password);
  await page.getByRole('button', { name: '登录', exact: true }).click();
  const box = page.getByRole('textbox', { name: '普通消息', exact: true });
  await page.locator('#workspace-navigation').waitFor();
  if (!(await box.isVisible())) {
    const open = page.getByRole('button', { name: '新建对话', exact: true });
    if (await open.isVisible()) await open.click();
    else await page.getByRole('link', { name: '对话', exact: true }).click();
  }
  await box.waitFor();
  assert.equal(await page.locator('.agent-message-user').count(), 0);
  await page.getByRole('button', { name: '朗读方式', exact: true }).click();
  const auto = page.getByRole('menuitem', { name: /随回复朗读/ });
  if ((await auto.textContent()).includes('✓')) await auto.click();
  else await page.keyboard.press('Escape');
  return box;
}
async function replay(context, base, calls, scope, account) {
  const read = async url => (await context.request(url, { token: account.token })).json();
  const directory = await (await context.request('/admin/directory', { token: await context.login(context.admin) })).json();
  const people = directory.people.filter(row => !row.superAdmin && row.actions.includes('profile.read') && row.profile.employmentStatus !== 'LEFT');
  const names = people.map(row => row.displayName).sort();
  assert.equal(names.length, 4);
  const leader = directory.organizations.find(row => row.displayName === '市场营销部').managerDisplayName;
  assert.equal(leader, '舒榆');
  const current = { scope, expectedPeople: names, expectedManager: leader, turns: [] };
  report.runs.push(current);
  await native(base, context.scratch, async page => {
    const box = await loginAndOpen(page, account);
    let chatId;
    const questions = baseline ? q.slice(0, 2) : scope === 'ALL' ? [...q, ordinary] : q;
    for (const [index, prompt] of questions.entries()) {
      const start = Date.now(), cursor = calls.length, beforeModel = modelCalls;
      if (prompt === ordinary) {
        await page.reload();
        await page.locator('.agent-message-assistant .message-markdown').nth(questions.length - 2).waitFor();
      }
      await box.fill(prompt);
      await page.getByRole('button', { name: '发送', exact: true }).click();
      await page.waitForURL(/#\/chat\/[\da-f-]+/);
      const id = page.url().match(/#\/chat\/([\da-f-]+)/)[1];
      chatId ??= id;
      assert.equal(id, chatId);
      let saved;
      while (Date.now() - start < 35000) {
        const history = await read('/agent/conversations/' + id);
        saved = history.turns[index];
        if (saved) break;
        const error = await page.locator('.general-chat [role=alert]').allTextContents();
        if (error.length) throw Error('页面提示：' + error.join(' '));
        await delay(150);
      }
      assert.ok(saved, '没有保存当前轮次 ' + JSON.stringify(calls.slice(cursor)));
      assert.equal(saved.prompt, prompt);
      const ui = page.locator('.agent-message-assistant .message-markdown').nth(index);
      await ui.waitFor({ state: 'visible' });
      const text = await ui.innerText();
      const trace = calls.slice(cursor);
      const deltaModel = modelCalls - beforeModel;
      current.turns.push({ prompt, response: saved.response, renderedText: text, trace, modelRequests: deltaModel, elapsedMs: Date.now() - start });
      if (baseline) {
        assert.ok(deltaModel > 0 && text.includes(marker));
        assert.deepEqual(trace, [{ op: 'prepare', mode: 'HARNESS', status: 200 }]);
      } else if (prompt === ordinary) {
        assert.ok(deltaModel >= 1 && text.includes(marker), '普通问题应交给模型');
        assert.deepEqual(trace, [{ op: 'prepare', mode: 'HARNESS', status: 200 }]);
        const probes = modelObservations.slice(beforeModel);
        assert.ok(probes.some(row => row.ordinary));
        for (const probe of probes) {
          assert.deepEqual(probe.leakedNames, [], '普通提问携带了前轮通讯录姓名');
          assert.equal(probe.containedSource, false, '普通提问携带了目录来源');
        }
        current.afterReloadModelProbe = probes;
      } else {
        assert.deepEqual(trace, [{ op: 'prepare', mode: 'PUBLISH', status: 200 }, { op: 'finalize', status: 200 }]);
        assert.equal(deltaModel, 0);
        for (const reply of [text, saved.response]) {
          if (index === 0) {
            assert.match(reply, new RegExp(names.length + '\\s*(?:名|人|位)'));
            for (const name of names) assert.ok(reply.includes(name), '漏列可见员工 ' + name);
            assert.ok(!reply.includes('兰桐'), '列入了离职员工');
          } else if (index === 1) {
            assert.ok(reply.includes('市场营销部') && reply.includes(leader));
          } else {
            assert.ok(reply.includes('研发部'));
            assert.match(reply, /未(?:设置|指定|填|登记|配置|任命|分配)|尚无|暂无|没有(?:设置|登记|指定)/);
            for (const name of names) assert.ok(!reply.includes(name), '将其他员工当成了研发部负责人');
          }
        }
        if (index === 0 && scope === 'ALL') {
          await ui.scrollIntoViewIfNeeded();
          current.rosterScreenshot = 'after-roster.png';
          await page.screenshot({ path: path.join(folder, current.rosterScreenshot), scale: 'css', animations: 'disabled' });
        }
        if (index === 1 && scope === 'ALL') {
          await ui.scrollIntoViewIfNeeded();
          current.managerScreenshot = 'after-manager.png';
          await page.screenshot({ path: path.join(folder, current.managerScreenshot), scale: 'css', animations: 'disabled' });
        }
      }
    }
    const screenshot = phase + '-' + scope.toLowerCase() + '.png';
    await page.screenshot({ path: path.join(folder, screenshot), scale: 'css', animations: 'disabled' });
    current.screenshot = screenshot;
    const history = await read('/agent/conversations/' + chatId);
    assert.equal(history.turns.length, questions.length);
  });
}

async function checkWorkplace(context, account) {
  const read = async url => (await context.request(url, { token: account.token })).json();
  await context.request('/me/workplace-directory/people', { expected: [401] });
  await context.request('/admin/directory', { token: account.token, expected: [403] });
  const people = await read('/me/workplace-directory/people');
  assert.equal(people.length, 4);
  for (const person of people) assert.deepEqual(Object.keys(person).sort(),
    ['id','name','organizationId','organizationName','positions','managedDepartments'].sort());
  const head = people.find(p => p.id === 'qa-marketing-head');
  assert.equal(head.organizationName, '研发部');
  assert.deepEqual(head.positions, ['应用工程师']);
  assert.deepEqual(head.managedDepartments, ['市场营销部']);
  assert.equal((await read('/me/workplace-directory/department-manager?department=' + encodeURIComponent('市场部'))).manager, head.name);
  assert.equal((await read('/me/workplace-directory/department-manager?department=' + encodeURIComponent('研发部'))).status, 'UNASSIGNED');
  const ref = {kind:'EMPLOYEE', id:head.id};
  for (const term of ['舒榆', '应用工程师', '市场营销部']) {
    const result = await read('/agent/resources?kind=EMPLOYEE&q=' + encodeURIComponent(term));
    assert.ok(result.items.some(item => item.reference.id === head.id), '员工引用未能按 ' + term + ' 检索');
  }
  const bundle = await (await context.request('/agent/resources/resolve', { token: account.token, data: { references: [ref] } })).json();
  assert.deepEqual(bundle.unavailable, []);
  assert.match(bundle.resources[0].text, /"负责部门":\["市场营销部"\]/);
  await native(context.base, context.scratch, async page => {
    await page.locator('#username').fill(account.username);
    await page.locator('#password').fill(account.password);
    await page.getByRole('button', { name: '登录', exact: true }).click();
    await page.getByRole('link', { name: '业务', exact: true }).click();
    assert.equal(await page.getByRole('link', { name: '组织与人员' }).count(), 0);
    const directory = page.getByRole('link', { name: '工作通讯录', exact: true });
    assert.equal(await directory.count(), 1);
    await directory.click();
    const rows = page.locator('.business-record-table .el-table__row');
    const search = page.getByRole('textbox', { name: '搜索工作通讯录' });
    await rows.nth(3).waitFor();
    assert.equal(await rows.count(), people.length);
    const headRow = rows.filter({ hasText: head.name });
    for (const value of ['研发部', '应用工程师', '市场营销部']) assert.ok((await headRow.innerText()).includes(value));
    assert.equal(await page.getByRole('link', { name: '员工管理' }).count(), 0);
    await page.screenshot({ path: path.join(folder, 'workplace-employee-directory.png'), scale: 'css', animations: 'disabled' });
    for (const [query, count] of [['应用工程师', 1], ['市场营销部', 2], ['研发部', 3], ['舒榆', 1], ['舒榆 市场营销部', 1]]) {
      await search.fill(query);
      await page.waitForFunction(count => document.querySelectorAll('.business-record-table .el-table__row').length === count, count);
      assert.equal(await headRow.count(), 1);
    }
    await search.fill('兰桐');
    await page.getByText('没有匹配的员工', { exact: true }).waitFor();
    await search.fill('');
    await page.getByRole('button', { name: '刷新', exact: true }).click();
    await rows.nth(3).waitFor();
  });
  report.runs.push({ scope:'EMPLOYEE', directoryCount:people.length, headHome:head.organizationName,
    positions:head.positions, managedDepartments:head.managedDepartments, employeeReferencesVerified:true,
    screenshot:'workplace-employee-directory.png' });
}
async function main() {
  assert.ok(fs.existsSync(jar) && fs.existsSync(exe), '验收包不存在');
  fs.mkdirSync(folder, { recursive: true });
  process.env.MAILUO_UI_CLIENT = exe;
  report.jarSha256 = createHash('sha256').update(fs.readFileSync(jar)).digest('hex');
  report.clientSha256 = createHash('sha256').update(fs.readFileSync(exe)).digest('hex');
  const provider = modelProbe();
  const providerUrl = await listen(provider);
  try {
    await withIsolatedWorkbench(async context => {
      const accounts = await fixture(context, providerUrl);
      const calls = [];
      const proxy = observe(context.base, calls);
      const url = await listen(proxy);
      try {
        if (!workplaceOnly) await replay(context, url, calls, 'ALL', accounts.ALL);
        if (!baseline) {
          await checkWorkplace(context, accounts.EMPLOYEE);
          if (!workplaceOnly) await replay(context, url, calls, 'EMPLOYEE', accounts.EMPLOYEE);
        }
      } finally { await close(proxy); }
    }, { javaEnv: { MAILUO_SPEECH_COMMAND: '[]', MAILUO_SPEECH_TTS_COMMAND: '[]', MAILUO_SPEECH_PROOFREAD_COMMAND: '[]' } });
    report.passed = true;
  } finally { await close(provider); }
}
main().catch(error => { report.error = error.message; process.exitCode = 1; console.error(error.message); }).finally(() => {
  fs.mkdirSync(folder, { recursive: true });
  fs.writeFileSync(path.join(folder, phase + '.json'), JSON.stringify({ ...report, modelRequests: modelCalls }, null, 2) + '\n');
  console.log(phase, 'passed=' + !!report.passed, 'modelRequests=' + modelCalls);
});
