'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { randomBytes, randomUUID, createHash } = require('node:crypto');
const { execFileSync } = require('node:child_process');
// The optional first argument selects the JAR accepted by withIsolatedWorkbench.
// MAILUO_KNOWLEDGE_QA_OUTPUT selects the evidence directory; each default run is kept separately.
// KNOWLEDGE_QA_VIEW=project-pages runs the project list/detail checks instead of the library.
// KNOWLEDGE_BASELINE_DIST adds comparison screenshots from an existing baseline frontend build.
const root = path.resolve(__dirname, '../../../..');
const runName = new Date().toISOString().replaceAll(':', '-');
const out = path.resolve(
  process.env.MAILUO_KNOWLEDGE_QA_OUTPUT || path.join(root, 'acceptance', 'project-knowledge', runName),
);
fs.mkdirSync(out, { recursive: true });
const { withIsolatedWorkbench } = require(path.join(root, 'dev/verify-sop.cjs'));
const { native, option } = require(path.join(root, 'frontend/design-review/2026-11-25/checks/projects-live.cjs'));
const sha = (bytes) => createHash('sha256').update(bytes).digest('hex');
const result = {
  started: new Date().toISOString(),
  revision: execFileSync('git', ['rev-parse', 'HEAD'], { cwd: root }).toString().trim(),
  checks: [],
  captures: [],
};
const projectPagesOnly = process.env.KNOWLEDGE_QA_VIEW === 'project-pages';
const report = () =>
  fs.writeFileSync(
    path.join(out, projectPagesOnly ? 'project-pages-results.json' : 'knowledge-results.json'),
    JSON.stringify(result, null, 2),
  );
let stage = '';
function pass(name) {
  result.checks.push(name);
  console.log('通过 ' + name);
}
function frame(meta, bytes) {
  const data = Buffer.from(JSON.stringify(meta)),
    header = Buffer.alloc(4);
  header.writeUInt32BE(data.length);
  return Buffer.concat([header, data, Buffer.from(bytes)]);
}
async function main() {
  const inputs = [
    path.join(root, 'frontend/src/ui/projects/ProjectMaterials.vue'),
    path.join(root, 'frontend/src/ui/projects/ProjectPage.vue'),
    path.join(root, 'frontend/src/ui/projects/project.css'),
    path.resolve(process.argv[2] || path.join(root, 'backend/target/mailuo-workbench-0.1.0-SNAPSHOT.jar')),
    path.resolve(
      process.env.MAILUO_UI_CLIENT ||
        path.join(root, 'frontend/src-tauri/target/debug/mailuo-workbench-desktop.exe'),
    ),
  ];
  result.files = Object.fromEntries(
    inputs.map((file) => [path.relative(root, file).split(path.sep).join('/'), sha(fs.readFileSync(file))]),
  );
  await withIsolatedWorkbench(async ({ request, login, admin, base, scratch }) => {
    const a = await login(admin);
    const org = 'kb-delivery',
      owner = { username: 'kb-owner', password: randomBytes(22).toString('hex') },
      reader = { username: 'kb-reader', password: randomBytes(22).toString('hex') };
    const put = (url, data, token = a, method = 'POST') => request(url, { data, token, method });
    const read = async (url, token) => (await request(url, { token })).json();
    await put('/admin/organizations', { id: org, displayName: '交付运营部' });
    await put('/admin/positions', { id: 'kb-role', displayName: '项目交付', organizationId: org });
    for (const [account, name, role, permissions] of [
      [owner, '沈清', 'kb-manager', ['projects.read', 'projects.manage', 'knowledge.read', 'knowledge.manage']],
      [reader, '程瑾', 'kb-reader', ['projects.read', 'knowledge.read']],
    ]) {
      await put('/admin/accounts', {
        ...account,
        personId: account.username,
        displayName: name,
        profile: { homeOrganizationId: org },
      });
      await put('/admin/appointments', {
        personId: account.username,
        positionId: 'kb-role',
        effectiveFrom: '2020-01-01T00:00:00Z',
      });
      await put('/admin/access/roles', { id: role, name: role, version: 0, enabled: true, permissions });
      await put('/admin/access/grants', {
        personId: account.username,
        roleId: role,
        scope: 'DEPARTMENT',
        organizationIds: [org],
      });
    }
    const token = await login(owner),
      rt = await login(reader);
    const template = (await read('/projects/templates', token)).find((t) => t.id === 'software-development');
    const id = randomUUID(),
      route = '/projects/' + id;
    const project = {
      version: 0,
      name: '巡检平台交付项目',
      organizationId: org,
      ownerId: owner.username,
      customerId: null,
      templateId: template.id,
      templateVersion: template.version,
      status: 'ACTIVE',
      values: {},
      required: Object.fromEntries(template.fields.map((f) => [f.code, false])),
      customFields: [],
    };
    if (projectPagesOnly) {
      const values = {
        objective: '统一两条试点产线的巡检记录和异常复核流程。',
        scope: '装配一线与二线，覆盖早晚两班。',
        acceptance: '现场完成巡检和问题关闭演练，交付组复核并签字。',
        startOn: '2026-11-02',
        endOn: '2026-12-18',
        budget: '160000',
        currency: template.fields.find((f) => f.code === 'currency').options[0],
        users: '巡检员、班组长、设备主管',
        functionalScope: '巡检记录、异常追踪、验收归档',
        deliveryMode: '部署到现有工作站。',
      };
      await put(route, { ...project, values }, token, 'PUT');
      const draftName = '巡检移动终端试点',
        otherName = '设备维修资料整理';
      await put('/projects/' + randomUUID(), { ...project, name: draftName, status: 'DRAFT' }, token, 'PUT');
      await put('/projects/' + randomUUID(), { ...project, name: otherName }, token, 'PUT');
      const saved = (await read(route, token)).project;
      await native(base, scratch, async (page) => {
        const button = (name) => page.getByRole('button', { name, exact: true });
        const names = [project.name, draftName, otherName];
        await page.setViewportSize({ width: 1200, height: 820 });
        await page.locator('#username').fill(owner.username);
        await page.locator('#password').fill(owner.password);
        await button('登录').click();
        await page.locator('#workspace-navigation').waitFor();
        await page.getByRole('link', { name: '业务', exact: true }).click();
        await page.locator('.mw-business-nav').getByRole('link', { name: '项目管理', exact: true }).click();
        for (const name of names) await button(name).waitFor();
        const search = page.getByRole('textbox', { name: '搜索项目', exact: true });
        const state = page
          .getByRole('combobox', { name: '项目状态', exact: true })
          .locator('xpath=ancestor::div[contains(@class,"el-select__wrapper")][1]');
        await search.fill('巡检');
        await button(otherName).waitFor({ state: 'hidden' });
        await button(draftName).waitFor();
        await button(project.name).waitFor();
        await option(page, '项目状态', '草稿');
        await button(project.name).waitFor({ state: 'hidden' });
        await button(draftName).waitFor();
        await search.fill('设备');
        await page.getByText('没有符合筛选条件的项目', { exact: true }).waitFor();
        assert.equal(await page.locator('.project-list-panel tbody tr').count(), 0);
        await search.fill('');
        await button(draftName).waitFor();
        await state.hover();
        await state.locator('.el-select__clear').click();
        await page.getByRole('heading', { name: '项目管理' }).hover();
        for (const name of names) await button(name).waitFor();
        assert.equal(await page.locator('.project-list-panel tbody tr').count(), 3);
        const mainRow = page.getByRole('row').filter({ has: button(project.name) });
        assert.match(await mainRow.innerText(), /更新于\s*\d{4}/);
        assert.match(await mainRow.innerText(), /进行中/);
        async function shot(file, purpose) {
          await page.evaluate(() => document.fonts.ready);
          assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
          await page.screenshot({ path: path.join(out, file), scale: 'css', animations: 'disabled' });
          result.captures.push({ file, purpose, viewport: [1200, 820] });
        }
        pass('项目列表名称筛选命中两个巡检项目，叠加草稿状态只剩一项');
        pass('无匹配显示筛选空态，清空名称及状态后三项重现，并显示状态和更新时间');
        await shot('project-list-wide.png', '清空筛选后的三条实际项目记录、模板、部门和状态');
        await button(project.name).click();
        const tab = page.getByRole('tab', { name: '项目信息', exact: true });
        await tab.waitFor();
        assert.equal(await tab.getAttribute('aria-selected'), 'true');
        const matched = [];
        for (const key of ['objective', 'scope', 'acceptance', 'users', 'functionalScope']) {
          const field = saved.template.fields.find((f) => f.code === key);
          assert.ok(field);
          const group = page
            .locator('.project-detail-group')
            .filter({ has: page.getByRole('heading', { name: field.group, exact: true }) });
          const item = group
            .locator('dl > div')
            .filter({ has: page.locator('dt').filter({ hasText: field.label }) });
          assert.equal(await item.locator('dd').innerText(), saved.information.values[key]);
          matched.push({ group: field.group, label: field.label, value: saved.information.values[key] });
        }
        result.verifiedFields = matched;
        pass('在项目信息中按 Java 模板分组逐项核对项目目标、范围、验收方式、用户及功能范围，共五个字段');
        await shot('project-information-wide.png', '项目概要与按模板分组呈现的已保存字段');
      });
      return;
    }
    await put(route, project, token, 'PUT');
    const parts = (await read(route + '/knowledge-space', token)).sections;
    const part = parts.find((p) => p.name.includes('验收'));
    assert.ok(part);
    for (const [filename, title, section, summary, tags] of [
      [
        '试点范围.md',
        '试点范围与交付清单',
        parts[0].code,
        '本次试点覆盖两条产线，交付巡检记录、异常追踪和复核清单。',
        ['试点', '交付'],
      ],
      ['验收口径.txt', '现场验收核对项', part.code, '现场复测按巡检记录、问题关闭和资料移交三项核对。', ['验收']],
      ['部署记录.md', '测试环境部署记录', parts.at(-1).code, '保留交付前的环境版本与发布核对记录。', ['部署']],
    ])
      await request(route + '/materials', {
        token,
        bytes: frame({ filename, title, section, summary, tags }, summary),
      });
    const newTitle = '首批试点移交纪要',
      filename = '现场移交纪要.md',
      summary = '双方已核对试点清单、归档目录和待办负责人，下一轮复测后更新结论。',
      bytes = Buffer.from('# 现场移交纪要\n\n验收资料与问题清单已经交接。\n');
    if (process.env.KNOWLEDGE_BASELINE_DIST)
      await native(base, scratch, async (page) => {
        const baseline = path.resolve(process.env.KNOWLEDGE_BASELINE_DIST);
        const contentTypes = {
          '.html': 'text/html',
          '.js': 'text/javascript',
          '.css': 'text/css',
          '.woff2': 'font/woff2',
          '.svg': 'image/svg+xml',
        };
        await page.route('http://127.0.0.1:1420/**', async (r) => {
          const name = decodeURIComponent(new URL(r.request().url()).pathname);
          const asset = path.resolve(baseline, '.' + (name === '/' ? '/index.html' : name));
          if (!asset.startsWith(baseline + path.sep) || !fs.existsSync(asset))
            return r.fulfill({ status: 404, body: '' });
          await r.fulfill({
            path: asset,
            contentType: contentTypes[path.extname(asset)] || 'application/octet-stream',
          });
        });
        await page.setViewportSize({ width: 1200, height: 820 });
        await page.reload();
        await page.locator('#username').fill(owner.username);
        await page.locator('#password').fill(owner.password);
        await page.getByRole('button', { name: '登录', exact: true }).click();
        await page.locator('#workspace-navigation').waitFor();
        await page.evaluate((hash) => {
          location.hash = hash;
        }, route);
        await page.getByRole('tab', { name: '项目知识库', exact: true }).click();
        await page.getByText('试点范围与交付清单', { exact: true }).waitFor({ state: 'attached' });
        assert.equal(await page.getByRole('button', { name: '补充项目资料', exact: true }).count(), 0);
        for (const [width, suffix] of [
          [1200, 'wide'],
          [760, 'narrow'],
        ]) {
          await page.setViewportSize({ width, height: 820 });
          await page.evaluate(() => document.fonts.ready);
          const file = 'before-library-' + suffix + '.png';
          await page.screenshot({ path: path.join(out, file), scale: 'css', animations: 'disabled' });
          result.captures.push({ file, purpose: '相同项目和三份资料的旧版知识库首屏', viewport: [width, 820] });
        }
        pass('同一隔离项目和同三份资料的旧版 UI 对照，分别以 1200 和 760 像素截取首屏');
      });
    await native(base, scratch, async (page) => {
      async function openAs(account) {
        await page.locator('#username').fill(account.username);
        await page.locator('#password').fill(account.password);
        await page.getByRole('button', { name: '登录', exact: true }).click();
        await page.locator('#workspace-navigation').waitFor();
        await page.evaluate((hash) => {
          location.hash = hash;
        }, route);
        await page.getByRole('tab', { name: '项目知识库', exact: true }).click();
        await page.getByText('试点范围与交付清单', { exact: true }).waitFor();
      }
      const add = page.getByRole('button', { name: '补充项目资料', exact: true }),
        file = page.getByLabel('选择项目资料文件', { exact: true });
      const row = (title) => page.getByRole('row').filter({ hasText: title });
      async function shot(file, purpose) {
        await page.evaluate(() => document.fonts.ready);
        await page.waitForTimeout(180);
        const dim = await page.evaluate(() => ({
          viewport: [innerWidth, innerHeight],
          bodyFits: document.documentElement.scrollWidth <= innerWidth,
          materialsFit:
            document.querySelector('.project-materials').scrollWidth <=
            document.querySelector('.project-materials').clientWidth + 1,
        }));
        assert.ok(dim.bodyFits && dim.materialsFit, '发生横向溢出 ' + JSON.stringify(dim));
        await page.screenshot({ path: path.join(out, file), scale: 'css', animations: 'disabled' });
        result.captures.push({ file, purpose, ...dim });
      }
      try {
        stage = '经理登录';
        await page.setViewportSize({ width: 1200, height: 820 });
        await openAs(owner);
        await page.locator('.project-materials').waitFor();
        await shot('library-wide.png', '进入项目知识库；分区、列表、原件来源与操作');
        await page.setViewportSize({ width: 760, height: 820 });
        await shot('library-narrow.png', '与改前同视口、同三份资料的窄屏首屏');
        await page.setViewportSize({ width: 1200, height: 820 });
        pass('项目经理通过真实 Tauri 登录后在知识库看到三个真实保存的资料条目');
        stage = '分区筛选';
        const nav = page.getByRole('navigation', { name: '知识分区', exact: true });
        async function choosePart(name) {
          const btn = nav.getByRole('button', { name: new RegExp(name) });
          if (await btn.isVisible()) await btn.click();
          else {
            const combo = page.getByRole('combobox', { name: /浏览分区|筛选知识分区|知识分区/ }).first();
            await combo.click();
            await page.getByRole('option', { name: new RegExp(name) }).click();
          }
        }
        await choosePart(part.name);
        assert.equal(await row('试点范围与交付清单').count(), 0);
        assert.equal(await row('现场验收核对项').count(), 1);
        stage = '展开录入';
        await add.click();
        await file.waitFor();
        const select = page.getByRole('combobox', { name: '资料知识分区', exact: true });
        assert.ok(
          (
            await select.locator('xpath=ancestor::div[contains(@class,"el-select__wrapper")][1]').innerText()
          ).includes(part.name),
        );
        await file.setInputFiles({
          name: '未提交笔记.txt',
          mimeType: 'text/plain',
          buffer: Buffer.from('临时笔记'),
        });
        await page.getByRole('button', { name: '取消', exact: true }).click();
        await add.waitFor();
        assert.equal((await read(route + '/materials', token)).length, 3);
        await add.click();
        assert.equal(await page.getByRole('textbox', { name: '项目资料标题', exact: true }).inputValue(), '');
        await file.setInputFiles({
          name: '待人工说明.pdf',
          mimeType: 'application/pdf',
          buffer: Buffer.from('incomplete'),
        });
        await page.getByRole('button', { name: '上传到项目', exact: true }).click();
        await page.getByRole('alert').filter({ hasText: '请填写人工摘要' }).waitFor();
        assert.equal((await read(route + '/materials', token)).length, 3);
        await page.getByRole('button', { name: '取消', exact: true }).click();
        await add.click();
        await file.setInputFiles({ name: filename, mimeType: 'text/markdown', buffer: bytes });
        assert.equal(
          await page.getByRole('textbox', { name: '项目资料标题', exact: true }).inputValue(),
          '现场移交纪要',
        );
        await page.getByRole('textbox', { name: '项目资料标题', exact: true }).fill(newTitle);
        await page.getByRole('textbox', { name: '项目资料摘要', exact: true }).fill(summary);
        await page.getByRole('textbox', { name: '项目资料标签', exact: true }).fill('交付,复测');
        await page.getByRole('button', { name: '上传到项目', exact: true }).scrollIntoViewIfNeeded();
        await shot('upload-wide.png', '上传前；已选文件、资料标题、继承的知识分区、人工摘要及标签');
        await page.setViewportSize({ width: 760, height: 820 });
        await page.getByRole('button', { name: '上传到项目', exact: true }).scrollIntoViewIfNeeded();
        await shot('upload-narrow.png', '760 像素原生窗口宽度下的填写和提交控件');
        stage = '真实上传';
        await page.getByRole('button', { name: '上传到项目', exact: true }).click();
        await row(newTitle).waitFor();
        await add.waitFor();
        pass(
          '分区筛选、默认上传分区、取消清空且不写入、损坏 PDF 缺摘要时 Java 拒绝、文件自动带出标题、可修改摘要标签',
        );
        const stored = (await read(route + '/materials', token)).find((r) => r.title === newTitle);
        assert.equal(stored.section, part.code);
        assert.equal(stored.summary, summary);
        assert.deepEqual(stored.tags, ['交付', '复测']);
        assert.equal(
          sha(
            Buffer.from(
              await (await request(route + '/materials/' + stored.id + '/original', { token })).arrayBuffer(),
            ),
          ),
          sha(bytes),
        );
        pass('真实 Java 入库，人工摘要、标签、知识分区及下载原件 SHA-256 与提交一致');
        await shot('saved-narrow.png', '窄屏提交后返回已选分区，可查新资料及操作');
        await page.setViewportSize({ width: 1200, height: 820 });
        await shot('saved-wide.png', '宽屏保存结果、已选分区及新增资料');
        stage = '预览';
        await row(newTitle).getByRole('button', { name: '查看摘要', exact: true }).click();
        const dialog = page.getByRole('dialog', { name: '项目资料', exact: true });
        await dialog.getByText(summary, { exact: true }).waitFor();
        await dialog.getByText(/验收资料与问题清单已经交接/).waitFor();
        await shot('detail-wide.png', '资料详情的原件、摘要及提取正文');
        pass('详情展示已保存人工摘要与从原文件提取的正文');
        const downloadDir = path.join(scratch, 'downloads');
        fs.mkdirSync(downloadDir);
        const cdp = await page.context().newCDPSession(page);
        await cdp.send('Browser.setDownloadBehavior', { behavior: 'allow', downloadPath: downloadDir });
        await dialog.getByRole('button', { name: '下载原件', exact: true }).click();
        const savedFile = path.join(downloadDir, filename);
        for (let i = 0; i < 100 && !fs.existsSync(savedFile); i++)
          await new Promise((resolve) => setTimeout(resolve, 100));
        assert.equal(sha(fs.readFileSync(savedFile)), sha(bytes));
        await cdp.detach();
        pass('在原生资料详情点击下载原件，WebView2 落盘文件原名及 SHA-256 与上传一致');
        await page.keyboard.press('Escape');
        await page.getByRole('button', { name: '刷新资料', exact: true }).click();
        await row(newTitle).waitFor();
        stage = '只读权限';
        await page.locator('.mw-account').click();
        await page.getByText('退出登录', { exact: true }).click();
        await openAs(reader);
        assert.equal(await add.count(), 0);
        await row(newTitle).getByRole('button', { name: '查看摘要', exact: true }).click();
        await dialog.getByText(summary, { exact: true }).waitFor();
        await request(route + '/materials', {
          token: rt,
          expected: [403],
          bytes: frame({ filename, title: newTitle, section: part.code, summary, tags: [] }, bytes),
        });
        pass('只读员工可查看摘要，客户端无上传入口，Java 上传返回 403');
      } catch (e) {
        await page.screenshot({ path: path.join(out, 'diagnostic.png') }).catch(() => {});
        throw new Error(stage + ' ' + e.message);
      }
    });
  });
  result.completed = new Date().toISOString();
  result.status = 'passed';
}
main()
  .catch((e) => {
    result.status = 'failed';
    result.error = e.message;
    console.error(e.stack);
    process.exitCode = 1;
  })
  .finally(() => {
    report();
  });
