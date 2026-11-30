# 工程目录与主分支

2026-11-30。当前代码统一为一个仓库，本机正式目录为 `E:/mailuo-workbench`，Java 后端在 `backend/`，Vue/Tauri 客户端在 `frontend/`。VS Code 入口为 `mailuo-workbench.code-workspace`。

| 内容 | 当前路径 |
|---|---|
| 后端与测试 | `backend/src/`、`backend/pom.xml` |
| 当前桌面客户端 | `frontend/` |
| 开发数据库 | `dev/dev-databases.ps1`、`dev/compose.yaml` |
| Maven 入口 | `dev/mvn.cmd` |
| 隔离联调框架 | `dev/verify-sop.cjs` |
| 基础设施回归 | `dev/verify-infrastructure.ps1` |
| 离线语音 | `backend/speech/` |
| 合同 OCR | `dev/contract-ocr/install.ps1` |
| 进度工具 | `progress/check-progress.py`、`progress/update-progress.cmd` |
| 文档与参考 | `docs/`、`docs/references/` |
| 评审和领域资产 | `reviews/`、`domain-assets/` |
| 暂存区发布检查 | `dev/check-repository.py` |

所有提交到 GitHub 的文件路径均使用 ASCII 英文。业务界面、文档标题和正文继续使用简体中文。源码实体已迁入英文目录；被当前会话占用的旧根目录仅保留兼容联接和迁移提示，不另复制产品代码。桌面端的编辑、测试和构建入口统一使用 `frontend/`。

本机原有 Git 历史保留。GitHub 新仓库的首个版本为当前源码独立快照，只推送该分支，不推送旧历史、标签或其他本机分支。DSH 仅包含实际打包所用的上游包及许可，具体见 `frontend/agent/VENDORED.md`。

实际 `application.properties`、`dev/.env.local`、Maven 本机设置、数据库、模型、合同原件及带客户信息的验收产物不提交。`.gitignore` 定义边界，`python dev/check-repository.py` 再检查 Git 暂存内容；只输出命中位置，不输出口令或密钥值。

模型唯一主目录继续为 `E:/AI/models`，本次没有移动或重新下载任何权重。数据库数据卷、正式业务数据及现有公司声线未因路径调整改变。
