# 工作单元与 SOP

服务器按指定 SOP 版本顺序执行工作单元。管理员可将工作单元发布为独立、可复用的组件，再让 SOP 引用组件的固定版本。下表列出系统预置的 SOP。通用事项审批与交接由管理员按需搭建。组织、岗位、角色、组件与领域记录的关系见[基础组件与领域数据模型](components-and-domain-data.md)。

带人工等待和岗位 Skill 的接口设计见[合同初审接口开发规范](contract-initial-review-api-guide.md)，其中标明当前可复用接口及待实现能力。

客户开发、合同、交付与财务的岗位 SOP 及组件见[客户到项目核算的 SOP 与组件清单](业务逻辑研究/customer-to-project-accounting-sop.md)。

| SOP 与版本 | 依次执行的工作单元 | 执行结果 |
| --- | --- | --- |
| `file-submit` v1 | `file.submit` v1 | 文件编号、提交人、文件名、长度、SHA-256、服务端时间和 SOP 版本等回执字段 |
| `file-submit-info` v1 | `file.submit` v1 → `file.information` v1 | 同一笔提交的回执，加上扩展名及校验清单行。第二步只使用回执 |
| `work-task-create` v1 | `task.create` v1 | `work-task.v1` 任务创建回执，保留创建时的负责人、部门与版本；最新进展由任务域查询 |
| `crm-customer-create` v1 | `crm.customer.create` v1 | `crm.customer.card.v1` 已保存的客户档案，含稳定编号和实际版本 |
| `contracts-submit` v1 | `contracts-management` v1 → `contracts.submit` v1 | 已核对材料版本的送审回执，审批由合同域办理 |
| `market-customer-follow-up` v1 | `market-staff-management` v1 → `workforce.follow-up.record` v1 | 员工在获分派客户下登记的一次跟进 |

管理员在「组件与 SOP 搭建 → SOP 设计」选择「客户建档」的组件版本，即可将建档加入新流程。服务启动时把单步组件 `crm-customer-registration` v1 登记到 `/api/v1/components`，关联能力 `CRM-01`。用 API 编排时，步骤写为 `{"kind":"COMPONENT","unitId":"crm-customer-registration","version":1}`。该组件完成客户建档。线索登记、重复主体辨认与合并仍待实现。

## 从目录到一次运行

1. 用员工会话读取 `GET /api/v1/work-units` 和 `GET /api/v1/sops`。前者给出工作单元的标识、版本、名称及输入输出契约，后者给出已发布 SOP 的有序步骤。
2. 有 `sops.manage` 权限的管理员可以调用 `PUT /api/v1/sops/{id}/versions/{version}` 发布组合。服务端解析固定版本的工作单元，检查相邻契约是否兼容。MongoDB 保存 SOP 定义。同一版本可以重发相同定义，调整名称、步骤或顺序要发布新版本。
3. 对文件类 SOP 调用 `POST /api/v1/sops/{id}/versions/{version}/runs?filename=demo.txt`，请求体为 `application/octet-stream` 原件，带 `Authorization: Bearer …` 和 `Idempotency-Key`。服务器从会话获取员工，从已发布定义获取 SOP 标识和版本。工作单元只接受服务端传入的执行上下文。
4. 每步的输出交给下一步。Spring 在 `Workflows.execute` 上统一记录逻辑事务。失败后，通过原办理入口重发同一请求，Java 从领域回执恢复已确认步骤，在首个未确认步骤继续。

HTTP 支持以下首步输入契约。

| 首步输入 | 处理方式 |
| --- | --- |
| `file-upload.v1` | 接收文件字节，返回的回执可供 `file.information` 使用。 |
| `task-create.v1` | 接收含 `id`、`title`、`ownerId`、`organizationId` 及可选 `sopId` 的 JSON，同一任务编号异文重发返回 409。创建与重试均核验当前权限。 |
| `work-item.v1` | 接收含请求键、标题、目标的 JSON，可带批注、资源版本引用、下一主体与交接说明。`approval.review` 暂停并保存送审事项。通过后可接 `workflow.handoff` 生成结构化结果，退回后提交人可查原因。 |
| `crm.customer.create-input.v1` | 接收客户编号、名称、负责部门、启用状态和版本 0，可带分类与联系资料。同次 SOP 建档重发，在仍有权限时返回首次卡片；另一笔申请占用同一编号返回 409。历史无操作键的客户档案沿用编号冲突规则。 |
| `contracts.submission.v1` | 接收合同编号、材料修订号和核对确认。送审与重放均由合同域核对权限及版本。 |
| `workforce.follow-up.input.v1` | 接收客户、请求编号及跟进资料。创建与重放均核对分派关系及关联任务权限。 |

SOP 发布时，服务端检查首步输入是否有外部入口，检查每一步能否消费上一步的输出。获批凭据由审批域生成。

两步组合的发布正文如下。

```json
{
  "name": "文件提交与核验信息",
  "steps": [
    {"unitId": "file.submit", "version": 1},
    {"unitId": "file.information", "version": 1}
  ]
}
```

## 岗位如何取得办理入口

1. 有权管理目标岗位的员工通过 `POST /api/v1/admin/positions/sops/bind` 绑定已发布的明确版本，例如 `{"positionId":"pos-1","sopId":"work-task-create","version":1}`。两个版本可并存。解除时将相同正文发送至 `/api/v1/admin/positions/sops/unbind`。同一岗位的增删按单个绑定项原子写入。旧接口省略版本时保留为文本绑定。
2. 员工读取 `GET /api/v1/me/standing-tasks`。当前任职下的每个绑定给出 `sopId`、`version`、`sopName`、`inputType`、`canRun` 和 `runPath`。旧文本显示原名称，版本和运行地址为空。对可办理项 POST 服务器返回的 `runPath`，文件再补 `filename` 查询参数和请求键，任务发送 JSON 表单。
3. 服务端从会话重取员工身份，检查当前任职、离职状态、岗位和确切版本绑定。文件在受理时检查提交授权，再释放目录锁接收原件；受理后发生的解绑或离岗对下一次请求生效。JSON 任务的受理与写入位于同一目录写锁内，负责人和部门由任务服务校验。`canRun` 表示能进入任务表单，具体委派仍需满足当前管理范围。
4. 文件回执与原件以提交人作为所有者。个人提交、个人读取可使用授予本人的 `SELF` 或覆盖范围的 `ALL` 文件权限。文件当前没有归属部门字段，单独授予 `DEPARTMENT` 或 `DESCENDANTS` 不匹配个人文件。每次回读由服务端重新检查本人和读取权限。

## 怎样增加一个工作单元

在所属业务包定义输入、输出，并注册一个 `WorkUnit` Bean。纯计算用 `WorkUnit.pure`；改变业务数据用 `WorkUnit.recoverable`，分别提供“按稳定键提交”和“复核当前权限后只读原回执”两个函数。业务记录和该操作的回执要能在领域内一并确认。审批点用 `WorkUnit.approval`，审批后只允许纯计算。给契约含义不兼容的变更分配新标识和新单元版本，并保留仍被使用的旧实现。

如果是可对外发起的新输入契约，再实现 `SopInputHandler.Json<I>` 或 `File<I>`，标记 `@SopInputHandler.Entry`。处理器声明契约、请求键、直接/岗位准入和目标资料校验；工作站启动时自动扫描，所有入口共用同一注册表。重复契约使启动失败，未注册契约不能从 HTTP 发布为首步。[扫描配置](../backend/src/main/java/mailuo/workbench/bootstrap/wiring/SopEntryConfiguration.java) · [入口协议](../backend/src/main/java/mailuo/workbench/platform/workflow/api/SopInputHandler.java) · [客户建档入口实例](../backend/src/main/java/mailuo/workbench/business/crm/adapter/in/CustomerCreationEntry.java)

可对照[工作单元契约](../backend/src/main/java/mailuo/workbench/platform/workflow/api/WorkUnit.java)、[文件提交示例](../backend/src/main/java/mailuo/workbench/business/filework/application/FileWorkUnits.java)、[核验信息示例](../backend/src/main/java/mailuo/workbench/business/fileverification/application/FileVerificationUnit.java)、[任务创建单元](../backend/src/main/java/mailuo/workbench/platform/task/application/TaskCreationUnit.java)及[启动装配](../backend/src/main/java/mailuo/workbench/bootstrap/wiring/WorkflowConfiguration.java)。

## 一次办理的逻辑事务

MongoDB 的 `workflow_runs` 每次办理一条，记员工、固定 SOP 版本、输入及展开计划摘要、步骤数、下一步位置、状态和更新时间。运行号从员工、SOP、版本与请求身份稳定生成。文件、跟进、通用送审沿用原请求键；仅有业务编号的旧表单同时使用本次提交内容识别尝试，纠正一份尚未受理的表单后仍能提交。文件字节由文件域流式比对。原件、业务明文和授权决定留在各自领域。

| 中断位置 | 用同一申请再办一次 |
| --- | --- |
| 领域可能已经写入，流程还没记成 | 用同一节点操作键或稳定业务键再提交。已经写成时领域返回原回执，流程再推进一步。 |
| 前一步已确认，后一步失败 | 前一步只读已提交回执并重验权限，纯计算可重算；从尚未确认的写入继续。进度按原位置作条件更新。 |
| 全部办完，客户端没收到响应 | 按当前权限重取回执。客户建档得到原始版本，不会多建客户。 |
| 已送人工审批 | 挂起记为 `WAITING`。决定及获批后的纯计算结果由审批域一起保存，流程登记为 `COMPLETED` 或 `RETURNED`。重放送审或同一决定可对齐两个记录。 |

`nextStep` 从 0 起算，等待或退回时指向审批步骤。运行中的最近一次写入失败记为 `FAILED`；进程突然终止时可能仍为 `RUNNING`，下一次重放同样可续办。已确认的业务写入保留。恢复由原请求重试触发，工作站不在后台替员工绕过当次授权办理。[逻辑事务执行装饰器](../backend/src/main/java/mailuo/workbench/platform/workflow/application/WorkflowTransactions.java) · [Mongo 状态存储](../backend/src/main/java/mailuo/workbench/platform/workflow/adapter/out/mongo/MongoWorkflowRunStore.java)

## 验证

2026-11-20，隔离 MongoDB、PostgreSQL 上的后端全量 Maven 测试 58 项通过，失败、错误、跳过均为 0。测试包含已确认步骤只读恢复、同节点业务写入重试、审批先于或晚于等待登记，以及一个全新输入契约通过 Spring 扫描后发布、绑定与办理。[逻辑事务用例](../backend/src/test/java/mailuo/workbench/platform/workflow/application/WorkflowTransactionAdviceTests.java) · [新契约 HTTP 用例](../backend/src/test/java/mailuo/workbench/business/entryfixture/SopEntryHttpTests.java)

同日用本次构建的 JAR 做了客户建档故障演练。临时 Mongo 校验规则只阻断运行进入 `COMPLETED`，客户档案及其回执照常写入。第一次 HTTP 失败，库中已有一位客户，运行位置为 0。解除故障、重启 Java、用同一员工重发原申请后返回版本 1，原运行进度成为 1，再次重发仍只有一位客户。仓内 HTTP 验收同时验证文件重放、撤权、任务岗位办理和运行进度跨进程重启保存。[SOP 骨架验收脚本](../dev/verify-sop.cjs)

2026 年 11 月 18 日，[顺序执行器的两项单元测试](../backend/src/test/java/mailuo/workbench/platform/workflow/application/SequentialWorkflowsTests.java)通过，失败、异常、跳过均为 0。用例覆盖员工和版本传递、按序传递结果、契约不兼容时在首步前拒绝、执行中失败后停止、拒绝重复注册。端到端复验入口见[隔离环境 SOP 验证脚本](../dev/verify-sop.cjs)。

同日通过 Java 服务、独立 MongoDB 和 PostgreSQL 的 HTTP 验收。员工通过文件入口提交 1,048,587 字节，回执摘要与原件相符，下载内容逐字节一致。第二个 SOP 复用同一提交步骤并返回校验行。相同提交重放返回原回执，更换内容或文件名返回 409。匿名、跨员工和撤权后的访问按权限被拒绝。重启 Java 后仍能读取已发布定义、回执和文件。

岗位验收实测了并发绑定、同一 SOP 的两个版本共存、解除其中一版后继续办理另一版，以及含空格和特殊字符的岗位编号。员工通过岗位入口创建任务，从直接入口重放得到同一任务；同编号异文返回 409。无权代派、他人借用办理链接、任职结束后使用旧入口均被拒绝。只有部门级文件授权的任职员工可以看见绑定，提交个人文件返回 403。

在这组隔离数据库上再执行完整 Maven 测试，目录与文件 MongoDB 条件用例、PostgreSQL 条件用例和 Spring 启动测试均启用。7 个测试类共 13 个用例通过，失败、错误、跳过均为 0。

合同受限暂存、人工核对脱敏件、按受众发布等流程的业务决定见[合同权限评审决议](references/enterprise-backend-audit-20261118.html#contract-permission-review-decision)。这些场景需要领域工作单元、授权和审批等配套实现及单独验收。
