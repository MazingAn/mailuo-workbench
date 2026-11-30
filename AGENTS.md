# 脉络 2.0 工程入口

本项目统一在一个 Git 仓库中：Java 后端位于 `backend/`，Tauri 前端位于 `frontend/`。本机正式路径为 `E:\mailuo-workbench` 与 `E:\mailuo-workbench\frontend`。用 `mailuo-workbench.code-workspace` 在 VS Code 联合开发。基础能力由 Java 服务裁决；员工和管理员客户端接入同一接口并联调真实服务。

- 开工时从 `backend/pom.xml`、`backend/src/`、`frontend/` 和本仓 Git 状态核对工程。旧中文入口仅为兼容历史聊天的目录联接；不作为正式开发路径，不复制另一套产品代码。
- 运行脚本统一使用英文路径 `dev/`，不得提交本机配置、密钥、数据库、合同原件或包含客户信息的验收产物。代码和中文产品界面继续沿用现有实现。
- 架构和 SOP 从 [README](README.md)、[架构资料索引](docs/references/architecture-reference-index.html) 和 [工作单元与 SOP](docs/work-units-and-sop.md) 进入。实现状态以 Java 源码和该仓验收记录为准。
- 旧单机版已封存。日常开发、搜索、技能发现和 Agent 调度限定在正式工程。仅在用户明确要求追溯历史版本时访问封存目录。
