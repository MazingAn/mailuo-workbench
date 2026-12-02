# 工作站业务能力与对话入口

本表按 Java 工作站的领域用例、HTTP 控制器、工作流配置和对话注册代码核对。路径均以 `/api/v1` 为前缀。运行时实际可见的记录、可执行的动作以及已发布 SOP 版本，以发起查询或确认时的员工身份和业务域裁决为准。

## 已登记的对话操作

查询、待确认办理卡、通用生成和场景转交共用同一注册目录。员工自助能力及其办理边界见[员工工作台与业务闭环盘点](business-research/employee-workspace-capability-audit.md)。一次模型分解可以选用多项。目录列出可调用的操作，数据是否存在、当前员工能否查看，以及办理是否已经保存，均取决于本次运行结果。

| 用途 | 注册标识 | 交付结果 |
| --- | --- | --- |
| 工作通讯录 | `employee.count`、`employee.roster`、`employee.identity`、`department.count`、`department.roster`、`department.manager` | 当前在职人数、名单和工作身份，或指定部门的人员与现任负责人 |
| 台账选择与关联查询 | `project.latest_activity`、`contract.highest_amount`、`contract.latest_signed`、`contract.linked_projects`、`project.contract_amount` | 按对应口径选项目或合同，读取有依据的合同额、签约客户、项目关联或进度 |
| 具体档案 | `resource.project`、`resource.contract`、`resource.customer` | 根据引用、名称或编号读取授权字段及摘要，必要时将获准的依据交给模型分析 |
| 日常工作查询 | `task.my_open`、`approval.my_submissions`、`workflow.my_standing`、`invoice.search`、`knowledge.search`、`market.my_customers`、`workflow.published`、`meeting.my_meetings`、`project.my_participation`、`approval.my_inbox`、`worklog.my_week`、`model.my_quota` | 本人工作清单与员工可见的领域检索结果，适用范围见下表 |
| 办理前核对 | `action.contract_project`、`action.customer_interview`、`action.project_note`、`action.office_request` | 在对话中打开关联、访谈、备注或本人办公申请卡，由原业务域处理确认并保存 |
| 对话与转交 | `conversation.general`、`scene.current`、`conversation.clarify`、`conversation.unsupported`、`conversation.action` | 通用生成、转回专用合同工具，或逐项说明缺少的对象、资料及尚未接通的操作 |

## 新增的只读对话能力

| 注册标识 | 可输入的范围 | 返回与来源 | 当前授权 |
| --- | --- | --- | --- |
| `task.my_open` | 本人，无参数。菜单名称“我的待办”可直接命中 | 进行中的收件箱事项、已登记的截止时间。来源 `MY_OPEN_TASKS` | 同 `GET /me/tasks`，服务端提供员工标识。剔除已转出、已完成、已过期和归档项 |
| `approval.my_submissions` | 本人，无参数 | 本人送审事项标题以及待审、通过或退回状态。来源 `MY_APPROVAL_SUBMISSIONS` | 同 `GET /me/approvals`，以当前员工为提交人查询 |
| `workflow.my_standing` | 本人当前任职，无参数 | 岗位、绑定的流程及版本、能否进入办理。来源 `MY_STANDING_SOPS` | 同 `GET /me/standing-tasks`，检查在岗状态和岗位绑定。办理时仍会重新授权 |
| `invoice.search` | 可省略检索词。可按发票号、销售方、购买方或备注中的原词检索 | 最近更新的可见票据，列票号、日期、价税合计、币种和登记状态。来源 `INVOICE_SEARCH` | 同 `GET /invoices`，由 `Invoices.list` 建立 `invoices.read` 的部门范围和仅本人范围 |
| `knowledge.search` | 可省略检索词。检索资料标题、文件名、摘要和标签 | 匹配的资料名称、归属项目和文件名。来源 `KNOWLEDGE_DOCUMENT_SEARCH` | 复用 `DOCUMENT` 资源检索。先验证项目阅读权，再检查知识共享规则。财务资料还须有明确知识阅读授权及财务标签 |
| `market.my_customers` | 本人负责或协办，可选客户原文检索词 | 客户名称、负责或协办角色、归属部门。来源 `MY_MARKET_CUSTOMERS` | 复用 `MarketCustomers.assigned`，先核当前市场岗位，再按本人的现行分派读取。无该岗位返回权限不足 |
| `workflow.published` | 可选流程名称或编号中的单一检索词 | 已发布 SOP 的名称、标识和版本。来源 `PUBLISHED_SOP_SEARCH` | 同 `GET /sops` 的员工共享目录。某员工能否办理由岗位绑定和业务权限另行决定 |

每项最多列出八条，超出时提示还有记录。空结果也提供可回查来源。目录内容或读权变化时，按当前身份重新执行同一查询、核对已引用的结果。上述查询无需办理确认。按客户或项目关联筛发票、按开票日区间求和、按正文全文检索知识资料，均超出这两个检索操作的输入契约。

## 领域与正式出口

“办理卡”表示模型可以准备材料，员工在产品中核对后提交。表内“正式页面/API”表示该项已有业务入口，尚无对应通用对话执行器。资料在会话引用选择器中可选，仅说明存在读权可复核的来源。

| 领域 | 已实现的用例及关键入参 | 权限、确认与业务出口 | 通用对话覆盖 |
| --- | --- | --- | --- |
| 工作通讯录 | 公司及部门在职人数、主归属花名册、按姓名或读音找员工、部门负责人。输入部门或员工姓名 | 当前员工可读的工作身份投影，`GET /me/workplace-directory/{people,roster,department-manager}`。人员敏感字段另行授权 | `employee.count`、`employee.roster`、`employee.identity`、`department.count`、`department.roster`、`department.manager` |
| 组织、人事与考核 | 组织、岗位、任职、员工资料、动态字段、人员导入预览和离职交接。记录或查阅考核。获取组织模板与基础分类 | 指定员工或组织、任职时间、版本。本人考核走 `GET /me/assessments`，他人考核需 `assessment.manage`。组织维护走 `/admin` 下相应操作并按组织范围裁决，交接先预览。模板目录为 `GET /templates/organizations` | 工作身份读查询见上行。人事维护、考核、模板配置走正式页面/API |
| CRM 客户 | 客户个人和单位建档、检索、修改、删除，批量导入预览。单位/个人关系、负责人和协办，职业履历、属性、关系评价及维度 | 客户编号、类型、归属组织、版本及业务字段。岗位维护范围、客户读取范围、专门属性/评价权分别核验。入口 `/crm/customers` 及其 `relationships`、`career`、`attributes`、`feedback` 子资源 | `resource.customer` 读取指定客户的授权摘要，提供可见关系。导入、删除、关系编辑和评价等走正式页面/API |
| 市场岗位、跟进与访谈 | 查询本人分派客户、记录跟进、查访谈及历史。配置岗位能力、本人区域/行业/渠道。访谈办理可含联系人和后续待办 | 检查市场岗位和客户分派关系。办理使用客户标识、请求标识、经办人核对的内容。入口 `/crm/me/market-customers`、`/crm/customers/{id}/follow-ups`、`/crm/me/marketing-profile` 和 `/admin/crm/positions` | `market.my_customers` 读取本人分派名单。`action.customer_interview` 准备人工确认卡，通过 `interview-actions/confirm` 提交和回查。岗位能力、画像维护走正式页面/API |
| 合同登记与审批 | 建台账、查材料草稿/已发布版/原件/财务/技术摘录、更新草稿、冻结版本送审、审批、删除，按登记签订日期选合同，按币种比最大金额 | 合同编号、版本、当前组织与材料标签。原件、草稿、财务摘录分别授权。送审和审核在对应业务入口核对材料与版本。入口 `/contracts/ledger`、`/contracts/{id}/{draft,original,finance,technical,submit,decision}` | `resource.contract`、`contract.latest_signed`、`contract.highest_amount`。最近签订和最高金额支持单一登记签订年份或年月，利润须有核算依据。送审和审批走正式入口 |
| 合同录入、履约与跟进 | 暂存原件、提取和校对工作草稿、登记合同。查询履约状态、计划/实际节点、验收或收付提醒、核对问题 | 草稿所有者、合同读/维护权、材料和版本分别校验。员工核对登记或确认实际节点。入口 `/contracts/intake/working-drafts`、`/contracts/{id}/fulfillment` 和 `/contracts/{id}/follow-up` | 当前合同专用场景 `scene.current` 交给专用流程。通用聊天不直接提交新合同或确认资金事实 |
| 项目档案与执行 | 项目建档、选模板/负责人、合同候选与确认关联/解除。阶段计划、当前执行实绩、阶段辅导、附加备注 | 项目、合同、步骤和预期版本。项目与合同行分别核读权，编辑和执行动作另核项目维护权。入口 `/projects`、`/projects/{id}/contracts/{contractId}`、`/projects/{id}/execution` | `resource.project`、`project.latest_activity`、`project.contract_amount`、`contract.linked_projects` 只读。`action.contract_project` 与 `action.project_note` 准备核对卡后办理 |
| 项目知识库与复盘 | 知识空间分区和模板、资料上传/列表/摘要/原件、合同归档目标、复盘及发布。输入项目、分区、文件或文档版本 | 项目可见性、知识读/维护权和财务标签逐项核验。入口 `/projects/{id}/knowledge-space`、`materials`、`retrospective`。打开知识空间可能初始化目录 | `knowledge.search` 只调用资料标签检索。`DOCUMENT` 可单独引用。上传、布局、原件归档和复盘发布走正式页面/API |
| 发票 | 查询台账、客户/合同/项目关联预览、草稿维护、确认登记、附件与作废。输入票号、购销方、金额、归属、关联标识、版本 | `invoices.read/manage/confirm` 各自按资源范围生效，确认登记需检查必填字段、金额与可读关联，作废需权限和原因。入口 `/invoices`、`/{id}/attachments`、`/{id}/void` | `invoice.search` 查目录。`INVOICE` 可作为可重核资料引用。登记、作废、上传和按关联对象筛选走正式入口。价税合计取自发票登记，收入和回款需各自核对事实 |
| 待办和交接 | 本人事项、详情、工作盘，创建、转派/移交、完成、过期、归档、删除、恢复和重开 | 当前员工、负责人/部门、任务版本。跨范围读取与委派另行核验。变更走 `/tasks/{create,transfer,move,complete,expire,archive,delete,restore,reopen}` | `task.my_open`。`TASK` 可作资料引用。CRM 核对卡可附带该次访谈待办。其余任务变更走正式入口 |
| 审批与版本核对 | 本人发起、可审收件箱、事项详情、通过和退回。通用审批单与领域送审批次分开 | 事项标识与决定，退回填写原因。审批收件箱按 `approvals.review` 及组织范围过滤，禁止自审。专用资源在所属业务核对。入口 `/me/approvals`、`/approvals/inbox`、`/approvals/{id}/decision` | `approval.my_submissions` 与 `approval.my_inbox` 分别查本人申请和待审事项。`action.office_request` 为明确发起的办公申请生成核对卡，签批及退回走审批入口 |
| 岗位 SOP、组件与文件 | 查工作单元和固定版本 SOP、组件模板，发布流程、岗位绑定、办理和结果回执。文件提交和核验 | 岗位入口按当前任职及固定版本绑定核验。运行按输入契约提交，需请求键的流程重试使用相同请求键。文件原件读取按提交权限和内容标签裁决。入口 `/work-units`、`/sops`、`/components`、`/me/standing-tasks`、`/file-receipts/{id}` | `workflow.my_standing` 查询本人岗位流程，`workflow.published` 查询已发布目录，`SOP` 可引用具体版本说明。发布 SOP、运行工作单元、上传文件或交接事项走原办理入口 |
| 月度指标 | 已实现任务完成量 `task-completions`。按月查询汇总、分页核查证据 | 输入 `YYYY-MM`、报告标识和游标。员工入口 `/me/reports` 只读本人。企业代理或显式委托通过各自认证入口查询公司范围 | 正式 API，尚无通用对话执行器 |

上表是此前首批 **13 个业务领域** 的覆盖口径。当前员工办公、会议和工作记录的覆盖情况见[员工工作台盘点](business-research/employee-workspace-capability-audit.md)。工作通讯录覆盖表列的员工查询。CRM、市场、合同登记、项目执行、项目知识库、发票、待办、审批、岗位 SOP 共 **9 个领域部分接入**，其中市场名单和流程目录分别使用 `market.my_customers` 和 `workflow.published`。合同录入与履约 **1 个领域** 依靠专用场景衔接。人事维护与考核、月度指标 **2 个领域** 尚无独立通用对话操作。每个领域的办理出口和未接操作见上表。这一计数按领域统计，单个领域可含多个查询、表单或流程。

工作台将 `EMPLOYEE`、`CUSTOMER`、`PROJECT`、`CONTRACT`、`DOCUMENT`、`INVOICE`、`TASK`、`SOP` 作为员工可选来源。聊天组织、语音识别及合成、词库、附件、模型网关、身份令牌、审计和权限配置承担基础服务职责。

## SOP 目录与注册方法

工作站启动时登记六个 SOP v1，分别为`file-submit`、`file-submit-info`、`work-task-create`、`crm-customer-create`、`contracts-submit`、`market-customer-follow-up`。服务端同时读取管理员已发布的其他版本。另有 36 个状态均为 `DESIGN` 的财务、合同、会计、会议、客户、审计和研究条目的组件设计目录，其“所需基础”和“状态”供编排选型查阅。实际可运行步骤须在 `Workflows` 中找到固定版本工作单元及兼容的输入契约。[工作流装配](../backend/src/main/java/mailuo/workbench/bootstrap/wiring/WorkflowConfiguration.java) · [组件设计目录](../backend/src/main/resources/workflow/component-catalog.json)

新增对话操作时，由领域在 Spring 暴露 `BusinessCapabilities.Module`，声明唯一标识、用途、可接收参数、引用种类、执行模式及处理函数。只读操作委托给接受当前 `Actor` 的业务用例，或沿用已核验范围的资源服务。需要引用的结果通过 `ResourceProvider` 实时重查。需要写入的操作只准备已有确认流程能办理的草稿。新增模块后，用受限员工验证无匹配、撤权后来源失效和用户确认前没有业务写入。[注册契约](../backend/src/main/java/mailuo/workbench/ai/conversation/application/BusinessCapabilities.java) · [员工只读操作](../backend/src/main/java/mailuo/workbench/bootstrap/wiring/EmployeeListCapabilitiesConfiguration.java) · [正式 HTTP 控制器](../backend/src/main/java/mailuo/workbench/bootstrap/http)
