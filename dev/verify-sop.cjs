// 在 Windows 运行 node .\dev\verify-sop.cjs [已构建的 Spring Boot JAR]。
// 需要 Node 22+、仓库 JDK 和 MailuoDev 的 Docker。仅复用 compose.yaml 固定的本地镜像。
"use strict";

const assert = require("node:assert/strict");
const { spawn, spawnSync } = require("node:child_process");
const { createHash, randomBytes, randomUUID } = require("node:crypto");
const { once } = require("node:events");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { setTimeout: delay } = require("node:timers/promises");

const root = path.dirname(__dirname);
const jar = path.resolve(process.argv[2] ?? path.join(root, "backend/target/mailuo-workbench-0.1.0-SNAPSHOT.jar"));
const java = path.join(__dirname, "tools/jdk/bin/java.exe");
const distro = process.env.MAILUO_QA_DISTRO || "MailuoDev";
const runId = randomUUID();
const admin = { username: "qa_admin", password: randomBytes(24).toString("hex") };
const dbPassword = randomBytes(24).toString("hex");
const containers = [];
let scratch, app, base, settings, mongoFixture;

function docker(args, input) {
  const result = spawnSync("wsl.exe", ["-d", distro, "-u", "root", "--exec", "docker", ...args],
    { encoding: "utf8", windowsHide: true, timeout: 30000, input });
  if (result.error) throw result.error;
  if (result.status !== 0) throw new Error(`Docker ${args[0]} 失败：${result.stderr.replaceAll("\0", "").split(/\r?\n/).filter(Boolean).at(-1)}`);
  return result.stdout.trim();
}

function tempContainer(image, label, innerPort, options, envFile) {
  const args = ["run", "--detach", "--pull=never", "--name", `mailuo-sop-qa-${runId}-${label}`,
    "--label", `mailuo.sop.qa=${runId}`, "--publish", `127.0.0.1::${innerPort}`, ...options];
  if (envFile) args.push("--env-file", "/dev/stdin");
  const id = docker([...args, image], envFile);
  assert.match(id, /^[a-f0-9]{64}$/);
  containers.push(id);
  const mapping = docker(["port", id, `${innerPort}/tcp`]);
  const port = /^127\.0\.0\.1:(\d+)$/.exec(mapping);
  assert.ok(port, `容器端口未绑定至回环地址: ${mapping}`);
  return { id, port: Number(port[1]) };
}

async function waitFor(description, probe) {
  const deadline = Date.now() + 60000;
  while (Date.now() < deadline) {
    if (await probe()) return;
    await delay(450);
  }
  throw new Error(`${description}超时`);
}

async function prepare() {
  assert.ok(fs.existsSync(jar) && fs.existsSync(java), "缺少 JAR 或项目 JDK");
  scratch = fs.mkdtempSync(path.join(os.tmpdir(), "mailuo-sop-qa-"));
  fs.copyFileSync(jar, path.join(scratch, "workbench.jar"));
  const compose = fs.readFileSync(path.join(__dirname, "compose.yaml"), "utf8");
  function imageFor(name) {
    const line = compose.split(/\r?\n/).map(s => s.trim()).find(s => s.startsWith(`image: ${name}:`));
    assert.ok(line, `compose.yaml 缺少 ${name} 镜像`);
    const image = line.slice("image: ".length);
    assert.match(image, /@sha256:[a-f0-9]{64}$/);
    return image;
  }
  const mongo = tempContainer(imageFor("mongo"), "mongo", 27017,
    ["--tmpfs", "/data/db", "--tmpfs", "/data/configdb",
      "--health-cmd", "mongosh --quiet --norc --eval 'quit(db.adminCommand({ping:1}).ok === 1 ? 0 : 1)'", "--health-interval", "1s"]);
  const postgres = tempContainer(imageFor("postgres"), "postgres", 5432,
    ["--tmpfs", "/var/lib/postgresql/data", "--health-cmd", "pg_isready -h 127.0.0.1 -U qa -d qa", "--health-interval", "1s"],
    `POSTGRES_DB=qa\nPOSTGRES_USER=qa\nPOSTGRES_PASSWORD=${dbPassword}\n`);
  await waitFor("隔离数据库启动", () => containers.every(id =>
    docker(["inspect", "--format", "{{.State.Health.Status}}", id]) === "healthy"));
  const database = "sop_qa_" + runId.replaceAll("-", "");
  mongoFixture = script => docker(["exec", mongo.id, "mongosh", "--quiet", "--norc", database, "--eval", script]);
  settings = {
    "mailuo.mongodb.uri": `mongodb://127.0.0.1:${mongo.port}/${database}?serverSelectionTimeoutMS=5000`,
    "mailuo.sql.url": `jdbc:postgresql://127.0.0.1:${postgres.port}/qa`, "mailuo.sql.username": "qa",
    "mailuo.sql.password": dbPassword, "mailuo.models.master-key": randomBytes(32).toString("base64"),
    "mailuo.originals.root": path.join(scratch, "originals"),
    "mailuo.admin.username": admin.username, "mailuo.admin.password": admin.password,
    "server.address": "127.0.0.1"
  };
}

async function startApp(javaEnv = {}) {
  let log = "";
  app = spawn(java, ["-jar", path.join(scratch, "workbench.jar"), "--server.port=0"], { cwd: scratch, windowsHide: true,
    env: { ...process.env, ...javaEnv, SPRING_APPLICATION_JSON: JSON.stringify(settings) }, stdio: ["ignore", "pipe", "pipe"] });
  await once(app, "spawn");
  for (const pipe of [app.stdout, app.stderr]) pipe.on("data", chunk => { log = (log + chunk).slice(-20000); });
  await waitFor("Java 服务就绪", async () => {
    if (app.exitCode !== null || app.signalCode) {
      const reason = log.split(/\r?\n/).filter(line => line.includes("Caused by:")).at(-1) || "";
      // 仅输出异常类名，配置信息、凭据以及服务原始日志不外传。
      throw new Error(`Java 启动失败 (exit ${app.exitCode}) ${/Caused by: ([\w.$]+)/.exec(reason)?.[1] || ""}`);
    }
    const port = /Tomcat started on port (\d+)/i.exec(log)?.[1];
    if (!port) return false;
    base = `http://127.0.0.1:${port}`;
    try { return (await fetch(base + "/ready", { signal: AbortSignal.timeout(1500) })).ok; }
    catch { return false; }
  });
}

async function stopApp() {
  if (app && app.exitCode === null && !app.signalCode) {
    const exit = once(app, "exit");
    // Only this harness-owned JVM and its inference children. Terminating just the
    // JVM on Windows leaves WSL workers holding the isolated working directory.
    if(process.platform === 'win32')spawnSync('taskkill.exe',['/PID',String(app.pid),'/T','/F'],{windowsHide:true,stdio:'ignore'});
    else app.kill();
    await exit;
  }
  app = undefined;
}

async function request(route, { method, token, data, headers = {}, bytes, expected = [200, 201, 204] } = {}) {
  if (token) headers.Authorization = `Bearer ${token}`;
  let body;
  if (bytes !== undefined) { headers["Content-Type"] = "application/octet-stream"; body = bytes; }
  if (data !== undefined) { headers["Content-Type"] = "application/json"; body = JSON.stringify(data); }
  method ??= body === undefined ? "GET" : "POST";
  const response = await fetch(base + "/api/v1" + route, { method, headers, body, signal: AbortSignal.timeout(20000) });
  assert.ok(expected.includes(response.status), `${method} ${route}: HTTP ${response.status}, 预期 ${expected.join("/")} (${response.headers.get("X-Request-Id") ?? "无请求号"})`);
  return response;
}

async function login(account) {
  const response = await request("/auth/login", { data: { username: account.username, password: account.password } });
  const { accessToken } = await response.json();
  assert.ok(accessToken, "登录回包缺少 accessToken");
  return accessToken;
}

async function verify() {
  const adminToken = await login(admin);
  const staff = ["alice", "bob"].map(id => ({ personId: id, username: id, displayName: id, password: randomBytes(24).toString("hex") }));
  for (const employee of staff) await request("/admin/accounts", { token: adminToken, data: employee });
  let alice = await login(staff[0]);
  const bob = await login(staff[1]);
  const catalog = await (await request("/sops", { token: adminToken })).json();
  const first = catalog.find(item => item.id === "file-submit" && item.version === 1);
  const second = catalog.find(item => item.id === "file-submit-info" && item.version === 1);
  assert.ok(first && second && first.id !== second.id, "清单应包含两个独立 SOP");
  assert.notDeepEqual(first.steps, second.steps, "两项 SOP 应编排不同的工作单元序列");
  const units = await (await request("/work-units", { token: adminToken })).json();
  for (const step of [...first.steps, ...second.steps]) {
    const unit = units.find(unit => unit.id === step.unitId && unit.version === step.version);
    assert.ok(unit?.inputType && unit.outputType, `工作单元缺少输入/输出契约：${step.unitId}`);
  }
  const custom = { id: "qa-file-submission", version: 1, name: "验收自定义 SOP", steps: second.steps };
  const versionPath = `/sops/${custom.id}/versions/${custom.version}`;
  const definitionBody = { name: custom.name, steps: custom.steps };
  await request(versionPath, { token: alice, method: "PUT", data: definitionBody, expected: [403] });
  const invalidId = "qa-incompatible";
  await request(`/sops/${invalidId}/versions/1`, { token: adminToken, method: "PUT",
    data: { name: "无效步骤", steps: [...second.steps].reverse() }, expected: [400] });
  await request(`/sops/${invalidId}/versions/1`, { token: adminToken, method: "PUT",
    data: { name: "首步需要回执", steps: [second.steps.at(-1)] }, expected: [400] });
  const afterRejection = await (await request("/sops", { token: adminToken })).json();
  assert.ok(!afterRejection.some(item => item.id === custom.id || item.id === invalidId));
  for (let i = 0; i < 2; i++) await request(versionPath, { token: adminToken, method: "PUT", data: definitionBody });
  await request(versionPath, { token: adminToken, method: "PUT", data: { ...definitionBody, name: "同版修改" }, expected: [409] });
  function submit(definition, token, key, filename, bytes, expected) {
    const route = `/sops/${encodeURIComponent(definition.id)}/versions/${encodeURIComponent(definition.version)}/runs?filename=${encodeURIComponent(filename)}`;
    return request(route, { token, bytes, headers: { "Idempotency-Key": key }, expected });
  }
  const filename = "验收原件.bin";
  const sample = Buffer.alloc(1024 * 1024 + 11).fill(Buffer.from([0, 65, 13, 10, 228, 184, 173, 255, 128, 0, 66]));
  const key = randomUUID();
  await submit(first, alice, key, filename, sample, [403]);
  const roleId = "sop-file-qa";
  await request("/admin/access/roles", { token: adminToken, data: { id: roleId, name: "验收文件操作",
    permissions: ["files.submit", "files.read"], enabled: true, version: 0 } });
  for (const employee of staff) await request("/admin/access/grants", { token: adminToken,
    data: { personId: employee.personId, roleId, scope: "SELF", organizationIds: [] } });
  const digest = createHash("sha256").update(sample).digest("hex");
  const firstRun = await (await submit(first, alice, key, filename, sample)).json();
  const receipt = firstRun.receipt;
  assert.equal(firstRun.information ?? null, null);
  assert.ok(receipt.receiptId && receipt.fileId && receipt.version && receipt.committedAt);
  assert.equal(receipt.submittedBy, staff[0].personId);
  assert.equal(receipt.fileName, filename);
  assert.equal(receipt.sopId, first.id);
  assert.equal(receipt.sopVersion, first.version);
  assert.equal(receipt.sha256, digest);
  assert.equal(receipt.size, sample.length);
  const receiptPath = `/file-receipts/${encodeURIComponent(receipt.receiptId)}`;
  async function readBack() {
    assert.deepEqual(await (await request(receiptPath, { token: alice })).json(), receipt);
    const content = await request(receiptPath + "/content", { token: alice });
    assert.deepEqual(Buffer.from(await content.arrayBuffer()), sample);
  }
  await readBack();
  const replay = await (await submit(first, alice, key, filename, sample)).json();
  assert.deepEqual(replay.receipt, receipt);
  await submit(first, alice, key, filename, Buffer.from("changed"), [409]);
  const changedName = await submit(first, alice, key, "renamed.bin", sample, [409]);
  assert.equal((await changedName.json()).code, "IDEMPOTENCY_CONFLICT");
  for (const suffix of ["", "/content"]) {
    await request(receiptPath + suffix, { expected: [401] });
    await request(receiptPath + suffix, { token: bob, expected: [404] });
  }
  const secondRun = await (await submit(second, bob, randomUUID(), filename, sample)).json();
  assert.ok(secondRun.receipt.receiptId && secondRun.receipt.fileId);
  assert.notEqual(secondRun.receipt.receiptId, receipt.receiptId);
  assert.notEqual(secondRun.receipt.fileId, receipt.fileId);
  assert.equal(secondRun.information.extension, "bin");
  assert.ok(secondRun.information.checksumLine.includes(digest) && secondRun.information.checksumLine.includes(filename));
  const runQuery = '{employeeId:"bob",sopId:"file-submit-info",sopVersion:1}';
  const readProgress = () => JSON.parse(mongoFixture(
    'JSON.stringify(db.workflow_runs.find(' + runQuery + ',{_id:1,status:1,nextStep:1,stepCount:1}).toArray())'));
  const [progress] = readProgress();
  assert.match(progress._id, /^[a-f0-9]{64}$/);
  assert.deepEqual([progress.status, progress.nextStep, progress.stepCount], ["COMPLETED", 2, 2]);
  const otherContent = await request(`/file-receipts/${secondRun.receipt.receiptId}/content`, { token: bob });
  assert.deepEqual(Buffer.from(await otherContent.arrayBuffer()), sample);
  const customRun = await (await submit(custom, alice, randomUUID(), filename, sample)).json();
  await verifyStanding(adminToken, alice, bob, custom, sample);
  assert.notEqual(customRun.receipt.receiptId, receipt.receiptId);
  assert.equal(customRun.receipt.sopId, custom.id);
  assert.equal(customRun.receipt.sha256, digest);
  assert.deepEqual(customRun.information, secondRun.information);
  console.log("通过：工作单元目录、自定义 SOP 发布、非法链拒绝、版本冲突、两项内置 SOP 及自定义 SOP 执行。");
  console.log("通过：独立文件回执、二进制往返、权限拒绝、重放与文件名或内容冲突。");
  await stopApp();
  await startApp();
  alice = await login(staff[0]);
  await readBack();
  assert.deepEqual(readProgress(), [progress]);
  assert.deepEqual((await (await submit(first, alice, key, filename, sample)).json()).receipt, receipt);
  const restartedAdmin = await login(admin);
  const restartedCatalog = await (await request("/sops", { token: restartedAdmin })).json();
  const persisted = restartedCatalog.find(item => item.id === custom.id && item.version === custom.version);
  assert.ok(persisted && persisted.name === custom.name);
  assert.deepEqual(persisted.steps, custom.steps);
  console.log("通过：重启后读回已发布 SOP、原回执和文件，重放返回同一回执。");
  const grants = await (await request("/admin/access/grants/list", { token: restartedAdmin,
    data: { personId: staff[0].personId } })).json();
  const grant = grants.find(item => item.roleId === roleId);
  assert.ok(grant?.id);
  await request("/admin/access/grants/revoke", { token: restartedAdmin, data: { id: grant.id } });
  for (const suffix of ["", "/content"]) await request(receiptPath + suffix, { token: alice, expected: [404] });
  await submit(first, alice, key, filename, sample, [404]);
  await submit(first, alice, key, "renamed.bin", sample, [404]);
  await submit(first, alice, randomUUID(), filename, sample, [403]);
  console.log("通过：管理员撤权后，原会话读取本人回执或文件、重放既有提交均被拒绝。");
}

async function verifyStanding(adminToken, alice, bob, custom, sample) {
  const organizationId = "qa-dept";
  const positionId = "qa 岗位/+&";
  const from = "2020-01-01T00:00:00Z";
  const operation = (route, data, expected) => request("/admin/" + route, { token: adminToken, data, expected });
  await operation("organizations", { id: organizationId, displayName: "验收部门" });
  await operation("positions", { id: positionId, displayName: "验收岗位", organizationId });
  await operation("appointments", { personId: "alice", positionId, effectiveFrom: from });
  const bind = (sopId, version, expected) => operation("positions/sops/bind", { positionId, sopId, version }, expected);
  const unbind = (sopId, version) => operation("positions/sops/unbind", { positionId, sopId, version });
  await bind("旧文本入口");
  await bind(custom.id, 99, [400]);
  await Promise.all([bind(custom.id, 1), bind("work-task-create", 1)]);
  await bind(custom.id, 1);
  const listing = () => request("/me/standing-tasks", { token: alice }).then(response => response.json());
  const entries = await listing();
  const legacy = entries.find(item => item.sopId === "旧文本入口");
  assert.equal(legacy.canRun, false);
  assert.equal(legacy.version ?? null, null);
  assert.equal(legacy.runPath ?? null, null);
  const file = entries.filter(item => item.sopId === custom.id);
  assert.equal(file.length, 1);
  const task = entries.find(item => item.sopId === "work-task-create");
  assert.equal(file[0].inputType, "file-upload.v1");
  assert.equal(task.inputType, "task-create.v1");
  assert.ok(file[0].canRun && task.canRun);
  assert.equal(new URL(file[0].runPath, base).searchParams.get("positionId"), positionId);
  const relative = item => {
    assert.ok(item.runPath.startsWith("/api/v1/"));
    return item.runPath.slice("/api/v1".length);
  };
  const taskPath = relative(task);
  const filePath = relative(file[0]) + "&filename=qa.bin";
  const fileBody = { bytes: sample, headers: { "Idempotency-Key": randomUUID() } };
  assert.equal((await (await request(filePath, { token: alice, ...fileBody })).json()).receipt.sopId, custom.id);
  await request(filePath, { token: bob, ...fileBody, expected: [404] });
  const scoped = { personId: "department-only", username: "department-only", displayName: "部门授权验收",
    password: randomBytes(24).toString("hex") };
  await operation("accounts", scoped);
  await operation("appointments", { personId: scoped.personId, positionId, effectiveFrom: from });
  const roleId = "department-files";
  await operation("access/roles", { id: roleId, name: "限部门的文件授权", permissions: ["files.submit", "files.read"],
    enabled: true, version: 0 });
  await operation("access/grants", { personId: scoped.personId, roleId, scope: "DEPARTMENT", organizationIds: [organizationId] });
  const scopedToken = await login(scoped);
  const scopedEntry = (await (await request("/me/standing-tasks", { token: scopedToken })).json())
    .find(entry => entry.sopId === custom.id);
  assert.equal(scopedEntry.canRun, false);
  await request(filePath, { token: scopedToken, ...fileBody, expected: [403] });
  await request(`/sops/${custom.id}/versions/2`, { token: adminToken, method: "PUT",
    data: { name: custom.name, steps: custom.steps } });
  await bind(custom.id, 2);
  const next = (await listing()).find(item => item.sopId === custom.id && item.version === 2);
  const nextPath = relative(next) + "&filename=qa.bin";
  const receiptV2 = (await (await request(nextPath, { token: alice, ...fileBody })).json()).receipt;
  assert.equal(receiptV2.sopVersion, 2);
  const body = { id: randomUUID(), title: "岗位创建任务", ownerId: "alice", organizationId };
  const saved = await (await request(taskPath, { token: alice, data: body })).json();
  assert.equal(saved.creatorId, "alice");
  assert.equal(saved.ownerId, "alice");
  const replay = await (await request("/sops/work-task-create/versions/1/runs", { token: alice, data: body })).json();
  assert.deepEqual(saved, replay);
  await request(taskPath, { token: alice, data: { ...body, title: "另一内容" }, expected: [409] });
  await request(taskPath, { token: alice, data: { ...body, id: randomUUID(), ownerId: "bob" }, expected: [403] });
  await request(taskPath, { token: bob, data: body, expected: [404] });
  await request(relative(file[0]), { token: alice, data: body, expected: [400] });
  await unbind(custom.id, 1);
  await request(filePath, { token: alice, ...fileBody, expected: [404] });
  assert.deepEqual((await (await request(nextPath, { token: alice, ...fileBody })).json()).receipt, receiptV2);
  await operation("appointments/end", { personId: "alice", positionId,
    effectiveFrom: from, effectiveUntil: new Date().toISOString() });
  await request(taskPath, { token: alice, data: body, expected: [404] });
  assert.deepEqual(await listing(), []);
  console.log("通过：岗位并发绑定、旧文本兼容、编码岗位标识、按任职办理文件与 JSON 任务、拒绝越权和过期入口。");
}

async function withIsolatedWorkbench(run, { javaEnv = {} } = {}) {
  try {
    await prepare();
    await startApp(javaEnv);
    await run({ base, admin, scratch, request, login, mongoFixture, restart: async (replacementJar) => {
      await stopApp();
      if (replacementJar) fs.copyFileSync(replacementJar, path.join(scratch, "workbench.jar"));
      await startApp(javaEnv);
      return base;
    } });
  } finally {
    await stopApp();
    const cleanup = [];
    for (const id of containers) {
      try { docker(["rm", "--force", "--volumes", id]); } catch (err) { cleanup.push(err.message); }
    }
    if (scratch && path.dirname(scratch) === os.tmpdir() && path.basename(scratch).startsWith("mailuo-sop-qa-"))
      fs.rmSync(scratch, { recursive: true, force: true, maxRetries: 10, retryDelay: 200 });
    if (cleanup.length) throw new Error(cleanup.join("\n"));
  }
  console.log("通过：已清理本次隔离环境。");
}

module.exports = { withIsolatedWorkbench };
if (require.main === module) {
  withIsolatedWorkbench(verify).catch(err => { console.error(err.message); process.exitCode = 1; });
}
