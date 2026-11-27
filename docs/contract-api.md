# 合同组件 v1

表中的路径以 `/api/v1` 为前缀。岗位入口 `contracts-submit/v1`，组件 `contracts-management/v1`，工作单元 `contracts.submit/v1`，输入契约 `contracts.submission.v1`，岗位办理报文 `{contractId,revision,confirmed:true}`。

| 操作 | 请求 | 响应 |
| --- | --- | --- |
| 登记 | `POST /contracts`，沿用 `{id,number,title,customerId,version:0}` | 旧主档 |
| 合同管理登记 | `POST /contracts/register`，与旧主档同一报文，登记前检查当前合同经办资格 | 旧主档 |
| 预读合同 | `POST /contracts/intake/preview` 或 `/contracts/intake/agent-source`，元数据为 `{customerId,filename}`，附原件流 | 提取候选。智能体入口返回 `{preview,batches}`，批次含 `{firstSource,lastSource,text}` |
| 对话内识别 | `POST /contracts/intake/extractions`，元数据为 `{customerId,filename,includeText}`，附原件流 | NDJSON 逐条返回 `progress`，最后返回 `result` |
| 重试未识别页 | `POST /contracts/intake/extractions/{id}/retry`，传 `{pages,includeText}` | 同一进度流，候选仅来自选中的恢复页 |
| 释放重试原件 | `DELETE /contracts/intake/extractions/{id}` | 释放该经办人的临时原件 |
| 桌面合同登记 | `POST /contracts/intake`，元数据含 `{id,number,title,customerId,filename,content,confirmed,lifecycle}`，有附件时附原件流 | 已登记合同 |
| 经办资格 | `GET /contracts/access/context` | `{managedOrganizations:[部门编号]}` |
| 当前可见合同 | `GET /contracts?offset=0&limit=100`，审核待办加 `review=true` | `Item[]` |
| 单条可见摘要 | `GET /contracts/{id}/view` | `Item` |
| 受限核对页 | `GET /contracts/{id}/draft` | `Draft` |
| 保存字段 | `PUT /contracts/{id}/draft`，`{revision,amount,currency,amountSource,technicalExcerpt,technicalSource,signedOn?}` | `Draft` |
| 上传原件 | `PUT /contracts/{id}/original?revision=0&filename=...`，octet-stream | `Draft` |
| 回读核对原件 | `GET /contracts/{id}/original?revision=2` | 附件字节，响应头 `Content-Length`、`Content-Disposition`、`X-Content-SHA256` |
| 确认送审 | `POST /contracts/{id}/submit`，`{contractId,revision,confirmed:true}` | `Item` |
| 审核 | `POST /contracts/{id}/decision`，`{revision,approve,confirmed:true,reason}` | `Item` |
| 财务 | `GET /contracts/{id}/finance` | `{contractId,revision,amount,currency,amountSource}` |
| 研发 | `GET /contracts/{id}/technical` | `{contractId,revision,technicalExcerpt,technicalSource}` |

`Item` 字段为 `id,number,title,customerId,revision,status,canEdit,canReview,canOpenOriginal,canFinance,canTechnical,signedOn`。状态 `DRAFT/PENDING/RETURNED/APPROVED`。`Draft` 为 `{contract:Item,amount,currency,amountSource,technicalExcerpt,technicalSource,filename,submittedBy,reason}`。财务/研发只读取已发布的公用元数据和对应视图。首次登记资料版本 `revision=0`，每次上传或保存递增，决定绑定所见版本。

桌面合同原件请求使用 `application/octet-stream`。请求体依次为四字节大端 JSON 长度、UTF-8 JSON 元数据和原件字节流。元数据最大 1 MiB，原件流由文件库逐段保存并计算 SHA-256。仅登记基本信息时继续用 `application/json`。原有 JSON 附件格式保留给旧客户端。

识别进度包含阶段、总页数、已识别页数、当前批次、总批数、本批页码和未识别页码。最终记录含 `{retryId,progress,source}`，`source` 为 `{preview,batches}`。`retryId` 仅在需要保留原件以便重试时返回，并绑定发起人和客户的原件录入权限。

商务按原件填写签署日期 `signedOn`，格式为 `YYYY-MM-DD`，可留空。保存时省略该字段沿用原值，传空字符串清除。读取时随当前可见材料版本返回，未登记为 `null`。审批状态单独表示内部材料审核进度。

动作 `contracts.manage`、`contracts.original.read`、`contracts.finance.read`、`contracts.technical.read` 均按合同业务部门。商务核对与上传需要有效商务维护岗位、`contracts.manage`、`contracts.original.read` 和双标签。审核需要 `approvals.review`、`contracts.original.read` 和双标签。财务/研发各需对应读取动作和单标签。登记旧主档仍沿用商务维护资格。

## 扫描页原文定位（2026-11-24）

OCR 工作进程返回文字、置信度和原始检测多边形。裁边、对比度增强以及 90° 识别旋转不会丢失坐标：先反变换回 PDFBox 渲染的整页裁剪框，再按宽高归一化至 0—1；其原点位于左上角，已包含 PDF 自身页旋转。页面对象为 `{page,width,height,regions:[{text,confidence,polygons:[[[x,y],...]]}]}`。合并相邻文字时保留每个原始检测框。

`ExtractionResult` 内部增加可选 `ocrPages`，旧数据缺失时视为空。Java 按页保存到 `contract_intake_agent_ocr_pages`，以会话和页码唯一索引，避免长合同坐标挤进一个 Mongo 文档。单页重试替换该页坐标，保留其他页。文字批次仍是原来的 `TextBatch`，不把坐标送进 Harness 或模型。

- `GET /api/v1/contracts/intake/extractions/{id}/pages/{page}/geometry`：按页取坐标；无坐标时空响应。重验会话归属及同一合同录入资格，响应禁止缓存。
- `POST /api/v1/contracts/intake/working-drafts/{draftId}/pages/{page}/geometry`：`{extractionId}`。仅为已保存、尚未登记且原文会话匹配的旧草稿补识别这一页，复用常驻 OCR 队列；不会重新识别其他页面或调用模型。结果回写同一页坐标。无效页码拒绝处理。
- Tauri `read_contract_ocr_page` 先查坐标，缺失再走单页补建。客户端只在点击出处后按需加载，同一页并发定位共用一次请求。

原件预览先尝试 PDF 文字层；扫描页用保存的 OCR 原文完整匹配引文，再绘制真实文字多边形并滚动到相应位置。宽度、缩放及高分屏变化按当前 PDF 视口映射，不拿 OCR 像素直接当 PDF 点。引文不匹配或同页重复不能唯一定位时，只显示已定位页码，不猜高亮区域。旧草稿原文会话已经过期时，仍需通过现有重新读取入口建立有效原文会话。

手测：打开有原文出处的合同草稿 → 点击金额、日期或技术条款出处 → 检查页码、文字区域及缩放后的高亮。旧草稿首次定位可能短暂显示「补识别」，随后再次打开应复用坐标；失败页仍能通过原来的单页重试处理。

## 同一合同事项的对话／业务入口（2026-11-24）

两种界面共用工作草稿，不再各自保存录入表单。`draftId` 是事项编号；登记使用相同的 UUID 作为正式合同 ID。原件、DSH 原生会话目录、识别批次和可编辑字段继续挂在这份草稿上。

| 接口 | 用途及约束 |
| --- | --- |
| `POST /api/v1/contracts/intake/working-drafts`，JSON `{}` | 新建无原件的录入草稿，服务端返回 ID、版本、`hasOriginal:false`；可先手工填基本资料。 |
| 同一路径，原有 octet-stream 上传 | 上传原件并新建草稿，返回 `hasOriginal:true`；原入口兼容。 |
| `POST /api/v1/contracts/intake/working-drafts/{id}/original`，原有分帧格式，元数据 `{version,filename}` | 给尚无原件、尚未登记的同一草稿补原件，版本递增，ID 和已填字段保持不变；旧版本或已有原件拒绝写入。 |
| 原有 GET／PUT 草稿接口 | 两种界面共用同一份字段和乐观锁版本；切换前保存失败则不离开当前页面。 |
| 原有 register 接口 | 沿用草稿 ID 登记，重复调用返回已有登记回执。完成后保留字段快照和原生对话历史，禁止继续修改录入草稿。 |
| 原有正式合同详情、原件及履约接口 | 登记后实际状态从 Java 读取。打开原件改用正式合同版本及原件授权，不从未登记草稿接口绕过权限。 |

草稿列表、基本资料和材料权限分开裁决。没有材料权限时仍可建立和登记基本资料；保存含金额／技术内容的草稿或补原件，须重新取得 Java 的材料权限。客户确认、当前任职、部门范围、草稿归属、正式合同权限继续使用现有规则；客户端没有新增管理员代办或越权读取机制。

旧的手工登记合同如果没有录入草稿，不创建伪造会话，不重复登记；关联对话入口提示改从履约跟进办理。历史已登记草稿没有保留字段的记录也不回填数据库，可继续查看原生会话记录和正式合同。
