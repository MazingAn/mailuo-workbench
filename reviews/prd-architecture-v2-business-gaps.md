# 脉络工作台 v2 提案与实际交付对照

2026 年 11 月 29 日，按桌面上的《全景产品需求文档 v2.0》和《Agentic 架构重构与技术方案 v2.0》逐项核对。现有工作台已经能把客户访谈、合同履约、项目执行和发票登记串起来。18:03 发布补上了财务经办登记实收实付、分次核销和反查回执。会议、技术方案会审、物流和售后仍缺独立业务环节。[本次正式版本与核销验收](../acceptance/财务核销/2026-11-29/报告.md)

## 为什么这几次升级看起来一样

对发布目录的 EXE、JAR 重新计算了 SHA-256。11 月 29 日下午以下四版使用完全相同的桌面程序，SHA-256 均为 `9D25DFF37A5F4E1B8F89EF2C968F151F693B245FC8820B91481799E86C401894`。工作站 JAR 每次都有变化。前三版和最后一版之间，用户能感知的是对话如何认人、追问和查业务，页面布局和导航没有随这四次发布更新。[发布与逐轮实测](../acceptance/工作通讯录/2026-11-29/当前登录人/验收记录.md)

| 北京时间 | 发布名（共同前缀 20261129-） | JAR SHA-256 前 16 位 |
| --- | --- | --- |
| 14:04 | dsh-object-inputs | A1906861EA7DA133 |
| 14:28 | dsh-capability-context | 9A46F1F94F5FD153 |
| 15:28 | dsh-object-clarification | E8B2060E94846C58 |
| 15:37 | dsh-read-context | 2A58C67E6BB60F19 |

早一版 `dsh-session-plugins` 的 EXE 指纹为 `4E8F916382DBB823…`，可见变更包括有歧义时出现待答卡。15:37 发布版正式公司模型已重验空会话询问“他负责哪个项目”会要求提供员工姓名或编号；同版 7/7 来自真实 Tauri、隔离业务资料和本机模型。正式公司模型更换人员后继续追问的整组复测仍待完成。[待答卡与正式客户端记录](../acceptance/工作通讯录/2026-11-29/查人续问/验收记录.md) · [当前版本验收](../acceptance/工作通讯录/2026-11-29/当前登录人/验收记录.md)

## 12 个履约阶段

“已落地”指有可操作的业务入口和对应验证。“部分”列出能办理的部分及缺口。“未找到”限定在本仓核对到的领域、接口和客户端入口。“未验收”标出仍缺相应环境或全流程证据的项目。隔离库中办理成功和正式公司数据上的实测分别标注。

| PRD 阶段 | 判断 | 员工现在能做什么，还缺什么 |
| --- | --- | --- |
| 1 商机拓客 | 部分 | CRM 可建客户、分派负责人或协办、记录访谈、生成后续待办。未找到带预计金额、赢单概率及阶段转化的独立商机管线。[客户与市场能力](../docs/business-capabilities.md) |
| 2 智能会议与需求分析 | 部分 | 对话可语音输入，项目模板可登记需求阶段。未找到会前查日历排期、按会议连续转写、决议经主持人确认后派发的业务入口；“会后一分钟”未验收。[语音与项目实测](../acceptance/product-report/2026-11-28/report.md) |
| 3 方案生成与拆解 | 岗位版已发布；父子来源为新候选 | 架构师在项目内维护带版本的技术文档，用业务样例运行状态流转，把通过的参与方和事件生成交付项。程序员从已确认任务带入原文，按领域及接口设计生成前端、后端、接口测试交付项。预算、技能和工时估算仍待建设。[项目设计实现](../frontend/src/ui/projects/ProjectDesignWork.vue) |
| 4 方案评审与技术落地 | 部分 | 设计任务保留创建时的文档版本和原文，可走独立检查、退回、补证和复验。专家逐条批注、多方会审仍待建设。[研发设计与检查用例](../backend/src/main/java/mailuo/workbench/business/projects/application/ProjectDesignWork.java) |
| 5 合同会签与签署 | 部分 | 可上传原件、核对、冻结材料送审、批准或退回，按权限查看已发布摘录，可记录签订日。未找到多方会签、客户在线签署、签章校验与签署回执。[合同接口及状态](../docs/contract-api.md) |
| 6 内部审核与流程控制 | 部分 | 已有岗位绑定的版本化 SOP、审批收件箱及合同材料审核。报销、采购申请或方案的历史基线自动审查未找到。组件目录中的 DESIGN 条目仅供设计选型。[审批与运行目录](../docs/business-capabilities.md) |
| 7 任务分解与指导 | 设计任务已发布；父子来源为新候选 | 确认后的交付项进入被分派人的待办，包含设计依据、实施步骤和可核查结果。经办人提交证据，具备项目检查权限的另一人核查。跨任务排期、依赖图和工时尚未覆盖。[项目任务与待办](../backend/src/main/java/mailuo/workbench/platform/task/api/ProjectWorkItems.java) |
| 8 测试验收 | 部分 | 合同实际验收日期经确认可重算款项到期日，验收原件可归档并逐字节读回。未找到需求驱动的测试矩阵、在线逐项执行、电子签名和验收报告生成。[履约与归档验收](../acceptance/product-report/2026-11-27/test-report.md) |
| 9 产品交货与发货 | 部分 | 合同交付节点可记录计划、实际日期、依据及跟进提醒。出库单、设备序列号、运单、客户签收后触发财务节点的全程未找到。[合同履约用例](../backend/src/main/java/mailuo/workbench/business/contracts/application/ContractFollowUps.java) |
| 10 发票与资金核销 | 普通票核销、冲正、退款和银行流水导入均已正式发布 | 狄婵在正式客户端仅能为综合事务部预览导入，三笔的收支合计与原表一致。确认入账、匹配发票、核销与重启后防重已在测试账套办完。签收自动触发财务待办仍待开发。[版本与核销验收截图](../acceptance/财务核销/2026-11-29/报告.md) |
| 11 售后服务与巡检 | 未找到专用闭环 | 运维模板可写服务记录，合同可跟进质保日期。未找到客户报障入口、工单派发、限时响应、巡检计划或续约确认。模板中的“维修”文字无法证明实际派单。[项目模板](../backend/src/main/java/mailuo/workbench/business/projects/domain/ProjectPhaseGuidance.java) |
| 12 项目复盘归档 | 已落地 | 项目知识库可存原件并回查，复盘可保存、引用材料、发布和按权限重开。五阶段产品用例覆盖发布复盘；真实桌面归档可取回同哈希原件。贯穿上述全部 12 阶段的正式项目仍未验收。[五阶段验证与原件核对](../acceptance/product-report/2026-11-27/test-report.md) |

**财务口径。** 例如合同约定应收 100 万元，登记并确认 60 万元发票，银行实际到账 40 万元，三项分别是合同约定、票据和资金事实。到账中的 30 万元分配给某笔应收后，该笔应收的已核销额才是 30 万元，余下 10 万元仍待分配。验收应分别回查凭据、资金记录、核销分摊与余额，重试同一笔核销时余额只能改变一次。[发票校验、操作与范围](../backend/src/main/java/mailuo/workbench/business/invoices/application/Invoices.java) · [合同实际节点](../backend/src/main/java/mailuo/workbench/business/contracts/application/ContractFollowUps.java)

## 五条业务线的写入边界

下表按产生业务事实的 Java 用例核对。此前原生验收、正式只读核对和本轮使用临时账套的源码验证分别注明。工作台入口的可见性与服务器实际允许写入的范围分别查证。

| 业务和执行者 | 权威记录与跨领域调用 | 防重、回执及验收到达的位置 |
| --- | --- | --- |
| 客户访谈和市场跟进 | 普通访谈按客户所属部门、类型和维护职责核验。市场人员从“我的客户”办理时须当前仍有市场任职且获分派，可附当前有权查看的本人待办。Mongo 的 `market_follow_ups` 保存记录。确认联办时，Java 以 `crm_interview_actions` 锁定计划与签名，调用 CRM 写联系人、任务域写待办，再落访谈和联办回执。[访谈登记](../backend/src/main/java/mailuo/workbench/business/workforce/application/CustomerFollowUpHistory.java) · [联办步骤](../backend/src/main/java/mailuo/workbench/bootstrap/ops/CustomerInterviewActions.java) | 同一经办人及请求号、同文重试返回原记录，异文冲突。跨资源中断可能已留下联系人或待办，恢复时逐项重新鉴权、复用已办编号。隔离原生测试覆盖重复确认、重启回查，真实 Mongo 专项覆盖中断与撤权。正式客户本轮没有写入。[原生联办](../acceptance/product-report/2026-11-28/agent-usability/saved-actions/report.md) · [中断恢复用例](../backend/src/test/java/mailuo/workbench/business/workforce/InterviewActionMongoTests.java) |
| 合同签订、交付和回款节点 | 合同生命周期按合同修订号更新；节点的计划、实际日期、依据和经办人单独保存在 `contract_follow_up_actuals`。履约计划由合同资料和节点事实计算，提醒可成为员工待办。具备合同全节点范围者可调计划；受限财务经办只能登记本人所办款项节点的实际日。合同回款节点的实际日期须有经办依据，银行核销另走财务用例。[合同生命周期](../backend/src/main/java/mailuo/workbench/business/contracts/application/ContractFulfillment.java) · [节点办理](../backend/src/main/java/mailuo/workbench/business/contracts/application/ContractFollowUps.java) | 既有隔离原生例中，确认 11 月 10 日验收，65% 款到期日重算为 11 月 25 日。另填写 11 月 26 日和财务回单并确认后，才出现实际收付日。本轮修复节点更新重复追加履历以及同版本不同更改互相覆盖，计划与实际共用节点版本，同请求号核对经办人和原内容后回读当前获授权计划。旧客户端发不同内容时缺少当初打开页面的版本，延迟表单仍可能被当作主动更正。[原生履约](../acceptance/product-report/2026-11-27/fulfillment/verification.md) · [节点真库 10 项结果](../acceptance/合同管理/2026-11-29/履约节点并发/合同节点真库结果.txt) |
| 研发设计、指派和独立检查 | `business.projects` 将每份设计修订写入 `project_design_revisions`；按已保存的交付项规则解析，经人确认后在 `platform.task` 的 `work_tasks` 写一条真实待办。可编辑人员为登记的项目负责人、阶段负责人或具备相应项目管理范围者。经办人交证据，另一位获准的项目负责人或管理者通过或退回。[项目办理及鉴权](../backend/src/main/java/mailuo/workbench/business/projects/application/ProjectDesignWork.java) · [待办快照](../backend/src/main/java/mailuo/workbench/platform/task/adapter/out/mongo/MongoWorkTasks.java) | 同项目同一来源首次确认后保留指派、来源和办理历史；重复相同确认只留一项，不同内容拒绝。旧包真实双人演练覆盖退回、补证、独立通过。父子编号和跨版本追溯为本轮新增的隔离验证，详见下节。开放研发任务的离职转交、专家会审与跨任务排期仍缺。[原生双人验收](../acceptance/项目协作/2026-11-29/设计任务/验收记录.md) |
| 实际资金、发票与核销 | `business.invoices` 按 `finance.reconcile` 和部门范围裁决。导入预览写 `finance_statement_imports`，确认后写 `finance_cash_flows`。每次正式核销或冲正向 `invoices` 集合写一条关联流水与发票的分摊凭证，含两侧余额位置；同一凭证可从票、款两侧回查。发票可关联客户、合同、项目。[资金用例](../backend/src/main/java/mailuo/workbench/business/invoices/application/CashReconciliation.java) · [账本及唯一索引](../backend/src/main/java/mailuo/workbench/business/invoices/adapter/out/mongo/MongoFinanceLedger.java) | 请求号、流水参考号、双侧余额游标和原单冲正唯一约束防止重复记账。隔离原生验过导入、部分核销、退款、冲正与重启。既有正式预览保留一笔未启动批次，前后实际流水、发票和核销摘要一致。签收触发财务待办、按核销自动回写合同实际日仍缺。[账套逐笔验收](../acceptance/财务核销/2026-11-29/报告.md) · [正式预览账本核对](../acceptance/财务核销/2026-11-29/银行流水导入/正式发布/账本核对.json) |
| 岗位工作台、职责与权限 | 岗位卡按目标岗位的目录管理范围保存、版本冲突拒绝；员工读取时结合当前任职逐卡裁决。CRM 岗位职责另存 Mongo `crm_position_capabilities`；通用角色和人员授权存 PostgreSQL。修改职责及通用授权需 `permissions.manage`。岗位上出现组件不会自动赋予底层写权限。[岗位配置](../backend/src/main/java/mailuo/workbench/bootstrap/ops/PositionWorkbenches.java) · [CRM 职责](../backend/src/main/java/mailuo/workbench/business/workforce/application/CommercialWorkforce.java) · [通用授权存储](../backend/src/main/java/mailuo/workbench/platform/identity/adapter/out/sql/SqlAccessStore.java) | 既有隔离原生七项覆盖管理员配置、员工岗位入口、市场跟进写入回查、跨部门和撤岗边界；正式三岗位测试核对入口与已有权限。本轮独立 PG 复现旧版两次相同表单新增两条授权，随后验证新版本 4 项授权专项与 4 项既有权限回归。相同有效授权复用原编号，每个管理员有自己的请求回执；若旧请求所关联的授权已经撤销，携带原请求号重试返回 409。无请求号的旧客户端仍允许撤回后主动重授，无法区分延迟到达的旧表单。历史重复记录保留。[授权真库复现与回归](../acceptance/岗位工作台/2026-11-29/授权请求幂等/后端验收.md)[隔离岗位结果](../acceptance/岗位工作台/2026-11-29/原生结果.json) · [正式三岗位](../acceptance/岗位工作台/2026-11-29/正式发布/执行-2026-11-29T15-34-06-251Z/结果.json) |

### 研发父子任务与设计版本

23:28 发布的岗位版桌面与既有双人演练的 EXE、JAR 哈希分别相同，前缀为 58e61358 和 1ef8767a。正式三岗位记录只核对登录、入口与当前权限；研发双人业务写入在隔离工作站完成。[岗位正式发布](../acceptance/岗位工作台/2026-11-29/正式发布/报告.md) · [双人演练包指纹](../acceptance/项目协作/2026-11-29/设计任务/原生验收结果.json)

在临时数据库上先运行旧 JAR `1ef8767a`。V1 确认父任务，V2 子项完整引用其来源。Mongo 中子任务只含自己的版本、标题、来源键和原文，按父编号无法检索。升级同一测试库后，V2 记录仍按原样展示；相同标题或相似正文不会自动变成历史亲子关系。[基线复现及跨版读回](../acceptance/项目协作/2026-11-29/设计任务/任务来源/隔离版本升级与任务来源.json)

候选源码在人工确认时同时保存子项、父任务编号和父任务创建时的设计版本。父编号可随确认结构传入，也可来自已保存交付项的独立“父任务编号”行。若同时提供，须相符。旧客户端只提交引文且不指明父编号时，继续按独立工作包办理。Java 从本项目已确认的父任务取不可变快照，逐行核对“需求依据”中的原文，独立确定父版本。子项仍保留自己的来源版本、原文和办理历史，从一个项目的已确认任务即可按父编号反查。前端的三类开发工作包使用确定性规则，生成、写入文稿、保存设计均不会创建待办，人工逐项确认才入库。[父项校验](../backend/src/main/java/mailuo/workbench/business/projects/application/ProjectDesignWork.java) · [工作包规则](../backend/src/main/java/mailuo/workbench/business/projects/domain/DesignWorkPackages.java)

隔离 Java、PostgreSQL 和 MongoDB 实测 V1 父任务关联两个 V3 子任务，重启后可双向查编号并分别读回 V1/V3。两个相同确认并发仅建一条；同来源改关系重放返回 409。相同原文的另一项目父项、自引用、编号与来源冲突和错引原文均被拒，只读人员确认返回 403。旧 V2 任务保留原来源。此处验证的是项目范围内的直接父子关系，尚未覆盖跨项目依赖、工期推演或历史关系批量补录。[实际状态码与 Mongo 读回](../acceptance/项目协作/2026-11-29/设计任务/任务来源/隔离版本升级与任务来源.json)

同一组合 JAR `0511fa32` 与桌面 EXE `58d44ef5` 的真实 Tauri 演练中，先以隔离接口准备已确认的 V1 任务，再将项目当前正文修订为不含旧段落的 V2。工程师在界面从该任务带入原始快照，保存 V3 后逐项确认前端、后端和接口测试三个子任务。打开接口测试可直接查看父任务和 V1 原文。父任务列出三项作业，点击其中的前端任务可回到该子任务。三项都在办理中。[原生回读与指纹](../acceptance/项目协作/2026-11-29/设计任务/任务来源/原生来源回查.json) · [子任务查看父设计](<../acceptance/项目协作/2026-11-29/设计任务/任务来源/02 已修订项目的父设计原文.png>) · [父任务下的三项作业](<../acceptance/项目协作/2026-11-29/设计任务/任务来源/03 父任务下的三项已确认作业.png>)

### 管理授权的确认回执

在同一隔离版本中，界面为一次授予保留请求号。第一次已在 Java 与 PostgreSQL 落库，测试夹具丢弃成功响应，弹窗仍保留输入。再次确认返回同一授权编号，独立读取员工授权列表只有一条。撤回后重放原号得到 409，列表为空。管理员重新打开分配弹窗主动授予，获得新的请求号与授权编号，列表仍为一条。以上使用合成管理员和员工。[原生授权四项检查与界面截图](../acceptance/岗位工作台/2026-11-29/授权回执/原生授权回执.json)

### 合同节点的陈旧表单与主动更正

同一隔离版本使用两名合同经办人。第一人在履约抽屉打开版本 0 的计划表单。第二人先确认 11 月 20 日后，第一人提交旧表单得到 409，Mongo 的日期和完整履历均保持第二人写入的值。合同对话的实际日期表单登记 11 月 21 日时，测试夹具在 Java 成功落库后切断回包。表单保留输入；同号重试返回 200，节点履历仍为两条。经办人再从合同详情主动更正为 11 月 22 日，以新请求号提交版本 2。Java 与 Mongo 均读回版本 3、三条办理记录，界面显示预计 12 月 7 日，实际收付日仍空。此次三个原生入口均传递节点版本和请求号。旧客户端仍可省略这两项。[双人实测、请求号和截图](../acceptance/合同管理/2026-11-29/履约节点并发/原生双人结果.json)

## 三类岗位助手

| 角色 | 状态及边界 |
| --- | --- |
| 总经理助理 | **部分基础，岗位助手未找到。** 已可查授权合同、项目及任务完成量月报。缺合并销售管线、合同和资金实绩的经营报表，亦缺风险主动推送和战略指令的跨部门任务树。[月报入口](../backend/src/main/java/mailuo/workbench/bootstrap/http/MonthlyReportController.java) · [现有经营查询](../docs/business-capabilities.md) |
| 办公室主任 | **部分基础，岗位助手未找到。** 可复用语音、通用审批、合同提醒和个人待办。尚无整场会议议程、决议、责任人确认、督办闭环或办公室主任岗位实机验收。[实际可办理事项](../docs/business-capabilities.md) |
| 业务辅助 | **部分，已有可用场景。** 客户访谈、联系人、关联待办和项目备注在隔离数据的原生客户端确认后可重开回查，项目阶段有指导。自动生成完整技术方案、测试用例等专项能力未验收。[四项真实回执](../acceptance/product-report/2026-11-28/agent-usability/saved-actions/report.md) |

## 四个架构阶段

| 提案 | 当前实现 | 建议及验收条件 |
| --- | --- | --- |
| 1 意图拆解与子项隔离 | **部分。** 桌面 DSH 已用公司模型与可调用能力目录规划，Java 按项核验、发布和记录失败。源码中已有逐项异常处理。任意依赖 DAG、断网后离线完成授权业务尚未验收。[桌面 DSH](desktop-agent-dsh-20261129.md) · [分项结果发布](../backend/src/main/java/mailuo/workbench/ai/conversation/application/WorkPublication.java) | 采用部分成功。保留桌面 DSH 的会话和工具编排、Java 的企业事实与鉴权。用同一轮“查已知金额＋缺对象的办理＋模型额度不足”分别核对已知事实、补问与恢复资格。缺必填项可补录，额度不足应报告失败原因。 |
| 2 流式协议与补全卡 | **部分。** 现有 Vue/Tauri 用 Channel 接收状态、增量、重置与结束；部分待答卡及待确认业务卡已接入。提案四类 SSE 事件和统一字段补全卡未整体验收。[客户端流通道](../frontend/src/api/reply-stream.ts) · [已发布桌面卡片](desktop-agent-dsh-20261129.md) | 采用分项事实、缺项、确认和回执表达。SSE 只从服务端向客户端推送；确认、补参与取消可通过独立请求上行。先复用现有桌面通道，重开或双击时核对同一业务回执。[WHATWG 的 SSE 定义](https://html.spec.whatwg.org/multipage/server-sent-events.html#server-sent-events) |
| 3 结构化台账与文档检索 | **部分。** 已有按权限查询的领域接口、资料标题/文件名/摘要/标签检索及原件读取；未找到提案所述通用查询生成器或 BM25＋向量的受权混合检索。[领域与检索契约](../docs/business-capabilities.md) | 保留金额、到期和余额的确定性领域查询。长文档先用实际检索题比较段落命中、原件页码和撤权后可见性，再决定索引与数据库。部门谓词还需结合对象、动作、内容标签、资料版本和人员当前授权。 |
| 4 MongoDB / PostgreSQL 跨库对账 | **未找到通用对账作业。** 现有 SOP 能按原请求恢复，保留已成功步骤；这覆盖部分重试情形。业务写入与审计间的自动差异发现和补偿未验收。[事务恢复实现](../backend/src/main/java/mailuo/workbench/platform/workflow/application/WorkflowTransactions.java) · [实际恢复边界](../docs/work-units-and-sop.md) | 先选一种已授权的跨库动作，明确权威记录、关联键、重复重放和谁能处理差异。模拟业务已落库、审计未写及重复投递，核对补齐审计后只存在一笔业务。 |

**权限和发布仍沿用原决定。** 岗位名称本身不授予财务全库读取。合同原件受限暂存，有权人员核对摘录或脱敏稿及接收范围，Java 核验获准版本。财务摘录、技术摘录、原件分别授权；发票读取、维护和确认还按各自操作及数据范围裁决。新资金业务须明确资金登记与核销权限，检索、模型上下文、导出和回执恢复均按当前授权执行。[已确认的合同发布边界](architecture-design-review-1.md#11-月-18-日确认的合同处理与发布边界) · [合同权限与视图](../docs/contract-api.md) · [发票用例](../backend/src/main/java/mailuo/workbench/business/invoices/application/Invoices.java)

**已验证的财务闭环。** 财务经办可分次核销普通票并回查原流水。已发布的冲正及退款功能在隔离账套验证了错配整笔冲正、重挂正确票、客户退款对销售红字票、供应商退款对采购红字票。旧版本生成的核销记录升级后仍可冲正，原回执完整保留。[逐项结果及原生界面截图](../acceptance/财务核销/2026-11-29/报告.md)
