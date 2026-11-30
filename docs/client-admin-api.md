# 客户端管理接口

开发时从 `backend/src/main/resources/application.properties` 读取配置。发布后，运维将 `application.properties` 放在服务器 JAR 的启动目录。Java 在每次启动时读取其中的 `mailuo.admin.username` 和 `mailuo.admin.password`。配置的管理员缺失时创建账号，MongoDB 只保存带盐的密码散列。管理员已存在时保留当前密码、启停状态和会话版本。遗忘密码可由运维只删除 `employee_accounts` 对应管理员记录，保留人员档案，下次启动按初始配置建号并使用新的账号版本。已有同名普通员工或另一个管理员时报告配置冲突。

所有员工使用 `POST /api/v1/auth/login` 登录，`GET /api/v1/me` 返回 `employeeId`、`displayName` 和 `permissions`。客户端根据 `directory.manage`、`directory.read` 或 `accounts.manage` 展示组织人员入口。Java 在每次请求时检查会话和权限。超级管理员拥有全部已实现的平台权限，包括目录管理和已接入领域的任务授权。

员工用当前会话访问 `GET /api/v1/me/appointments` 查看本人任职历史。接口使用会话中的人员标识，返回按生效时间升序排列的数组，每条包含 `personId`、`organizationId`、`organizationName`、`positionId`、`positionName`、`effectiveFrom`、`effectiveUntil`、`status`。两个名称取自当前目录，缺少名称时返回对应标识。时间为 UTC，未设结束时间返回 null。服务端按同一时刻计算各段任职的状态，分别为 `UPCOMING`（待生效）、`ACTIVE`（任职中）、`ENDED`（已结束）。无任职时返回空数组。

以下管理路径统一以 `/api/v1/admin` 为前缀。

| 请求 | 请求 JSON 或成功结果 |
| --- | --- |
| GET /me | 旧客户端兼容入口。新客户端使用普通账号接口 `GET /api/v1/me`。 |
| GET /directory | `{organizations,people,positions,appointments}`，各数组结构见下 |
| POST /organizations | `{id,displayName,parentOrganizationId?,responsibilities?,managerPersonId?}`，根部门的上级传 null 或省略。 |
| POST /organizations/update、/organizations/delete | 更新传 `{id,displayName,parentOrganizationId,responsibilities?,managerPersonId?}`，删除传 `{id}`。修改上级需同时拥有原部门和目标上级的管理权限，移到顶层需公司范围权限。不能移到自身或下级。 |
| POST /people、/people/update、/people/delete | 建档、更新档案用 `{id,displayName,profile?}`，需目录维护权。删除用 `{id}`，如已开户须先由账号管理员删除账号。现有员工通过离职流程进入离职状态。 |
| POST /positions | `{id,displayName,organizationId}`，公司级岗位可归属一个现有的公司本级组织节点。 |
| POST /positions/update、/positions/delete | 更新传 `{id,displayName,organizationId}`；删除传 `{id}`。岗位有尚未结束的任职时不能换部门。 |
| POST /accounts | `{personId,username,displayName,password,profile?}`。已有人员开户需账号管理权。首次建档并开户需同时拥有目录维护权和账号管理权。 |
| POST /accounts/status | `{personId,enabled}`；enabled 为布尔值，不允许停用当前管理员 |
| POST /accounts/password | `{personId,password}`。重置普通员工的密码，同时撤销该账号在所有设备上的旧会话。超级管理员凭据由工作站启动配置维护。 |
| POST /accounts/update、/accounts/delete | 仅修改登录名用 `{personId,username}`，原会话立即失效。删除用 `{personId}`，保留人员和任职履历。旧客户端若在更新请求中还传显示名或档案，需同时拥有目录维护权。 |
| POST /people/offboard/preview | `{personId}`，返回 `planVersion`、账号状态、当前及未来任职数量、未完任务和可接手人员。 |
| POST /people/offboard | `{personId,planVersion,transfers:[{taskId,version,recipientId}]}`。无任务传空数组。离职完成返回 204。 |
| POST /appointments | `{personId,positionId,effectiveFrom,effectiveUntil?}`；整个任期一次写入。同人同岗不能重叠，可首尾相接。 |
| POST /appointments/update | `{personId,positionId,effectiveFrom,newPositionId,newEffectiveFrom,newEffectiveUntil}`。前三项标识原任职，后三项完整替换；新的结束时间传 null 表示开放。 |
| POST /appointments/delete | `{personId,positionId,effectiveFrom}` 撤销指定任职。更正和撤销均留存操作人、服务器时间、前后值。 |
| POST /appointments/end | `{personId,positionId,effectiveFrom,effectiveUntil}`；开始时间须对应原记录 |
| POST /positions/sops/bind、/positions/sops/unbind | `{positionId,sopId}`；增删单项，保留其他绑定 |

人员、部门和岗位的 ID 不可修改。部门有下级、所属岗位、任职或修正历史时禁止删除。岗位有 SOP 绑定、任职或修正历史时禁止删除。员工有任职、修正或任务履历时保留档案，可单独停用或删除普通账号。内置超级管理员通过运维管理，产品人员目录和管理选择器不列出该账号，档案、账号和任职接口也拒绝将其作为维护对象。员工账号删除后，即使按原 ID 和登录名重新开户，旧会话也不能使用。

管理台和本机 CLI 的目录写入、启动引导共用操作系统文件锁，支持一台工作站以同一 OS 用户及相同 JVM 临时目录连接企业库。部署时不要从其他主机或用户同时直写同一目录库。一次任职修订与其履历记录在同一人员文档按版本原子落库；员工账号与档案分属两个集合，先建档后开户、先删除登录资格再删档，意外中止可留下无账号人员，重试可继续处理。

目录数据只返回显式字段：

- organizations 的基础字段为 `{id,displayName,parentOrganizationId,actions}`。在部门资料可读的范围内，另有 `responsibilities`、`managerAssigned`。负责人档案可读时返回 `managerPersonId`、`managerDisplayName`、`managerAvailable`，其中 `false` 表示已离职或离职办理中。
- people：`{id,displayName,profile,username,enabled,superAdmin,actions}`。没有账号时 username、enabled 为 null。仅有该员工账号维护权时，返回账号摘要，`profile` 为 null。按人计算的 `actions` 可包含 `profile.read`、`profile.edit`、`profile.delete`、`account.manage` 或 `employee.offboard`。登录名和人员 ID 全库唯一，显示名可重名。
- 部门、岗位保留目录字段。部门 `actions` 提示是否可编辑、删除、添加下级部门或在该部门添加岗位，岗位 `actions` 提示是否可编辑或删除。写入时 Java 继续检查目标部门权限和业务引用。
- positions：`{id,displayName,organizationId,standingTaskSopIds}`；最后一项为 SOP 标识数组。
- appointments：`{personId,organizationId,positionId,effectiveFrom,effectiveUntil}`；包括历史和未来记录。时间为带时区的 ISO 8601，例如 `2026-11-17T00:00:00Z`。任期含开始、不含结束；未设结束时间为 null。

POST 请求使用 `application/json`；目录旧接口成功返回空的 200 或 204，客户端均按成功处理后重读。新增返回记录的接口保留其 JSON 结果。401 表示缺少有效会话（含停用或已撤销），403 表示有效员工会话没有管理权限，400 表示入参无效，409 表示标识占用、任职冲突或状态冲突。错误信息由 `code`、`message` 提供。账号停用后再启用不会恢复旧会话。

## 组织架构模板

模板管理领域在启动时读取 `backend/src/main/resources/templates/organizations.json`，校验版本、编号与上下级关系后发布目录。部署可设置 `mailuo.templates.organizations=file:/路径/organizations.json`，修改配置后重启 Java。`GET /api/v1/templates/organizations` 需要 `directory.manage`，返回 `[{id,name,description,version,departments}]`。每个部门包含 `id`、`displayName`、`parentOrganizationId` 和 `responsibilities`。

微型企业合并综合事务，小企业职能通用模板单列财务。商贸、专业服务、轻工制造、科技研发模板按各自的业务环节划分职责。设计参考[财政部《小企业内部控制规范（试行）》](https://www.mof.gov.cn/gkml/caizhengwengao/2017wg/wg201708/201711/t20171108_2746247.htm)和[工信部《工业中小企业管理提升指南（试行）》](https://www.miit.gov.cn/zwgk/zcwj/wjfb/tz/art/2024/art_f42cb8a9308748a4b09a8218cd6a41d1.html)。

选择模板会生成可编辑的草稿。确认后按父子顺序调用部门创建接口，完成后立即显示所选上级下的部门。沿用已有部门时保留其当前资料。`responsibilities` 保存部门定位、主要职责和适合分派的具体任务，支持多行，最多 2000 字，可作为后续组织健康评估的资料。负责人从可读且未离职的员工档案选择。更新时省略这两个字段则保留原值，传 null 或空字符串则清除。离职中的负责人保留关联并标为不可用，维护部门时可换人或清空。删除负责人档案前须先解除部门关联。

## 管理入口与领域边界

离职办理需同时拥有目标员工的档案与账号维护权，以及相关任职部门、任务和接手人员的维护范围。确认前逐条校验任务版本及接手人，接手人须有已启用的账号。过期方案返回 409，需重新预览。执行时记录离职生效时间，停用账号并撤销会话，转交所有未完任务并保留主责部门，结束当前任职并撤销待生效任职，最后将档案标为离职。员工和已结束任职继续保留。

离职写入跨多个文档。中断后用同一入口重新预览并继续，已完成的交接仍保留。办理中或已离职的员工不能开通或启用账号、接收新任务或增加当前及未来任职。

| 入口或模块 | 所负责的决定 |
| --- | --- |
| 客户端表单和 CSV 导入 | 管理页搜索框筛选当前已加载的目录。管理员通过表单维护记录，批量导入在预览确认后逐行调用管理接口。 |
| `bootstrap.http` 与 `bootstrap.ops` | HTTP 入口校验会话、对应动作及对象的人员和部门范围。组合用例协调“建立人员并开户”等跨模块操作。 |
| `platform.directory` 组织目录 | `DirectoryEditor` 管理部门层级、岗位归属、人员档案与引用检查。`AppointmentSchedule` 校验任职区间和同岗重叠规则。更正或撤销任职时保留操作人和前后值。 |
| `platform.identity` 身份 | 管理登录名、密码、账号启停和会话失效。删除普通账号可以保留人员档案及任职历史。 |
| 各模块的 `port.out` 和 `adapter.out.mongo` | 应用用例依赖本模块定义的存储接口，由相应的 MongoDB 适配器读写集合。 |

## 基础设置接口补充（2026-11-18）

以下仍由 Java 做权限裁决，客户端显隐只用于操作提示。管理角色用于工作站管理；岗位不产生业务权限。

| 路径 | 用途 |
| --- | --- |
| GET `/api/v1/admin/settings/catalog` | 已获权管理员所需的人员/部门选择元数据 |
| GET/POST `/api/v1/admin/access/roles` | 角色动作列表、启停及版本更新 |
| POST `/api/v1/admin/access/grants/list`、`/api/v1/admin/access/grants`、`/api/v1/admin/access/grants/revoke` | 人员授权、部门范围、到期及撤销 |
| GET `/api/v1/admin/audit` | 按主体、对象、时间、动作、请求编号检索操作；限制分页大小 |
| GET `/api/v1/admin/people/fields`；POST `/save`、`/read`、`/values` | 字段定义和员工字段值，分别做版本检查 |
| GET/POST `/api/v1/admin/reference/customers`、`/classifications` | 客户与分类主档，更新须带当前版本；停用保留引用 |
| GET `/api/v1/me/tasks`；POST `/api/v1/admin/people/tasks` | 本人任务或受权人员任务的当前与历史记录 |
| POST `/api/v1/tasks/create`、`/transfer`、`/move`、`/complete` | 基础任务创建、转交人员、移交部门和完成 |
| GET `/api/v1/me/assessments`；POST `/api/v1/admin/assessments/read`、`/record` | 本人或专门获权人员读取/登记测评结果 |
| GET `/api/v1/me/models`、`/api/v1/me/model-usage` | 当前员工可用模型及本人用量 |
| GET `/api/v1/admin/models`；POST `/save`、`/allowances/list`、`/allowances`、`/usage` | 公司模型路由、按人额度及汇总 |
| POST `/api/v1/model/chat/completions` | 当前员工会话调用公司模型网关 |

`profile` 字段包含 `gender`、`employmentStatus`、`homeOrganizationId`、`workPhone`、`workEmail`、`hireDate`、`specialties`、`tags`、`notes`，具体枚举及边界见 `EmployeeProfile` 和 `EmployeeProfileForm`。未传或传 null 的 profile 保留已有资料；显式 `{}` 使用默认资料，避免导入时隐式覆盖。账号启停独立于档案状态。

所有 API 响应含 `X-Request-Id`，错误页面显示该编号以便追查。字段类型、任务、客户、角色和路由的更新发生版本竞争时返回 409。模型密钥不回显，留空保留原值。各接口的具体 JSON 对应 `bootstrap.http` 中的强类型请求记录。实现、故障边界和实测证据见[基础设施实现与验收](infrastructure-implementation.md)。

## 工作任务与岗位办理

员工工作台的「工作任务」直接打开任务清单。管理员在「基础设置 → 角色与操作权限」配置 `tasks.read`（查看任务）或 `tasks.manage`（派发、转交、移交部门和完成），再在「人员授权与范围」选择员工、范围和期限。任务主管只需任务权限即可使用。组织、档案和登录账号继续分别使用其对应的管理接口。

| 请求 | 用途 |
| --- | --- |
| GET `/api/v1/tasks/workbench?status=IN_PROGRESS&page=0` | 返回 `organizations`、`people`、`tasks`、`hasMore`。每页 30 项，`COMPLETED` 查询已完成任务。员工可见自己负责的工作，有范围授权者另可见主责部门内的工作。候选人只含派发所需的姓名、编号、归属部门。 |
| POST `/api/v1/sops/work-task-create/versions/1/runs` | 桌面「派发任务」提交 JSON，字段为 `id`、`title`、`ownerId`、`organizationId` 及可选 `sopId`。同一表单重试沿用任务编号；旧 `/tasks/create` 与 SOP 使用相同的 Java 任务用例。 |
| POST `/api/v1/tasks/transfer`、`/move`、`/complete` | 使用任务 `id` 和当前 `version`，转交时另传 `ownerId`，移交部门时另传 `organizationId`。过期版本返回 409。 |
| POST `/api/v1/admin/positions/sops/bind`、`/unbind` | 岗位管理员提交 `positionId`、`sopId`、已发布的 `version`，固定办理版本。旧文本入口仍可读取。 |
| GET `/api/v1/me/standing-tasks` | 返回本人当前有效任职对应的入口。客户端按 `canRun`、`inputType` 展示操作，向服务端给出的 `runPath` 提交文件、任务表单或通用事项。 |

新建他人的任务须同时覆盖接手人档案归属与任务主责部门。本人可以在自己的归属或有效任职部门创建个人任务。主管派发和员工自行办理共用同一个任务编号、负责人、版本和变更历史。SOP 的契约、执行与重试边界见[工作单元与 SOP](work-units-and-sop.md)。

## 组件搭建与通用事项

固定标签的项目规则见[基础组件与领域数据模型](components-and-domain-data.md#固定内容标签)。员工可用 `GET /api/v1/content-labels` 取三类五项的固定目录，`GET /api/v1/me/content-labels` 取本人当前能使用的标签。公司范围 `permissions.manage` 可通过 `GET` 或 `PUT /api/v1/admin/content-labels?subjectType=DEPARTMENT&subjectId=…` 管理部门配置，个人配置将类型改为 `PERSON`。保存正文为 `{"version":0,"labels":["TECHNICAL"]}`，清空标签用 `[]`，并携带界面刚读到的版本。文件提交的每个标签使用一个 `label` 查询参数，回执的 `labels` 描述当时归档版本。

`GET /me` 返回有效动作 `permissions` 及全公司范围的动作 `globalPermissions`。组件和 SOP 的发布控件分别取决于 `globalPermissions` 中的 `components.manage` 和 `sops.manage`。Java 在受理两类发布请求时分别核验该动作与全公司范围。

目录读取、组件发布、岗位办理及审批接口见[基础组件与领域数据模型](components-and-domain-data.md#管理和运行接口)。审批决定的 JSON 使用 `decision` 和 `reason`，决定为 `APPROVE` 或 `RETURN`，退回必须填写原因。员工自己的事项和审核待办使用 `offset`、`limit` 分页。

## 客户关联与合同登记

以下路径相对于 `/api/v1`。员工通过当前会话访问，客户维护岗位的有效任职和负责部门决定写入范围。

| 操作 | 方法与路径 | 请求与结果 |
| --- | --- | --- |
| 查看客户关系 | `GET /crm/customers/{id}/relationships` | 返回 `{version,nodes,edges}`。节点含类型、编号与显示名称。负责人和协作者的边由人员指向客户，合同边由客户指向合同。 |
| 查候选员工 | `GET /crm/customers/{id}/assignees?q=关键词` | 空关键词列出客户负责部门当前可工作的在任员工。本部门按姓名或编号匹配部分文字，跨部门仅在完整姓名或编号匹配且对方当前有市场任职时返回。结果为 `[{id,name}]`。 |
| 市场人员查本人客户 | `GET /crm/me/market-customers?q=&offset=0&limit=50` | 以本人有效市场任职及现行指派筛选启用客户。返回 `[{id,name,organizationId,organizationName,role}]`，部门名称取自组织目录，角色为 `OWNER` 或 `COLLABORATOR`。结果按客户名称、编号排序，支持客户名称或编号关键词，单页 1 至 100 条。 |
| 调整人员关系 | `PUT /crm/customers/{id}/relationships` | 提交 `{version,ownerId,collaboratorIds}`，成功返回最新关系图。`ownerId` 可为 null，空数组可清除全部协作员工。同一人只能出现一次。首次写入用版本 0，此后使用图返回的人员关系版本。冲突时返回 409。 |
| 登记合同 | `POST /contracts` | 提交 `{id,number,title,customerId,version:0}`。合同标识用于构造稳定链接，合同编号是业务编号。同一公司库内两者各自唯一。完全相同的登记可安全重试，编号冲突返回 409。 |
| 查看合同登记 | `GET /contracts/{id}` | 返回 `{id,number,title,customerId,version}`。看不到对应客户或登记不存在时均返回 404。 |

查看关系沿用客户读取范围。人员节点的 `availableForCustomer` 表示该员工当前是否可工作，并在负责部门任职或持有其他部门的有效市场任职。资格失效后，关系图保留原边和人员编号，此字段为 false，供维护人调整指派。写入要求客户启用，服务端在目录写锁内重新核验会话、岗位范围及业务引用。图的合同节点来自合同登记的 `customerId`，新登记合同后再次读取即可看到。合同节点名称取合同标题。客户停用后，原有登记仍能按客户读取范围查阅。

`GET /crm/context` 的 `marketPositionIds` 返回本人当前拥有市场职责的岗位编号，兼任的其他岗位使用各自的办理权限。

## Agent 会话保存与恢复设计

合同录入目前把对话、未发送输入、关联客户和核对表单保存在 Vue 页面状态里。Java 按会话 ID 保存已完成的轮次，未关联客户的服务端会话会过期。履约跟进打开时会重新读取历史问答，通用 Agent 也已有独立的会话接口。客户端需要能列出、打开和恢复自己的会话，并把未提交的编辑从页面状态移到本地存储。

| 层 | 职责 |
| --- | --- |
| Vue | 渲染会话列表和时间线。按消息类型渲染普通问答、文件、识别进度、客户确认卡、核对表和登记回执。通过 Tauri 命令读取和修改数据。 |
| Rust | 在桌面应用数据目录维护 SQLite。发送前持久化用户问题，编辑时自动保存草稿。管理会话索引、最后打开位置、待同步操作和上传回执。关闭窗口、切换页面和切换会话都沿用相同的恢复流程。 |
| Java | 保存服务端会话、模型结果和业务回执。判断账户、部门、材料与内容标签权限，处理会话续做和业务提交。合同录入、履约跟进和普通对话可继续使用各自的已有领域接口。 |

本地索引按公司服务实例及账户隔离。合同正文、摘录、金额、日期和草稿明细属于受保护内容，持久化内容采用操作系统保护的密钥加密。重新登录后按当前权限恢复可见内容。断网时可保留本机未发送的编辑，受限业务内容的读取、续做和提交以当前授权为准。会话记录只保存附件引用和处理状态，原件的离线暂存另受合同资料保留规则约束。

### 会话、消息与草稿

- 会话有稳定的本地 ID，另存 Java 会话 ID、业务类型、业务引用、标题、更新时间和当前阶段。合同提交后保留原会话并关联合同台账号。
- 消息以稳定轮次 ID 追加。关键业务动作作为结构化结果保存，例如员工确认关联客户、单页复核完成、合同登记成功。进度更新只保存最近状态和终态，避免每次进度变化都生成历史消息。
- 核对表单独保存最新草稿和版本，包括人工修改的合同字段、计划和预计日期、客户端未发送的文字、客户确认状态及页码证据。模型重新提取只更新仍沿用模型候选的字段。
- 待同步操作保留操作 ID、目标及服务器回执。连接中断后先查询操作的实际结果，再决定是否补发。同一轮次或登记操作只接受一次，客户端收到回执后在一个本地事务中合并消息、草稿状态和同步标记。

### 第一阶段验收

先落合同智能体录入。在合同管理内提供按更新时间排列的「录入记录」，从「未完成」打开后恢复原对话和核对卡。Java 现有按 ID 读历史的接口可用于恢复模型轮次，另需补可恢复的会话摘要查询和此会话的录入草稿状态。服务端临时原件过期时保留已授权恢复的记录和草稿，单页重试可要求经办人重新选择同一原件，并凭文件摘要核对。

1. 上传一份合同并修改金额或延期，保留客户待确认状态。退出客户端，再打开同一会话，检查轮次、草稿、出处和确认状态。
2. 切到台账、开始另一份合同，再切回第一份。两份草稿和操作各自保留。
3. 提交时中断连接并重开。根据服务器回执恢复到已登记，台账只有一条记录。
4. 换账号或撤销合同资料权限。缓存的合同内容不可继续打开。

同一套客户端会话列表和消息卡片后续可接入履约跟进和通用 Agent。跨设备继续编辑时，由 Java 同步带版本的草稿和已确认操作，本地保存尚未同步的修改。

## 月度统计与任务明细

当前指标为 `task-completions`。三个入口调用同一份 Java 指标实现。

| 调用入口 | 统计路径 | 权限与范围 |
| --- | --- | --- |
| 个人 Harness | `/api/v1/me/reports/task-completions` | 员工 Bearer 会话，固定只看完成时由本人负责的任务。管理员使用此入口也取本人范围。 |
| 领导委托企业智能体 | `/api/v1/enterprise-agent/delegations/reports/task-completions` | 员工 Bearer 会话，要求全公司范围的 `reports.company.read`。生成与读取明细均重新核验。 |
| 独立企业智能体 | `/api/v1/enterprise-agent/reports/task-completions` | 企业服务 Bearer 凭据，仅供专用报表入口。它与员工会话、模型凭据分别配置。 |

向相应统计路径 `POST {}` 查询本月，也可用 `{"month":"2026-11"}` 指定月份。响应包含 `reportId`、`metric`、`month`、`zoneId`、`asOf`、`scope`、`total` 与 `departments`。每个部门有 `organizationId`、`organizationName` 和 `count`。`asOf` 是本次查询的时间界限。

向原统计路径加 `/{reportId}/evidence?organizationId=部门编号&limit=30` 发 `GET` 取得来源任务。省略 `organizationId` 可核对总数。响应 `items` 含 `taskId`、`title`、`ownerId`、`organizationId`、`completedAt`、`version`。`nextCursor` 非空时原样用于下一页，`limit` 为 1 至 100。报告限原调用主体使用，24 小时内可下钻；过期后重新生成。

独立服务调用时，由部署环境将随机凭据注入 Java 服务和企业智能体的 `MAILUO_ENTERPRISE_REPORT_TOKEN`，取 32 至 256 位可见 ASCII 字符，不含空格。轮换后重启 Java 服务并更新调用方。未配置时独立服务入口拒绝请求，员工与获权领导仍可从客户端使用。角色管理里为获授权领导单独勾选公司报表权限，再授予全公司范围。

## 员工档案批量导入（2026-11-24）

正式 Tauri 员工管理工具栏提供「导入」。先下载 CSV 模板，选择默认归属部门，再选择文件。前端将部门名称或编号解析为已授权部门，入职日期复用 `appointment-time.ts` 的日期预处理器。预检结果分页显示姓名、编号、部门、标准日期和逐行结果；确认后才建档。

- `POST /api/v1/admin/people/import/preview`：`{rows:[{line,id,displayName,profile}]}`，只校验，不写人员。
- `POST /api/v1/admin/people/import`：同一输入，逐行重新校验并建档。
- 返回 `[{line,id,displayName,status,message}]`，状态为 `READY / IMPORTED / EXISTS / ERROR`。未知档案字段仍由 `EmployeeProfileForm` 拒绝；枚举、邮箱、部门及日期仍用现有档案校验。
- 每请求 1—100 行；客户端自动分批，不把整份文件限制为 100 行。文件内重复编号在提交前标记，现有编号跳过。写锁内再次检查，重复提交不会覆盖原姓名或档案。
- 每行沿用 `directory.manage` 的部门授权，超级管理员档案保护照旧；预检和提交分别以当前请求身份判断。导入不创建账号、授权、岗位或任职。
- 网络中断后可以继续提交尚未完成的行；若上一批实际已落库，服务器返回「已跳过」，不会重复建档。修正文件后可更换文件重新预检。

手测：员工管理 → 导入 → 下载模板；准备一条本部门、一条无权部门、一条已有编号和一条不合法日期。预检不应新增任何档案，确认只提交通过的行，已有资料不变，成功档案没有登录账号或任职。
