# 脉络工作台 · Mailuo Workbench

公司通用业务工作台。Java 服务统一裁决业务和权限，Windows Tauri 客户端提供普通对话、合同、客户、项目与财务资料操作。

## 工程入口

打开 [mailuo-workbench.code-workspace](mailuo-workbench.code-workspace)。后端和当前 Tauri 前端位于同一个 Git 仓库，不包含已退出主线的 Electron 客户端。

```text
mailuo-workbench/
  backend/                    Java 后端与服务端语音进程
    pom.xml                   Maven 构建入口
    src/                      Java 源码、资源与测试
    speech/                   ASR、TTS、语音校对与验证
  frontend/                   Vue / TypeScript / Rust / Tauri 客户端
    agent/                    DSH 适配及固定版本的上游源码
    src/                      共享输入、对话与业务界面
    src-tauri/                原生命令、SQLite 词库与服务调用
  dev/                        数据库、OCR 与跨端验证脚本
    contract-ocr/             合同 OCR 安装入口
  docs/                       架构与业务说明
  domain-assets/              领域契约及资产
  progress/                   项目计划与本机进度工具
  reviews/                    设计评审
```

本机正式路径为 `E:\mailuo-workbench`，客户端为 `E:\mailuo-workbench\frontend`。旧中文入口只作历史聊天兼容，源码实体只有这一份。运行和构建目录、脚本均使用英文；中文产品界面和业务文档标题保留。

## 开发准备

- Java 25、Maven、Node.js 24.9 或以上、Rust MSVC，以及 Visual Studio C++ 桌面工具和 WebView2。
- MongoDB 与 PostgreSQL。固定镜像和开发数据库命令见 [dev/README.md](dev/README.md)。本机数据库可用 `dev/dev-databases.ps1 start` 启动。
- 配置模板为 [application.properties.example](backend/src/main/resources/application.properties.example)。复制为同目录 `application.properties` 后填写本机数据库、随机模型主密钥和管理员配置。真实配置不入库。
- VS Code 工作区默认使用本机 `dev/tools/jdk`、`dev/tools/maven` 和 `dev/maven/settings.xml`。这些安装及缓存不入库；其他开发机可配置系统 JDK/Maven，或按 [环境说明](dev/README.md)准备对应目录，并从 `settings.example.xml` 建立本机设置。

在仓库根目录使用后端 POM 构建：

```powershell
mvn -f backend/pom.xml test
mvn -f backend/pom.xml package -DskipTests
```

本机可在仓库根目录运行 `.\dev\mvn.cmd -f backend/pom.xml test`。客户端命令在 `frontend/` 中执行：

```powershell
npm ci
npm --prefix agent ci
npm run test:agent
npm run build
npm run desktop
```

默认服务地址为 `http://127.0.0.1:8080`；`MAILUO_SERVER_URL` 可指定其他工作站，非本机连接使用 HTTPS。VS Code 可使用“启动脉络工作台”联启后端和客户端。

语音默认走服务器常驻 ASR/TTS。语音及 OCR 命令由部署配置提供，权重统一使用 `E:/AI/models`，不包含在本仓库。[语音准备](backend/speech/README.md)

## 业务与架构

- [客户、合同、项目与发票闭环](docs/customer-contract-project-invoice-workflow.md)：项目模板、执行引导、人工合同关联、访谈、资料上传、复盘和发票留痕。
- [DDD 设计](docs/ddd-design-and-packages.md)、[工作单元与 SOP](docs/work-units-and-sop.md)、[架构资料索引](docs/references/architecture-reference-index.html)。
- [合同管理](docs/contract-management.md)、[客户管理](docs/crm-customers.md)、[项目领域](docs/projects-and-knowledge-spaces.md)。
- [语音词汇组件](docs/speech-lexicon.md)：授权词包、识别前引导、识别后检索、人工纠错及对话实体识别。
- [客户端说明](client/README.md)、[前端架构](frontend/docs/frontend-architecture-and-style.md)、[协作约定](AGENTS.md)。

## 仓库内容与验证

本仓库只上传当前源码、锁文件、必要的上游 DSH 源码及许可证、配置模板和开发文档。本机 Git 历史保留；首次 GitHub 上传为当前代码的独立快照，不带入历史凭据或业务附件。

真实配置、账号口令、模型密钥、数据库、合同原件、录音、客户截图和生成的验收报告均留本机。`acceptance/` 与 `frontend/design-review/` 中的业务产物不上传；保留在仓库中的验收脚本需按说明准备隔离环境。引用这些本机材料的历史文档不表示材料随仓库发布。

发布前执行 `python dev/check-repository.py` 检查 Git 暂存区的文件边界、路径和敏感内容。独立端到端用例复用 `dev/verify-sop.cjs`，不会写正式合同、客户或项目数据。
目录约束由 `python dev/check-repository.py` 检查，在新克隆中执行 `git config --local core.hooksPath .githooks`，每次提交会自动运行同一检查。隔离账套的管理员与会议原生验收入口为 `node dev/qa/verify-admin-release.cjs <staging版本名>`。
