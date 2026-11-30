# 合同初审接口开发规范

状态为接口设计。本规范的「拟新增」「扩展」标识待开发契约，文中的请求示例用于实施对照。

首个闭环从**已经锁定的签前合同版本**开始，依次创建初审任务、等待员工提交初审报告、按已发布规则生成会签计划。标准设备销售按偏离项会签，采购定制技术服务默认完整会签。首版运行方式为 `HUMAN`，员工填写报告后在受信前台确认。未来使用 Skill 也提交同一报告契约。

初审报告是会审材料。主流程继续办理时，归口人汇总并组织会议，由公司授权的其他负责人确认结论，签署权限独立核验。签署件核对和台账归档属于后续领域动作。

## 1. 代码归属与可复用接口

| 层 | 复用的 Java 和接口 | 首个闭环需要补的能力 |
| --- | --- | --- |
| 合同领域 | 复用 `ResourceAccess`、`ContentLabelPolicy` 和 `OriginalFiles` 的权限、标签与原件读取能力。现有 `ContractIntakeService` 处理签署件录入，`ContractManagement.submit/decide` 处理现有合同材料送审和按权限发布。 | 新增签前锁定版本的查询契约、初审任务、报告提交和会签计划用例。签前版本使用自己的资源类型，既有合同材料发布仍走原接口。 |
| 工作单元 | 复用 `WorkUnit<I,O>`、`WorkUnit.Contract<T>` 和 Spring `List<WorkUnit<?, ?>>` 注册方式。`ContractSubmissionUnit` 提供已有适配示例。 | 新增开启初审、等待人工报告、计算会签计划三个单元。扩展通用等待动作，承接已受理的业务结果。 |
| 组件和 SOP | 复用定义存储、固定版本、组件展开、契约校验、Spring 首步处理器与 Mongo 逻辑事务。沿用 `GET /api/v1/work-units`、`GET /api/v1/components`、`PUT /api/v1/components/{id}/versions/{version}` 和 `PUT /api/v1/sops/{id}/versions/{version}`。[现行工作流基础设施](work-units-and-sop.md#一次办理的逻辑事务) | 为初审注册输入契约，补充报告等待、节点参数和运行查询。首段两种 SOP 只需顺序组合。完整合同会签再扩充分支、并行汇合和退回路径。 |
| 岗位和待办 | 复用 `POST /api/v1/admin/positions/sops/bind`、`GET /api/v1/me/standing-tasks`、`POST /api/v1/me/standing-tasks/runs` 及有效任职校验。员工通用待办可复用 `GET /api/v1/me/tasks`。 | 域侧注册首步准入和数据范围。初审待办关联领域任务，完成入口为报告提交命令。 |
| 正式审批和会议 | 后续授权负责人确认可复用 `ResourceReviews` 的固定版本审批记录。当前 `WorkUnit.Approval` 等的是一次审批决定，恢复后只执行纯计算。 | **初审等待的是审核报告回执**，使用新的等待契约。会议、最终审批和签署接在会签之后。 |
| Skill 联合执行 | 项目 R07 已定义不可变版本、整包摘要、岗位清单、发布回退和同样本验收。R10 定义 Agent 和委托人的工具授权。 | 补合同领域的 Skill 发布、按任务固定版本和授权下载。首版人工办理路径无需 Skill 包或 Agent 调用。 |

源码入口：[WorkUnit](../backend/src/main/java/mailuo/workbench/platform/workflow/api/WorkUnit.java) · [启动注册](../backend/src/main/java/mailuo/workbench/bootstrap/wiring/WorkflowConfiguration.java) · [合同单元示例](../backend/src/main/java/mailuo/workbench/business/contracts/application/ContractSubmissionUnit.java) · [顺序执行器](../backend/src/main/java/mailuo/workbench/platform/workflow/application/SequentialWorkflows.java) · [岗位准入](../backend/src/main/java/mailuo/workbench/bootstrap/ops/StandingSops.java) · [首步白名单](../backend/src/main/java/mailuo/workbench/bootstrap/ops/SopRunInputs.java) · [接口规格 R07 / R10](backend-requirements.md)。

代码依现有 DDD 约定放置。合同内审 `api` 定义业务输入、回执和查询投影，`application` 处理用例，`domain` 维护状态与约束，`adapter.in.workflow` 把用例适配为工作单元，`release` 持有本领域的 Skill 发布规则。工作流持有运行状态，岗位目录持有绑定，`bootstrap` 负责装配。跨领域通过公开接口传递稳定引用。

## 2. 领域契约与工作单元注册

| 契约标识 | 拟定字段与业务含义 |
| --- | --- |
| `contracts.review.initial-start.v1` | `reviewRoundId`、`expectedRoundRevision`、`draftRef`。`draftRef` 包含 `draftId`、`revision`，引用已锁定的签前正文和附件。Java 从权威记录校验归属。 |
| `contracts.review.initial-task.v1` | `reviewRoundId`、`taskId`、`draftRef`。这是工作流检查点。办理人、岗位范围和可见条款由领域任务持有。 |
| `contracts.review.initial-report.v1` | `assessment` 为 `NO_FINDINGS`、`FINDINGS_RECORDED` 或 `EVIDENCE_REQUIRED`。`findings[]` 每项包含领域发行的 `code`、`clauseRef`、`evidenceRefs[]` 和 `summary`。证据引用包含材料编号、修订号和页码或条款位置。`missingEvidence[]` 记录待核资料。 |
| `contracts.review.initial-receipt.v1` | `reportId`、`reportRevision`、`taskId`、`reviewRoundId`、`draftRef`。报告内容通过受权查询取得。回执审计存确认员工、来源和服务端时间。 |
| `contracts.review.plan.v1` | `planId`、`reviewRoundId`、`draftRef`、`policyRef`、`outcome`、`requiredReviews[]`。每项包含会签职责、分派规则和条款范围引用。`outcome` 为 `COLLECT_REVIEWS`、`READY_FOR_MEETING` 或 `WAIT_FOR_EVIDENCE`。 |

首版审核人填写已发现的问题、位置和原文依据。`NO_FINDINGS` 的两个清单均为空，`FINDINGS_RECORDED` 至少有一项带证据的发现，`EVIDENCE_REQUIRED` 至少有一项待补材料，也可随附已核实的发现。Java 检查报告项组合、任务范围、证据归属和版本，再计算流程结果。初审中的风险描述和建议部门作为审核材料，会签名单以领域按已发布规则计算的结果为准。

开发人员在合同域写好类型化用例，再由 `bootstrap` 用 `@Bean WorkUnit<输入, 输出>` 注册。注册键沿用 `(unitId, version)`。

| 工作单元 | 输入 → 输出 | 适配职责 |
| --- | --- | --- |
| `contracts.review.initial.open@1` | `initial-start.v1` → `initial-task.v1` | 调用 `openInitialReview`。校验启动身份、锁定版本、内审轮次及岗位组织范围。按运行节点唯一键创建或取得初审任务，关联业务待办。 |
| `contracts.review.initial.await-report@1` | `initial-task.v1` → `initial-receipt.v1` | 使用**拟新增**的 `WorkUnit.Wait<I,O>` 动作。登记任务关联并等待合同领域的正式报告回执。若回执已存在，校验关联后直接继续。 |
| `contracts.review.initial.plan-signoffs@1` | `initial-receipt.v1` → `plan.v1` | 调用合同内审用例，按该次运行固定的规则版本写入或复用一份计划。仅生成计划，后续节点负责派会签。 |

表内缩写的类型标识均以 `contracts.review.` 为前缀。新的等待动作保留现有 `WorkUnit.Action` 与 `WorkUnit.Approval` 的行为。发布时还要注册 `contracts.review.initial-start.v1` 的 JSON 解码和岗位准入适配器。由合同领域提供「此岗位可发起哪类事项、能操作哪个部门及对象」的检查，`SopRunInputs`、`StandingSops` 和 `SopController` 调用已注册的适配器。既有首步类型继续走现有规则。

持久化执行补充服务端节点上下文，包含 `runId`、节点实例、固定 SOP 版本、岗位组织及本节点的已验证参数。`Wait<I,O>` 接收类型 `I`，返回已存在的合法回执 `O` 或等待描述 `{taskId,expectedOutputType}`。执行器持久化等待描述，从领域查询或接收权威完成事实后校验 `O` 并恢复。这个恢复接口仅供 Java 内部调用。

新增工作单元的实现约定是由领域命令执行状态变更，工作单元传递受信上下文及具体输入。契约业务含义变更时增发契约和工作单元版本。执行器在编排中传引用和结构化结果，正文、报告和附件按业务权限单独读取。

## 3. 管理员组装组件与 SOP

现有组件发布接口和报文形状可以继承。以下定义引用的工作单元及等待校验属于待开发能力。管理员将这个组件发布为 `contracts-initial-review@1`。

```json
{
  "name": "完成合同初审",
  "inputType": "contracts.review.initial-start.v1",
  "outputType": "contracts.review.initial-receipt.v1",
  "steps": [
    {"kind": "UNIT", "unitId": "contracts.review.initial.open", "version": 1},
    {"kind": "UNIT", "unitId": "contracts.review.initial.await-report", "version": 1}
  ]
}
```

建议在含等待的 SOP 定义中增加稳定的 `nodeId` 和类型化 `parameters`，组件内部的步骤实例标识由父节点和固定组件步骤位置确定。旧定义仍接受已有的有序 `steps`。下面仅展示采购和销售共用的首段结构。

```json
{
  "name": "标准设备销售合同初审",
  "steps": [
    {"nodeId": "initialReview", "kind": "COMPONENT", "unitId": "contracts-initial-review", "version": 1},
    {
      "nodeId": "planReviews",
      "kind": "UNIT",
      "unitId": "contracts.review.initial.plan-signoffs",
      "version": 1,
      "parameters": {"policyId": "equipment-sale-by-deviation", "policyVersion": 1}
    }
  ]
}
```

采购定制技术服务发布另一份 SOP，首步引用同一组件，计划节点引用 `custom-technical-purchase-full@1`。规则由业务授权人发布，管理员选择与业务类型兼容的规则版本。标准销售仅把已核对的偏离项映射到相应部门。采购完整会签的职责包含采购、需求、技术、财务和法务。报告有关键依据待补时输出 `WAIT_FOR_EVIDENCE`。发布校验检查参数、节点、已发布版本和类型连接；系统在运行中校验该规则与业务事项匹配。后续 SOP 可把三个计划结果分别接到并行会签、会议准备或补材料。

岗位绑定复用现有请求形状。市场部岗位绑定标准设备销售 SOP，采购归口岗位绑定采购定制技术服务 SOP。多个岗位可以引用同一版本。以下是市场岗位的示例。

```json
{"positionId": "pos-market-account-manager", "sopId": "equipment-sale-initial-review", "version": 1}
```

岗位授权用于发起流程。初审任务由领域规则分配给具备资格的承办岗位及员工。办理人每次读取或提交时都检查当前任职、对象范围和内容标签。岗位更换或人员离职时，已发起的运行保留原 SOP 版本，经授权交接待办后由新办理人继续。待办转派须经内审用例核验承办资格，再更新通用待办。

拟新增动作由合同内审模块声明，沿用 Java 权限目录的自动收集机制。

| 动作 | 对象与附加条件 |
| --- | --- |
| `contracts.review.initial.start` | 发起人的绑定岗位及其业务范围内的内审轮次，检查适用 SOP 和规则版本。 |
| `contracts.review.initial.read` | 受派员工和明确授权的归口人、会签人或负责人，按办理需要读取任务和报告。各材料及报告项另查内容标签。 |
| `contracts.review.initial.submit` | 当前有效的初审任务承办人以本人会话提交，任务尚未关闭，版本及证据符合范围。 |
| `contracts.review.initial.transfer` | 获授权的归口人或任务管理者，在任务范围内将未办结任务交给具备资格的员工。 |
| `contracts.review.skills.publish` | 合同域授权发布人，按所管理的岗位发布或回退 Skill。 |

## 4. 人工报告和持久化恢复

1. **发起。** 员工走岗位 SOP 入口，传入首步契约并带 `Idempotency-Key`。Java 校验岗位绑定、锁定材料、内审轮次和规则的适用范围，写入 `runId`、已发布的 SOP 版本和启动主体。相同轮次只允许一个活动初审，重复创建同一等待节点返回原任务。
2. **登记等待。** `open` 单元创建领域初审任务。`await-report` 保存 `runId`、等待节点标识、`taskId`、期望回执类型及锁定材料引用。运行进入 `WAITING`；员工可以退出客户端，工作站重启后仍能从持久化记录恢复。通用待办只展示办理入口。
3. **人工提交。** 员工从初审任务详情取明确版本和可见材料，核对后调用报告端点。领域校验当前承办人、任务修订号、锁定版本、规则和证据范围。报告、任务完成事实和幂等回执在领域的同一原子写入中生效。
4. **恢复。** 工作流从持久化的完成事实取得受理回执，比对等待节点、任务和合同版本，再以条件更新将 `WAITING` 转为 `RUNNING`。补偿扫描处理报告先于等待登记、重启和通知丢失。重复通知只能取得同一恢复结果。等待继续以领域已受理的回执为依据。
5. **后续步骤。** 计划节点以运行节点的稳定操作键写入结果。若运行已推进但响应丢失，原键重试取得同一计划。节点执行恢复使用领域许可的既定动作和受理凭据；后续需要人工授权的会签、审批或签署由相应员工会话确认。

持久化运行状态为 `RUNNING`、`WAITING`、`COMPLETED`、`FAILED`、`CANCELLED`。领取运行中的节点时记录可过期的执行租约，重启或租约过期后按同一节点操作键重新领取。失败保存已完成节点、失败位置和重试属性。领域初审任务只需 `OPEN`、`SUBMITTED`、`SUPERSEDED`。锁定版本被新版取代时，旧任务保留历史，未结束的运行根据领域终止事实转为 `CANCELLED`，新版由新轮次承接。运行完成表示本段会签计划已生成。

### HTTP 接口及响应

路径均以 `/api/v1` 为前缀。表中子路径为本规范拟定契约。

| 请求 | 状态 | 请求和返回 |
| --- | --- | --- |
| `POST /me/standing-tasks/runs?positionId={id}&sopId={id}&version={n}` | **扩展** | JSON 为 `initial-start.v1`，头部 `Idempotency-Key`。持久化定义接受后返回 `202` 和 `{runId,status}`；重放返回同一运行标识。旧定义的响应维持既有行为。 |
| `GET /workflow-runs/{runId}` | **拟新增** | 返回 `{runId,sopId,sopVersion,status,currentNodeId,taskRef?,resultRef?}`。办理人只见自身获准的数据和节点，返回结果以引用为主。 |
| `GET /contracts/review/initial-tasks/{taskId}` | **拟新增** | 返回任务版本、合同锁定版、当前状态和受权材料引用。材料读取沿用合同动作、部门范围和内容标签检查。 |
| `GET /contracts/review/initial-tasks/{taskId}/materials/{materialId}` | **拟新增** | 返回锁定材料版本及可见条款，含引用定位。完整文件可见时返回受权下载路径。 |
| `GET /contracts/review/initial-tasks/{taskId}/materials/{materialId}/content` | **拟新增** | 每次检查完整文件所需权限与全部内容标签。返回锁定版原件，带内容摘要。 |
| `POST /contracts/review/initial-tasks/{taskId}/report` | **拟新增** | 员工会话、`Idempotency-Key` 及下方确认报文，成功返回 `200` 和 `initial-receipt.v1`。SOP 恢复可异步观察。 |
| `POST /contracts/review/initial-tasks/{taskId}/transfer` | **拟新增** | 授权归口人提交 `{expectedTaskRevision,newAssigneeId,reason}` 和幂等键。验明对方仍具备承办资格后返回新任务修订号。 |
| `GET /contracts/review/initial-reports/{reportId}` | **拟新增** | 按任务及标签权限返回已提交报告的受权投影，供后续会签和归口人查看。 |

岗位发起报文示例。

```json
{
  "reviewRoundId": "round-example",
  "expectedRoundRevision": 1,
  "draftRef": {"draftId": "draft-example", "revision": 3}
}
```

提交请求示例。`author`、`source`、`orgId` 和运行关联从服务端上下文取得。

```json
{
  "expectedTaskRevision": 1,
  "draftRef": {"draftId": "draft-example", "revision": 3},
  "confirmed": true,
  "report": {
    "assessment": "FINDINGS_RECORDED",
    "findings": [{
      "code": "PAYMENT_TERM_DEVIATION",
      "clauseRef": "payment-2",
      "evidenceRefs": [{"materialId": "main-example", "revision": 3, "locator": "第 4 页"}],
      "summary": "付款条件与标准模板有偏离"
    }],
    "missingEvidence": []
  }
}
```

沿用项目 R04 提交约定。先校验当前会话及回执可见性，再处理幂等重放。相同键和相同确认报文返回原回执，异文返回 `409 IDEMPOTENCY_CONFLICT`。新写入的任务或材料版本已过期时返回 `409 VERSION_CONFLICT`。字段及证据不合格返回 `400 INVALID_INPUT`；未登录返回 `401`，动作未获授权返回 `403`，指定对象超出可见范围时返回 `404`。任务领取、交接、等待恢复和计划生成都写关联编号及版本，操作日志留标识和结果。

## 5. Skill 的发布、绑定和任务下发

Skill 资产、兼容契约和生效版本由合同内审域的 `release` 持有。一个任务节点声明可用的 `skillId` 及输入输出契约，岗位适用关系由授权发布配置给出。通用流程执行器传递任务和节点引用。技能包中包含 `SKILL.md`、脱敏参考资料和清单，正文资料另经领域接口提供。

| 拟新增接口 | 契约 |
| --- | --- |
| `PUT /contracts/review/skills/{skillId}/versions/{version}` | 合同域发布人上传包含清单及包的 multipart 请求。清单声明输入 `initial-task.v1`、输出 `initial-report.v1`、候选工具白名单和验收批次。Java 计算整包 SHA-256，登记通过验收的不可变版本，同版本异文返回冲突。 |
| `PUT /contracts/review/skills/{skillId}/positions/{positionId}` | 合同域发布人传 `{activeVersion,expectedBindingRevision,reason}` 切换岗位上的生效版本。运行时匹配节点声明及契约。回退将指针指向仍可用、已验收的版本。 |
| `GET /contracts/review/initial-tasks/{taskId}/skill` | 已授权的承办人或受权的企业 Agent 读取本任务固定的 `{skillId,version,sha256,inputContract,outputContract,tools,contentPath}`。纯人工任务可返回 `{mode:"HUMAN",skill:null}`。 |
| `GET /contracts/review/initial-tasks/{taskId}/skill/versions/{version}/content` | 仅在当前权限和任务固定版本都匹配时返回 `application/zip`，响应带 `X-Content-SHA256`。客户端下载完成并验证摘要后原子切换缓存，企业 Agent 读取同一版本。 |

启用辅助执行的任务创建时，根据 SOP 节点、承办岗位及兼容契约解析并固定 Skill 版本与摘要。发布和回退影响后续创建的任务。续办或交接保留固定版本并重新核验当前执行资格；包未取齐时人工入口仍可办理。运行记录区分任务固定的包与实际使用的包，人工来源记 `HUMAN`。

Agent 联合执行时，只通过类型化合同工具读取任务可见材料并生成候选 `ReviewReport`。Java 取任务边界、委托人当前权限和 Agent 自身授权的交集。受信前台以员工会话提交确认后的报告，记录候选来源及实际使用的 Skill 版本。正式审批、签署和归档各有独立授权入口。现阶段仅定义这些接口边界。

## 6. 实施顺序和验收用例

1. 实现领域任务、报告、回执和会签计划契约，补齐签前锁定版查询。
2. 注册三个单元，接收管理员发布的组件和两条 SOP 定义，复用现有岗位绑定接口。
3. 实现持久化等待及恢复，在人工路径上验证业务和运行状态的一致性。
4. 按同一契约实现 Skill 发布、岗位生效指针和按任务下载。在隔离环境用演示包验收分发、摘要和版本固定。正式岗位生效版本按 R07、R08 的双端验收结果发布。

| 用例 | 验收条件 |
| --- | --- |
| 两条 SOP 复用一个组件 | 销售和采购都引用 `contracts-initial-review@1`。销售无偏离时计划可进入会议，有付款偏离时计划包含财务；采购计划包含完整会签职责；证据不足时计划返回补材料。 |
| 人工提交后继续 | 运行先在 `WAITING`。员工提交报告后生成一份会签计划。关闭客户端、重启工作站、先提交后登记等待、重复通知及重试均可恢复到相同结果。 |
| 版本和权限隔离 | 用新版报告提交旧任务、跨部门读取、撤权后重放、用通用待办完成动作模拟报告提交，都无法推进该运行。 |
| 发布校验 | 拒绝未发布版本、输入输出不匹配、非法领域参数和缺少首步准入注册的定义。发布新 SOP 后，已运行实例继续用已固定版本。 |
| Skill 固定与回退 | 模拟包下载中断、摘要错误、岗位发布冲突及版本回退；原任务仍按固定版本请求，人工办理可用。 |

这些用例是后续实施的验收条件。本规范源于对当前代码及接口的只读核对。
