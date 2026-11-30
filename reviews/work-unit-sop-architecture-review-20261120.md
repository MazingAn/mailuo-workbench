# 工作单元与 SOP 组装架构审核

2026-11-20 · Java 后端当前工作树，含尚未提交的工作流源码。Git 基线为 `4207379725fb`。本次审核针对单工作站部署。

**审核后的实施更新。** 普通步骤的逻辑事务已接入 MongoDB，业务首步处理器已接入 Spring 自动扫描。审批后的纯计算约束确认为架构规则。下文保留审核时观察到的实现与升级演练；现行调用和重试行为见[工作单元与 SOP](../docs/work-units-and-sop.md#一次办理的逻辑事务)。

**建议保留现有架构。** 对“顺序办完并返回结果”和“人工审核一次，通过后整理交接材料”，这套实现有明确的版本约束、失败边界和真实服务验证。对“等几天收报告、恢复后再建任务或对外发布”，还缺运行记录和可安全重试的写入机制。当前最值得先修的是旧流程的升级兼容和新业务首步的接入方式。

## 一次办理怎样落地

| 对象 | 谁来做 | 项目里的例子 |
| --- | --- | --- |
| 工作单元 | 开发者写 Java。声明“收什么、做什么、交出什么”，实际业务由所属领域服务办理。 | `file.submit` 收文件流，调用文件服务保存原件和回执。`file.information` 收回执，生成扩展名和校验清单行。 |
| 可复用组件 | 配置员选择一个或多个已登记单元或已发布组件，声明首尾契约并发布版本。Mongo 保存有序引用。 | 可以把上述两步打包为“文件提交并核验”v1。多个 SOP 都可以引用这一版。 |
| SOP | 有 SOP 发布权的人按顺序选单元或组件，并把每一步锁到具体版本。管理员可把该 SOP 版本绑定到岗位。 | 预置 `file-submit-info` v1 直接引用两个单元。下面的示例把同样的两步包进组件再引用。 |
| 一次运行 | Java 从会话确定员工，查 SOP 版本，展开组件，校验整条链，再把每步结果交给下一步。业务域校验这名员工可操作的具体记录。 | 两步用同一份回执。第二步从回执生成核验信息，无需再次读取上传流。 |

空库启动后的真实目录为 **8 个工作单元、3 个预置组件、6 个预置 SOP**。另有 **36 项设计能力**，资源文件中的状态均为 `DESIGN`。`capabilityId` 是组件和能力目录的关联，验收整项能力还要看具体步骤、领域数据和业务结果。[启动装配](../backend/src/main/java/mailuo/workbench/bootstrap/wiring/WorkflowConfiguration.java) · [能力目录及发布校验](../backend/src/main/java/mailuo/workbench/bootstrap/http/ComponentController.java) · [设计能力清单](../backend/src/main/resources/workflow/component-catalog.json)

### 管理员如何组装

下面是一条可运行的文件流程。第一份正文提交到 `PUT /api/v1/components/file-check/versions/1`，需要 `components.manage`。两个单元都已随服务注册。

```json
{
  "name": "文件提交并核验",
  "inputType": "file-upload.v1",
  "outputType": "file-information.v1",
  "steps": [
    {"kind": "UNIT", "unitId": "file.submit", "version": 1},
    {"kind": "UNIT", "unitId": "file.information", "version": 1}
  ]
}
```

第二份正文提交到 `PUT /api/v1/sops/file-check-flow/versions/1`，需要 `sops.manage`。

```json
{
  "name": "文件核验办理",
  "steps": [{"kind": "COMPONENT", "unitId": "file-check", "version": 1}]
}
```

员工从获配岗位提交时，服务端重查任职、岗位绑定和版本。文件以二进制发送，带文件名和 `Idempotency-Key`。本次隔离环境加了一层嵌套，然后把内层组件 v2 改为“只提交文件”。再运行仍引用 v1 的 SOP，仍收到了校验信息。组合发布后即可使用，增加底层 Java 能力才需要发布服务。[组件发布](../backend/src/main/java/mailuo/workbench/bootstrap/http/ComponentController.java) · [SOP 发布与运行](../backend/src/main/java/mailuo/workbench/bootstrap/http/SopController.java) · [岗位入口](../backend/src/main/java/mailuo/workbench/bootstrap/ops/StandingSops.java)

## Spring 和 Java 各做了什么

以“登记客户跟进”为例，空库里实际装配的调用链是：

```text
market-customer-follow-up v1      SOP
  → market-staff-management v1   组件
    → workforce.follow-up.record v1   工作单元
      → MarketFollowUps.record(actor, input)
        → 核验客户分派及关联任务权限 → 保存跟进 → 返回跟进记录
```

1. **Spring 创建对象并连接依赖。** 启动类位于 `bootstrap` 包，`@SpringBootApplication` 扫描到其下的配置类和控制器。`CommercialWorkforceConfiguration` 的 `@Bean recordFollowUp(MarketFollowUps followUps)` 由 Spring 提供已装配好的跟进服务，再返回一个 `WorkUnit`。配置类用 `@Configuration(proxyBeanMethods = false)`，依赖由方法参数传入。[启动类](../backend/src/main/java/mailuo/workbench/bootstrap/WorkbenchApplication.java) · [实际 Bean 配置](../backend/src/main/java/mailuo/workbench/bootstrap/wiring/CommercialWorkforceConfiguration.java) · [Spring 配置方法说明](https://docs.spring.io/spring-framework/reference/core/beans/java/basic-concepts.html)
2. **Spring 把同类型的 Bean 收齐。** `WorkflowConfiguration.workflows(List<WorkUnit<?, ?>> units, ComponentDefinitions components)` 一次收到所有已注册单元。Java 用“标识＋版本”建只读查找表，重复键使初始化失败。清单怎么排序只影响展示，执行顺序来自各 SOP 的 `steps`。三个预置组件、六个预置 SOP 则由配置中的显式列表校验并登记到 Mongo。[工作流装配](../backend/src/main/java/mailuo/workbench/bootstrap/wiring/WorkflowConfiguration.java) · [注册表](../backend/src/main/java/mailuo/workbench/platform/workflow/application/SequentialWorkflows.java) · [Spring 集合注入](https://docs.spring.io/spring-framework/reference/core/beans/annotation-config/autowired.html)
3. **业务代码决定动作和权限。** `WorkUnit<I,O>` 携带输入、输出契约和一个函数。跟进单元的函数就是 `(context, input) -> followUps.record(context.actor(), input)`。员工身份来自服务端上下文，领域服务复核客户是否分派给本人、关联任务是否可读，随后写库。这个边界也让业务入口和 SOP 入口能复用同一套规则。[工作单元契约](../backend/src/main/java/mailuo/workbench/platform/workflow/api/WorkUnit.java) · [跟进单元](../backend/src/main/java/mailuo/workbench/business/workforce/application/MarketFollowUpUnit.java) · [跟进业务规则](../backend/src/main/java/mailuo/workbench/business/workforce/application/MarketFollowUps.java)
4. **普通 Java 执行编排。** `SequentialWorkflows` 递归展开引用，核对相邻契约的标识和 Java 类型，检查首步的实际输入，再执行顺序循环。两个契约即使用同一个 Java 类，业务标识不同也不能相接。每次执行都能取得当前员工、SOP 编号、固定版本及展开后的步骤位置。一次 SOP 中已经落库的业务结果由各领域负责。[执行器](../backend/src/main/java/mailuo/workbench/platform/workflow/application/SequentialWorkflows.java) · [文件领域契约](../backend/src/main/java/mailuo/workbench/business/filework/api/FileWork.java)

跟进模块的实际注册代码只有这一段。增加同类中间步骤时，业务模块提供这样的 Bean，就可以加入已有执行器。

```java
@Bean
WorkUnit<MarketFollowUp.Input, MarketFollowUp.Item> recordFollowUp(MarketFollowUps followUps) {
  return MarketFollowUpUnit.create(followUps);
}
```

员工点“办理”时，Spring MVC 通过 `@RestController` 和 `@PostMapping(consumes = …)` 把二进制文件、JSON 分到对应方法。控制器取得会话员工，把首步输入交给同一个 `Workflows.execute`。整条链没有统一的 Spring 事务，能否撤销或重放前面的写入，要看文件、客户、任务等领域各自的提交约定。[HTTP 入口](../backend/src/main/java/mailuo/workbench/bootstrap/http/SopController.java)

## 可靠性和扩展性评审

### 1. 旧单元下线会让受影响员工的整份岗位办理列表加载失败｜已在升级演练中证实，优先修

在隔离服务上，给同一员工绑定了两项 SOP。一项引用只在演练中注册的旧单元，另一项是预置的“创建工作任务”。停用旧单元、重启 Java 后，服务能就绪，员工打开岗位办理列表却得到 **HTTP 400，两个入口都看不到**。用重启前保存的健康岗位地址仍能成功建任务。故障范围是该员工的列表和坏流程，健康流程本身仍可执行。

根因是启动时只校验预置组件和 SOP。管理员发布的组合存在 Mongo，`forEmployee` 在遍历岗位时才通过 `inputOf` 重新展开，一个旧引用抛错就中止整个列表。版本号能锁住定义中的引用；旧版 Java 实现是否还在、行为是否兼容，仍要在发版时验证。[预置定义登记](../backend/src/main/java/mailuo/workbench/bootstrap/wiring/WorkflowConfiguration.java) · [岗位列表遍历](../backend/src/main/java/mailuo/workbench/bootstrap/ops/StandingSops.java) · [缺失单元处理](../backend/src/main/java/mailuo/workbench/platform/workflow/application/SequentialWorkflows.java)

**改法与验收。** 用候选程序核对已发布定义、岗位绑定和等待中的审批所需版本，报告具体引用链，再决定保留旧单元或迁移。列表对单条定义失效显示“暂不可办”，保留其余办理项。用一条旧自建 SOP、一条健康 SOP 和一笔待审单做升级演练，验证影响清单、健康项可办、旧审批能按原版本结束。

### 2. 普通写入中断后，平台无法从失败步接着跑｜长流程上线前解决

普通执行只在请求内保存循环位置。后步抛错会立即停止，前步写库仍然有效。文件有按请求键找回并比对内容的逻辑，客户建档只按客户编号插入。如果建档已经成功而回包丢失，原样重发会得到 409，办理人需查客户档案确认结果。请求审计可帮助查账，不能据此判断每个工作单元是否完成。[执行循环](../backend/src/main/java/mailuo/workbench/platform/workflow/application/SequentialWorkflows.java) · [文件重放](../backend/src/main/java/mailuo/workbench/platform/submission/application/ManualFileService.java) · [客户插入](../backend/src/main/java/mailuo/workbench/business/crm/adapter/out/mongo/MongoCustomers.java) · [审计与跨库提交约定](../docs/infrastructure-implementation.md)

**改法与验收。** 保留现有短流程。按合同初审规范，给需要跨请求等待或连续写入的流程增加运行编号、固定定义、步骤状态和稳定操作键；领域写入按键返回原回执。验收时在“业务已写、步骤尚未记成”之间中断，重启并重发，只产生一笔业务记录，能查出已完成步骤，后续工作只生效一次。[合同初审的运行与恢复设计](../docs/contract-initial-review-api-guide.md)

### 3. 新首步要同时改几处中央判断｜建议下一项基础设施改动

新单元注册为 Bean 就能出现在单元目录。若输入契约是全新的，管理员发布以它开头的 SOP 还会遇到 `SopRunInputs` 的白名单。岗位能否办理由 `StandingSops.canRun` 再判一次，JSON 执行入口还对合同和客户单独校验岗位所在部门。漏改一处可能出现“目录里可见，SOP 发不出去”或“发布成功，员工岗位卡仍不可办”。现有业务直接运行和岗位运行的授权规则也有区别，应分别保留。[首步白名单](../backend/src/main/java/mailuo/workbench/bootstrap/ops/SopRunInputs.java) · [岗位准入](../backend/src/main/java/mailuo/workbench/bootstrap/ops/StandingSops.java) · [HTTP 输入与范围校验](../backend/src/main/java/mailuo/workbench/bootstrap/http/SopController.java)

**改法与验收。** 让业务模块随契约注册一个入口处理器，声明输入格式、解码方式、直接入口和岗位入口各自的准入条件。Spring 收集这些处理器，发布、岗位展示和执行共用同一份登记；领域仍对目标记录作最后裁决。用一种全新 JSON 首步验收，要求只改业务模块即可发布、绑定和办理，同时覆盖岗位撤销和目标部门不符。

### 4. 人工审核有专用恢复，审批后写业务需要新的执行保证

通用 `approval.review` 把材料、SOP 版本、步骤位置和单元版本写入审批单，本次请求返回待审批记录。通过时重取固定定义，核对审批步骤，从下一步开始算；退回时保存理由。两人并发审核，由 Mongo 对 `PENDING` 的条件更新决定谁生效。**后续计算发生在该更新之前**，因此两人可能都计算、只有一份结果落库。当前 `workflow.handoff` 只生成交接对象，满足此条件。`Pure` 是开发者声明，Java 无法阻止函数内部发通知或写数据库。当前通用审批只容许一个审批点以及其后的纯计算，审批服务恢复时具体传入 `Approvals.Approved`。[审批单元](../backend/src/main/java/mailuo/workbench/platform/approval/application/ApprovalUnits.java) · [计算与保存决定的先后顺序](../backend/src/main/java/mailuo/workbench/platform/approval/application/ApprovalService.java) · [审批条件更新](../backend/src/main/java/mailuo/workbench/platform/approval/adapter/out/mongo/MongoApprovalStore.java)

**改法与验收。** 保留纯计算约束。真要在通过后建任务或派发消息，先原子保存决定和待执行动作，再用稳定操作键交给业务域。用两人同时审批、决定已保存后重启、重复投递验收，只形成一项有效任务或通知。合同的 `contracts.submit` 目前已能冻结、归档并关联资源审批；合同域有自己的补办路径。签前初审等待报告、恢复后生成会签计划另有设计。[合同送审实现](../backend/src/main/java/mailuo/workbench/business/contracts/application/ContractManagement.java) · [签前初审设计](../docs/contract-initial-review-api-guide.md)

### 5. JSON 办理占用工作站写锁，耗时步骤会拖慢其他人

直接和岗位两个 JSON 入口都把整次 `executeJson` 放在 `WorkstationDirectoryWriter.call` 内。这个锁在同一实例内串行化调用，并通过本机文件锁与同工作站进程协调。好处是岗位校验和写入之间的一致性；代价是一个慢步骤也会阻塞使用同一把锁的其他请求。文件岗位入口已将接收文件流放到受理锁之外。现有实现以单工作站为边界，本次没有多实例或吞吐压测。[两类入口的锁范围](../backend/src/main/java/mailuo/workbench/bootstrap/http/SopController.java) · [工作站写锁](../backend/src/main/java/mailuo/workbench/bootstrap/ops/WorkstationDirectoryWriter.java)

**改法与验收。** 接入慢步骤前先量两个无关岗位同时办理时的等待时间。确需缩锁时，短锁内保存受理事实，长动作在锁外运行；对实际业务写入，按规定时点重查权限和业务版本。验收同时覆盖慢流程期间普通办理的等待时间，以及解绑、撤权与写入交错时的结果。

## 当前能搭到什么程度

发布和运行都会校验整条链。直接步骤每份定义限 1–64 个，允许组件嵌套至 32 层，展开最多 256 个单元。缺少固定版本、循环引用、组件声明首尾与实际不符、相邻契约不匹配，都会在首个业务动作前被发现。Mongo 用“编号＋版本”作唯一主键，同版同文可重发，同版异文返回冲突。组件和 SOP 发布权分开。[定义约束](../backend/src/main/java/mailuo/workbench/platform/workflow/api/SopDefinition.java) · [展开校验](../backend/src/main/java/mailuo/workbench/platform/workflow/application/SequentialWorkflows.java) · [版本写入](../backend/src/main/java/mailuo/workbench/platform/workflow/adapter/out/mongo/MongoDefinitionRecords.java)

按本次服务实际返回的 8 个单元核对，**恰有两对不同单元能首尾相接**：`file.submit → file.information`，`approval.review → workflow.handoff`。客户建档、创建任务、合同送审、市场跟进各自可执行，目前都没有直接消费其输出的下一单元。要实现业务上的下一步，应先明确它接收哪笔记录、哪个版本、以谁的身份办，再补对应领域单元。多个不同分支、并行汇合、通用等待也需要扩展执行语义。

现有《工作单元与 SOP》表格只列了 4 个预置 SOP；实际还包括合同材料核对送审 `contracts-submit` 和登记客户跟进 `market-customer-follow-up`，各为 v1。维护接口文档时可用空库服务的目录核对清单。[原有清单](../docs/work-units-and-sop.md) · [预置定义来源](../backend/src/main/java/mailuo/workbench/bootstrap/wiring/WorkflowConfiguration.java)

## 本次验证

| 验证范围 | 本次结果 |
| --- | --- |
| 定向 Maven 测试 | 从当前源码独立构建，在隔离 Mongo 上运行 6 个测试类、15 项用例，全部通过，失败、错误、跳过均为 0。覆盖顺序执行、嵌套和固定版本、审批恢复及并发决定、旧步骤格式、文件重放、跟进规则。[工作流测试](../backend/src/test/java/mailuo/workbench/platform/workflow/application) · [审批测试](../backend/src/test/java/mailuo/workbench/platform/approval/ApprovalLifecycleTests.java) |
| 真实 Spring Boot、MongoDB、PostgreSQL | 用本次构建的 JAR 运行仓内 HTTP 验收。通过自建 SOP 发布与冲突检查、文件回执及原件往返、同键重放、岗位办理、撤权和重启后读回。[仓内验收脚本](../dev/verify-sop.cjs) |
| 组件发布并发与嵌套 | 另启一套空库，从 HTTP 核对 8 / 3 / 6 / 36 项目录数。两个不同定义争发同一组件版本，一次 200、一次 409，成功正文重发为 200；内层发布 v2 后，已绑定内层 v1 的嵌套 SOP 仍返回 v1 的文件核验结果。 |
| 旧单元下线演练 | 只在临时源码副本增加一个可启停的无副作用工作单元，正常发布、绑定，再停用该 Bean 并重启。证实同一员工的健康岗位项也会从列表丢失；用其原办理地址仍能建任务。 |

以上为后端审核。真实客户端搭建与审批另有 11 月 18 日验收记录。普通流程中途断电恢复、多实例并发和吞吐未作为本次通过项；文中对应条目给出了验收条件或部署边界。[历史客户端验收](../acceptance/通用组件搭建/真实搭建验收.json)
