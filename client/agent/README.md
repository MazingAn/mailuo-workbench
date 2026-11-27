# 工作台对话的 DeepSeek Harness

`vendor/deepseek-harness` 保存 DeepSeek Harness 官方源码和 MIT 许可证，固定版本为 `dsh-v0.2.2-rc.3`（`38a6a5c965aa99ab525161efb7cc5cf1fe62fced`）。[上游版本](https://github.com/deepseek-ai/deepseek-harness/tree/dsh-v0.2.2-rc.3)

构建从 `vendor/deepseek-harness/packages` 直接打包 DSH 的代理循环、模型适配和原生会话存储。合同工作站负责原件和 OCR，Tauri 启动 `contract-intake.mjs`，按页把识别文字分批交给本地 DSH。

全局普通对话使用员工自己的 Java 会话记录恢复多轮上下文，经 Java 模型网关调用获授权的默认模型。合同录入对话列表使用员工自己的合同草稿与登记回执作为索引。合同消息与上下文按工作站、员工、草稿保存在 Tauri 本地应用数据目录的 `harness` 下。重开合同录入对话时从 DSH 原生会话恢复，已登记的对话可回看。

DSH 在客户端解析模型回复和草稿修改建议。对话中显示改前和改后，经办人应用时，客户端检查字段是否仍为本轮读取的值，更新草稿并清除相关的确认状态。期限重算、保存草稿和登记使用现有 Java API。登记由经办人在核对卡里发起。

Harness 通过标准输入输出把模型请求交给 Tauri。Java 检查合同录入权限和模型授权，下发全局默认模型的供应商地址、模型、请求参数和密钥。Tauri 在内存中使用密钥，直接调用供应商，再把响应交给 Harness。模型密钥不会进入 WebView、Harness 会话或操作审计正文。

提取完成后，Tauri 将模型候选和供应商回包标识交回 Java。Java 验证工作站签发的批次授权，按 OCR 原文核对依据，再把候选填入草稿。供应商用量由供应商账户控制，Java 的代理调用额度适用于经过 Java 的模型请求。

全新检出后，在客户端目录运行 `npm.cmd ci` 和 `npm.cmd --prefix agent ci` 安装依赖。Tauri 构建会打包 Harness 脚本、会话校验 worker 和 Windows 存储所需的原生依赖。开发和执行需要可用的 Node.js 24.9 或更新版本。

## 本地工具循环（2026-11-24）

`model-bridge.mjs` 保留 DSH 工具调用、结果和完整轮次。`contract-tools.mjs` 发布本地分组读取与建议校验工具；无保存、登记或系统执行工具。每轮最多六个模型步骤，长合同按原有页面批次继续处理。履约跟进也使用同一本地驱动和原生存储，只读取 Java 授权投影，完整与财务视图分别保存会话。服务器问答历史接口保留兼容，当前客户端不再通过它执行新的问答。

`npm.cmd run test:agent` 以实际 DSH 源码、原生工具执行和 JSONL 存储验证连续工具调用、恢复历史、只读建议限制及循环结束，供应商回包为隔离夹具。
