# 前端架构与样式规范

采用 Tauri + Vue + TypeScript + Element Plus，现有批准设计稿继续作为视觉基线。

## 代码职责

- `src/api`：接口 DTO、Tauri IPC 与错误转换；不引用业务用例或界面。
- `src/application`：业务输入预处理、版本与字段变更校验、传统 API 调用、会话及工作事项关联；不引用界面。
- `src/agent`：对话列表、消息、输入框和文件选择的界面基础组件。
- `agent`：原生 DSH 源码、模型消息转换、本地合同工具和会话。供应商协议不进入 Vue 页面。
- `src-tauri/src`：登录会话、员工／服务器命名空间、附件、Java 授权连接及供应商传输。模型 Key 不进入 WebView 和 Harness 会话。
- `src/ui`：页面呈现与交互状态，通过用例层办理业务。

合同录入和履约跟进均在本地 DSH 循环中组织任务。工具范围与 Java 业务权限分别校验。核对表单、草稿变更和人工提交继续使用现有 Java API。工具调用 ID、工具结果及原生事件需成对保留；模型上下文裁剪不能破坏当前轮，不能把工具过程渲染为一条完成的用户问答。

最近列表由 `App.vue` 挂载唯一的 `RecentConversations.vue`，统一查询 Java 历史投影。页面不再各自向侧栏插入不同类型的历史列表。普通消息保存、合同消息完成和整理状态变化会触发更新；未完成表单不自动变成聊天。旧本地会话索引由 Rust 在当前服务器、员工的 DSH 命名空间内检查，只有实际用户消息才可补回，并重新检查 Java 来源权限，不恢复已删除记录。侧栏尺寸逻辑集中于 `use-sidebar-width.ts`，新要求取代原稿固定 184px／原件打开时自动收缩为 56px 的规则，宽度只由用户操作和窗口上限决定。

## 公共界面入口

| 组件／文件 | 职责 |
| --- | --- |
| `ui/primitives/AdminPage.vue` | 管理页高度、内容区和浮层插槽；表格占剩余高度并内部滚动。 |
| `AdminPageToolbar`、`AdminPagination` | 标题、操作、搜索筛选及分页。 |
| `ui/primitives/AdminDialog.vue` | Element Plus 弹窗的统一主题、挂载和插槽；业务控制关闭条件及提交。 |
| `ui/primitives/AdminDrawer.vue` | 统一详情浮层；业务保留尺寸和权限控制。 |
| `ui/primitives/confirm-action.ts` | 中文确认／取消、确认框主题与业务提示。 |
| `ui/design-tokens.css` | 颜色、字体、Element Plus 主题、4px 基础间距刻度及页面／浮层参数。 |
| `ui/admin-theme.css` | 工具栏、56px 表格行、表单网格、浮层几何、错误提示及按钮标准。 |
| 各模块 CSS | 该领域特有的信息布局与状态；常用 margin、padding、gap 使用主题变量。 |

新增管理页使用 `AdminPage`，浮层使用基础组件。底部操作不能被表单内容挤出窗口；短窗口让浮层正文和表格内部滚动。错误文案占据正常布局，不覆盖下一个字段。搜索、输入与按钮使用同一高度。弹窗关闭规则由业务显式设置，查看类窗口继续支持常规关闭操作。

批准设计中的原件并排、核对卡、聊天输入和特殊文本排版可以采用模块布局；公共颜色、字体和间距仍取主题。`workspace-reference.css` 和批准稿保存既有设计，不作为随意增加全局覆盖的入口。

## 检查入口

```powershell
npm.cmd run check:architecture
npm.cmd run test:agent
npm.cmd run build
cargo test --locked --offline --manifest-path src-tauri/Cargo.toml model_provider::tests
```

构建自动执行分层检查，禁止界面直接调用 Tauri／HTTP，禁止 API 反向依赖用例或界面，禁止业务页面直接新建 Element Plus 弹窗／抽屉。DSH 新增本地模块必须纳入 Rust 构建依赖。

界面回归继续使用 `design-review/2026-11-24/checks/run.ps1`；合同双模式检查使用 `workspace-ui.mjs --contract-modes`。隔离夹具不替代正式账号验收。
