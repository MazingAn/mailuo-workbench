# 离线语音技术组件

2026-11-26：普通、合同和项目对话共用同一语音输入框。麦克风紧邻右侧发送键；点击后文字输入区变为真实采样音量驱动的波纹，点击发送才结束录音。发送键在服务器识别、模型纠正期间转圈，完成后自动发出。正常流程不再要求核对、插入、再次发送。40秒上限仅停止采集，保留录音等待点击发送；右侧取消键释放麦克风并恢复原文字。识别或纠正失败不发送，保留结果，原发送键可重试。

ASR和TTS使用服务器离线千问引擎；本机已配置常驻CUDA千问4B做文字纠正。未配置 `mailuo.speech.proofread-command` 时才使用公司模型网关的当前默认模型。纠正只处理识别文字，不访问合同或项目、不使用工具；校对后仍须通过原有业务确认才能修改正式资料。金额、日期数字及否定词变化会被拒绝。

## 本机启动

照常从原 VS Code 联合工作区启动 Java 和 Tauri 客户端。在任意对话输入框点击麦克风即可；回复下的“朗读”默认走服务器，输入框扬声器菜单可在检测到本机CUDA显卡时选择本机朗读。

原有手填文字、附件、引用和共享选择随语音一同发送。换对话、退出账号、关闭组件后，旧请求结果不会发送到新对话。助手回复的“朗读”由人工点击，自动分段处理，最多5000字。

## 边界与协议

```text
麦克风 / AudioWorklet → 16kHz 单声道 PCM WAV
 → Vue用例 → Tauri Rust → Java通用语音（账号认证）
 → 服务器常驻千问 ASR → 原始识别文字
 → Java语音纠正 → 配置的常驻本地模型，或未配置时的公司模型网关
 → 共享输入框自动发送 → 已有DSH对话
 → 如涉及业务变更：原有变更卡、人工确认及Java权限裁决

朗读按钮 → 账号认证 → 服务器独立常驻千问TTS → NDJSON/PCM → 有序Tauri通道 → 连续AudioWorklet播放
```

- Java 公开能力为 `ai.transcription.api.SpeechProcessing`，进程、文件和模型库依赖均封装在 `adapter/out`。Python只做模型推理，不连接业务数据库，不运行合同业务或 Agent。
- 工作进程使用一行一份 JSON 的 stdin/stdout 协议。`recognize` 接收 `audio`（WAV base64）；`synthesize` 接收 `text`；`warmup` 预载识别模型；`health` 只返回技术状态。标准输出仅放协议，诊断写标准错误。
- 当前共享输入框使用 `POST /api/v1/speech` 和 `/api/v1/speech/proofread`；只记录访问审计元数据，不把语音或识别正文写入操作审计。发送后沿用各自对话的原生存储。
- 兼容的合同专用旧命令仍可按草稿ID保存原始录音及本地CPU千问4B校对记录；它们不再用于共享输入框。旧证据位于 `harness/<服务器与员工哈希>/contracts/speech/<草稿ID>/`，句段起止时间不是逐字对齐。
- 合同专用兼容入口 `POST /api/v1/contracts/intake/working-drafts/{id}/speech` 继续复核账号和草稿访问权；已登记合同拒绝走此入口。通用语音不新增合同写权限。
- 识别和合成分别一条常驻处理通道，忙碌返回429，故障返回503，最长等待180秒，不无限排队。

## 模型与运行环境

会议录音使用 `POST /api/v1/meetings/{id}/transcribe`。Java 在推理前后核验参会资格和会议状态。每个录音块携带 `chunkId`、WAV 和术语上下文，返回相对当前块的毫秒起止、原始转写和可空的匿名声组 UUID。Pyannote 判定静音、单人和重叠区间，CAM++ 提取单人发言特征并跨块比对。多人同时发言、匹配模糊时可保留未确定的文本。员工身份由会议侧人工确认。

特征质心与幂等结果仅存于工作进程内存。按员工和会议隔离，最多保留 16 个最近使用的范围，每个范围最多 4096 个录音块和 100 个声组。收到请求时淘汰闲置超过两小时的范围。范围淘汰或进程重启后会生成新的随机组编号。相同范围内重复提交相同块及录音会重放结果，复用编号提交不同录音会报冲突。

两个既有 ONNX 权重放在 `E:/AI/models/Mailuo/speech/speaker-verification`，文件名及完整校验值见 `check-models.py`。导出的 CAM++ 存在同名异版，本机使用 28,281,164 字节版本。ONNX Runtime 使用 CPU，ASR 沿用现有设备配置。上游权重见 [CAM++ 固定版本](https://huggingface.co/csukuangfj/speaker-embedding-models/blob/0743f301363dec56491a490f6d6cbc9d67f9a3bf/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx) 和 [Pyannote 分段模型](https://huggingface.co/csukuangfj/sherpa-onnx-pyannote-segmentation-3-0/blob/main/model.onnx)。

权重统一位于 `E:/AI/models`，缓存统一 `E:/AI/cache/huggingface`。已复用TTS约4.5GB和4B GGUF约2.5GB，只新增ASR约1.88GB权重。三个模型都核对SHA-256；ASR下载清单保存在模型目录，`check-models.py` 可只读复核。

| 能力 | 本机环境 | 设备默认值 |
|---|---|---|
| ASR | WSL `/mnt/e/AI/tools/mailuo-speech/venv`；qwen-asr0.0.6、transformers4.57.6 | CPU，8线程 |
| TTS | WSL `/mnt/e/AI/tools/mailuo-speech/tts-venv`；qwen-tts0.1.1、transformers4.57.3 | 有CUDA时显卡，否则CPU |
| 当前纠正 | 本机 llama.cpp CUDA + Qwen3-4B-Instruct-2507 Q4_K_M | CUDA，127.0.0.1:18083，启动预热常驻 |
| 兼容旧校对 | 本机 llama.cpp b12311 + Qwen3-4B-Instruct-2507 Q4_K_M | CPU，8线程，127.0.0.1:18081 |

本机的两个轻量虚拟环境只读复用既有 PyTorch/音频依赖目录（`shared-runtime.pth`），没有修改原有OCR、TTS或ComfyUI环境。迁移机器时应分别按两个 requirements 部署独立环境，不要照搬其他应用目录。该开发机复用方式不是完成了安装包分发。

千问TTS和ASR官方要求的transformers版本不同，必须保持进程和环境隔离。工作进程强制启用HF/Transformers离线模式，只加载本地路径，不在执行时下载模型。

## 运维配置

- `MAILUO_SPEECH_DEVICE=cpu` 或 `cuda:0` 设置客户端识别设备。
- `MAILUO_TTS_DEVICE=auto` / `cpu` / `cuda:0` 设置合成设备。
- `MAILUO_SPEECH_COMMAND` 和 `MAILUO_TTS_COMMAND` 为各自的完整启动参数JSON数组，替换开发机默认WSL路径。由运维环境配置，界面和模型输出不能传入启动命令。
- 共享输入框默认明确调用公司Java语音服务；旧合同专用命令的 `MAILUO_SPEECH_ROUTE=server` 开关仅为兼容旧调用方。
- Java的 `mailuo.speech.command` 和 `mailuo.speech.tts-command` 是相同协议的启动参数JSON数组，默认空数组，不会自动启动或占用服务器显卡。服务器部署时必须分别配置。
- `mailuo.speech.proofread-command` 配置服务器纠正进程；示例环境变量入口为 `MAILUO_SPEECH_PROOFREAD_COMMAND`。本机通过 `proofreading-daemon.cjs` 管理已有CUDA llama-server，Java退出时回收子进程。
- Java `.properties` 中的中文命令路径必须使用 `\uXXXX`，JSON数组建议统一为ASCII。直接写UTF-8中文会被properties加载器解成乱码，导致Node报 `MODULE_NOT_FOUND`、纠正接口503。环境变量入口直接传Unicode JSON，无须额外转码。不要把整份含凭据的配置打印到日志。

例如Windows Java外部properties中的识别配置：

```properties
mailuo.speech.command=["wsl.exe","-e","env","MAILUO_SPEECH_DEVICE=cpu","/mnt/e/AI/tools/mailuo-speech/venv/bin/python","-u","/mnt/e/mailuo-workbench/backend/speech/qwen_worker.py"]
mailuo.speech.tts-command=["wsl.exe","-e","env","MAILUO_SPEECH_DEVICE=cuda:0","/mnt/e/AI/tools/mailuo-speech/tts-venv/bin/python","-u","/mnt/e/mailuo-workbench/backend/speech/qwen_worker.py"]
```

## 验证入口

### 自然人声的双向连续生成

当前自动朗读和手动朗读共用千问自然人声。`synthesize-live`只启动一次预填/声学生成，`append-speech`追加已确认的正文前缀，`finish-speech`明确全文结束；正文结束后才允许声学EOS。同一回复持续保留KV、声码器上下文及客户端PCM缓存。`ready`控制帧确认后才追加，避免启动竞态；等待文本期间仍能合作取消。追加操作沿用员工作用域任务号，不能改写已提交前缀、替其他员工追加或产生业务写入。

`live_speech.py`扩展既有faster-qwen3-tts 0.3.2采样循环，来源及MIT许可见`live_speech.NOTICE`。未更换或下载权重，模型目录仍为E:/AI/models。CUDA图上下文扩大到16384，超过上下文时明确失败，不将部分音频标记为全文完成。

`check-duplex-playback.cjs`验证真实工作站的三次文字到达、单次生成、首帧早于正文结束、完整音频回识别、取消及进程复用。系统机械声线的实验因用户否定听感已撤回，源码仅保留在`acceptance/项目协作/2026-11-26/已否决-系统声线`，不作为默认或自动回退。

- `test-speech.py`：CPU/GPU真实推理，`--tts`合成、`--batch-tts`五条短句同批合成。只在验收目录写音频和指标。
- Java `LocalSpeechProcessTests`；增加 `-Dmailuo.speech.real=true` 可走真实模型适配器。其余测试检查协议常驻、非法输入和未登录不可启动推理。
- 客户端 `design-review/2026-11-24/checks/speech-ui.mjs`：实际Vue组件与AudioWorklet录音，Chrome提供公开测试音频，调用真实离线ASR，验证检查后追加文字、不覆盖原有输入。Java权限为隔离替身，不假称真实Tauri窗口已验收。
- 结果见 `acceptance/离线语音/2026-11-24/检查记录.md`。

上游：[Qwen3-ASR](https://github.com/QwenLM/Qwen3-ASR)、[Qwen3-TTS](https://github.com/QwenLM/Qwen3-TTS)、[已复用GGUF的固定版本与SHA](https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF/blob/a06e946bb6b655725eafa393f4a9745d460374c9/Qwen3-4B-Instruct-2507-Q4_K_M.gguf)。
