//! Offline speech is a technical sidecar. Java still authorizes the draft; DSH owns the conversation.
use crate::contracts::Viewer;
use crate::java_api::{ApiError, JavaApi};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::{process::Stdio, time::Duration, sync::Arc};
use tauri::{AppHandle, Manager, State, ipc::Channel};
use tokio::{
    io::{AsyncBufReadExt, AsyncWriteExt, BufReader},
    process::{Child, ChildStdin, ChildStdout, Command},
    sync::Mutex,
    time::timeout,
};

#[derive(Default)]
pub struct SpeechRuntime {
    recognition: Mutex<Option<Worker>>,
    synthesis: Mutex<Option<Worker>>,
    correction: Mutex<Option<Child>>,
    active_synthesis: Mutex<LocalSpeechControl>,
}
#[derive(Default)]
struct LocalSpeechControl { active: Option<ActiveSpeech>, cancelled: std::collections::VecDeque<String> }
#[derive(Clone)]
struct ActiveSpeech { id: String, generation:u64, input: Arc<Mutex<ChildStdin>>, done: tokio::sync::watch::Sender<bool> }
struct Worker {
    _child: Child,
    input: Arc<Mutex<ChildStdin>>,
    output: BufReader<ChildStdout>,
    ready: bool,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SpeechRequest {
    operation: String,
    audio: Option<String>,
    text: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    request_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    context: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    voice: Option<Value>,
}

fn unavailable() -> ApiError {
    ApiError::new(
        503,
        "离线语音引擎不可用，请检查语音运行环境；文字输入仍可使用",
    )
}

impl Worker {
    fn start(operation: &str) -> Result<Self, ApiError> {
        // An operations-owned command, never supplied by web content or by model output.
        let tts = operation.starts_with("synthesize") || operation == "warmup-tts";
        let args: Vec<String> = if let Ok(configured) = std::env::var(if tts {
            "MAILUO_TTS_COMMAND"
        } else {
            "MAILUO_SPEECH_COMMAND"
        }) {
            serde_json::from_str(&configured).map_err(|_| unavailable())?
        } else {
            vec![
                "wsl.exe".into(),
                "--cd".into(),
                "/".into(),
                "-e".into(),
                "env".into(),
                format!(
                    "MAILUO_SPEECH_DEVICE={}",
                    std::env::var(if tts {
                        "MAILUO_TTS_DEVICE"
                    } else {
                        "MAILUO_SPEECH_DEVICE"
                    })
                    .unwrap_or(if tts { "auto" } else { "cpu" }.into())
                ),
                if tts {
                    "/mnt/e/AI/tools/mailuo-speech/tts-venv/bin/python"
                } else {
                    "/mnt/e/AI/tools/mailuo-speech/venv/bin/python"
                }
                .into(),
                "-u".into(),
                "/mnt/e/mailuo-workbench/backend/speech/qwen_worker.py".into(),
            ]
        };
        let (program, args) = args.split_first().ok_or_else(unavailable)?;
        let mut command = Command::new(program);
        command
            .args(args)
            .env_clear()
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::null())
            .kill_on_drop(true);
        for key in ["PATH", "SystemRoot", "WINDIR", "TEMP", "TMP", "TMPDIR"] {
            if let Some(value) = std::env::var_os(key) {
                command.env(key, value);
            }
        }
        #[cfg(windows)]
        command.creation_flags(0x08000000);
        let mut child = command.spawn().map_err(|_| unavailable())?;
        let input = child.stdin.take().ok_or_else(unavailable)?;
        let output = BufReader::new(child.stdout.take().ok_or_else(unavailable)?);
        Ok(Self {
            _child: child,
            input: Arc::new(Mutex::new(input)),
            output,
            ready: false,
        })
    }

    async fn request(&mut self, input: &SpeechRequest) -> Result<Value, ApiError> {
        self.request_frames(input,None,None).await
    }
    async fn request_frames(&mut self, input: &SpeechRequest, channel:Option<&Channel<Value>>, session:Option<(&JavaApi,u64)>) -> Result<Value, ApiError> {
        let mut body = serde_json::to_vec(input).map_err(|_| unavailable())?;
        body.push(b'\n');
        let mut stdin = self.input.lock().await;
        stdin
            .write_all(&body)
            .await
            .map_err(|_| unavailable())?;
        stdin.flush().await.map_err(|_| unavailable())?;
        drop(stdin);
        loop {
        let mut frame = Vec::new();
        loop {
            let available = self.output.fill_buf().await.map_err(|_| unavailable())?;
            if available.is_empty() {
                return Err(unavailable());
            }
            let newline = available.iter().position(|c| *c == b'\n');
            let size = newline.map_or(available.len(), |n| n + 1);
            if frame.len() + size > 8_000_000 {
                return Err(unavailable());
            }
            frame.extend_from_slice(&available[..size]);
            self.output.consume(size);
            if newline.is_some() {
                break;
            }
        }
        let mut result: Value = serde_json::from_slice(&frame).map_err(|_| unavailable())?;
        if result["ok"] != true {
            return Err(unavailable());
        }
        result.as_object_mut().ok_or_else(unavailable)?.remove("ok");
        if result["done"] == false {
            if let Some((api,generation))=session { if api.session_generation().await?!=generation {return Err(ApiError::new(401,"登录已变更"));} }
            if let Some(channel)=channel { channel.send(result).map_err(|_|unavailable())?; }
            continue;
        }
        if result["cancelled"] != true && (input.operation.starts_with("synthesize") || input.operation == "warmup-tts") { self.ready = true; }
        return Ok(result);
        }
    }
}

fn validate(input: &SpeechRequest) -> Result<(), ApiError> {
    if input.context.as_ref().is_some_and(|v|v.chars().count()>3000) { return Err(ApiError::new(400,"语音术语上下文过长")); }
    if input.request_id.as_ref().is_some_and(|v|v.len()!=36||!v.chars().all(|c|c.is_ascii_hexdigit()||c=='-')) { return Err(ApiError::new(400,"语音任务编号无效")); }
    match input.operation.as_str() {
        "recognize"
            if input
                .audio
                .as_ref()
                .is_some_and(|v| !v.is_empty() && v.len() <= 2_000_000) =>
        {
            Ok(())
        }
        "synthesize"
            if input
                .text
                .as_ref()
                .is_some_and(|v| !v.trim().is_empty() && v.chars().count() <= 500) =>
        {
            Ok(())
        }
        "synthesize-stream" | "synthesize-live" | "append-speech" | "finish-speech" if input.request_id.is_some() && input.text.as_ref().is_some_and(|v|!v.trim().is_empty()&&v.chars().count()<=5000) => Ok(()),
        "cancel" if input.text.as_ref().is_some_and(|v| v.len()==36 && v.chars().all(|c| c.is_ascii_hexdigit()||c=='-')) => Ok(()),
        "health" | "warmup" | "warmup-tts" | "status" => Ok(()),
        _ => Err(ApiError::new(400, "语音请求内容无效")),
    }
}

#[tauri::command]
pub async fn speech_capabilities(api: State<'_, JavaApi>) -> Result<Value, ApiError> {
    let generation = api.session_generation().await?;
    api.get_for_session("/api/v1/me", generation).await?;
    let mut command = Command::new("nvidia-smi");
    command.args(["--query-gpu=name", "--format=csv,noheader"]).stdin(Stdio::null()).stderr(Stdio::null());
    #[cfg(windows)] command.creation_flags(0x08000000);
    let gpu = matches!(timeout(Duration::from_secs(5), command.output()).await, Ok(Ok(output)) if output.status.success() && !output.stdout.is_empty());
    Ok(serde_json::json!({"localGpu":gpu,"defaultRoute":"server"}))
}

#[tauri::command]
pub async fn speech_voice_configuration(api: State<'_, JavaApi>, operation: String, input: Option<Value>) -> Result<Value, ApiError> {
    let generation = api.session_generation().await?;
    let result = match operation.as_str() {
        "current" => JavaApi::json(api.get_for_session("/api/v1/speech/voice", generation).await?).await?,
        "settings" => JavaApi::json(api.get_for_session("/api/v1/admin/speech/voice", generation).await?).await?,
        "save" => JavaApi::json(api.put_for_session("/api/v1/admin/speech/voice", &input.unwrap_or(Value::Null), generation).await?).await?,
        "cancel-preview" => JavaApi::json(api.post_long_for_session("/api/v1/admin/speech/preview/cancel", &input.unwrap_or(Value::Null), generation).await?).await?,
        _ => return Err(ApiError::new(400,"语音配置操作无效")),
    };
    api.get_for_session("/api/v1/me",generation).await?;
    Ok(result)
}

#[tauri::command]
pub async fn proofread_speech(api: State<'_, JavaApi>, text: String, context: Option<String>) -> Result<Value, ApiError> {
    if text.trim().is_empty() || text.chars().count() > 1500 {
        return Err(ApiError::new(400, "待纠正语音文字须为1至1500字"));
    }
    let generation = api.session_generation().await?;
    let result = JavaApi::json(api.post_long_for_session(
        "/api/v1/speech/proofread", &serde_json::json!({"text":text,"context":context}), generation,
    ).await?).await?;
    api.get_for_session("/api/v1/me", generation).await?;
    Ok(result)
}

#[tauri::command]
pub async fn process_speech(api: State<'_, JavaApi>, runtime: State<'_, SpeechRuntime>, input: SpeechRequest, route: Option<String>) -> Result<Value, ApiError> {
    if input.operation.starts_with("synthesize-") {return Err(ApiError::new(400,"请使用连续朗读通道"));}
    process_speech_inner(&api,&runtime,input,route,None).await
}

#[tauri::command]
pub async fn stream_speech(api:State<'_,JavaApi>,runtime:State<'_,SpeechRuntime>,input:SpeechRequest,route:Option<String>,on_frame:Channel<Value>)->Result<Value,ApiError>{
    if !matches!(input.operation.as_str(),"synthesize-stream"|"synthesize-live") {return Err(ApiError::new(400,"连续朗读操作无效"));}
    let mut completion=process_speech_inner(&api,&runtime,input,route,Some(on_frame.clone())).await?;
    completion["done"]=serde_json::json!(true);
    // 完成也走同一有序Channel，防止invoke先返回而最后的PCM帧仍在IPC队列中。
    on_frame.send(completion.clone()).map_err(|_|unavailable())?;
    Ok(completion)
}

#[tauri::command]
pub async fn stream_speech_preview(api:State<'_,JavaApi>,speaker:String,request_id:String,on_frame:Channel<Value>)->Result<Value,ApiError>{
    stream_speech_preview_inner(&api,speaker,request_id,on_frame).await
}

async fn stream_speech_preview_inner(api:&JavaApi,speaker:String,request_id:String,on_frame:Channel<Value>)->Result<Value,ApiError>{
    if !["vivian","serena","uncle_fu","dylan","eric"].contains(&speaker.as_str()) || request_id.len()!=36 || !request_id.chars().all(|c|c.is_ascii_hexdigit()||c=='-') {
        return Err(ApiError::new(400,"试听音色或任务编号无效"));
    }
    let generation=api.session_generation().await?;
    let response=api.post_stream_for_session("/api/v1/admin/speech/preview",&serde_json::json!({"speaker":speaker,"requestId":request_id}),generation).await?;
    let mut completion=timeout(Duration::from_secs(240),forward_speech_stream(api,generation,response,&on_frame)).await.map_err(|_|unavailable())??;
    completion["done"]=serde_json::json!(true);
    on_frame.send(completion.clone()).map_err(|_|unavailable())?;
    Ok(completion)
}

async fn process_speech_inner(api:&JavaApi,runtime:&SpeechRuntime,mut input:SpeechRequest,route:Option<String>,channel:Option<Channel<Value>>)->Result<Value,ApiError>{
    validate(&input)?;
    let generation = api.session_generation().await?;
    api.get_for_session("/api/v1/me", generation).await?;
    // 本机也读取同一份公司配置；不允许页面或会话指定另一种声线。
    input.voice = if input.operation.starts_with("synthesize") || input.operation=="warmup-tts" {
        Some(JavaApi::json(api.get_for_session("/api/v1/speech/voice", generation).await?).await?)
    } else { None };
    let selected_route=route.as_deref().unwrap_or("server");
    // 本机同时运行Java服务时，复用同一块显卡上的驻留模型，避免重复加载撑满显存。
    let shared = if selected_route=="local" && is_same_machine(api.server_address()) {
        let status=SpeechRequest{operation:"status".into(),audio:None,text:None,request_id:None,context:None,voice:None};
        match api.post_long_for_session("/api/v1/speech",&status,generation).await { Ok(response)=>JavaApi::json(response).await.map(|status|shares_gpu(api.server_address(),&status)).unwrap_or(false),Err(_)=>false }
    } else { false };
    let result = match if shared { "server" } else { selected_route } {
        "server" => if let Some(channel)=&channel {
            let response=api.post_stream_for_session("/api/v1/speech/stream", &input, generation).await?;
            timeout(Duration::from_secs(1200),forward_speech_stream(api,generation,response,channel)).await.map_err(|_|unavailable())??
        } else { JavaApi::json(api.post_long_for_session("/api/v1/speech", &input, generation).await?).await? },
        "local" => {
            if matches!(input.operation.as_str(),"append-speech"|"finish-speech") {
                let active=runtime.active_synthesis.lock().await.active.clone()
                    .filter(|job|Some(&job.id)==input.request_id.as_ref() && job.generation==generation)
                    .ok_or_else(||ApiError::new(400,"连续朗读任务未就绪或已结束"))?;
                let mut pipe=active.input.lock().await;
                let mut body=serde_json::to_vec(&input).map_err(|_|unavailable())?;body.push(b'\n');
                pipe.write_all(&body).await.map_err(|_|unavailable())?;pipe.flush().await.map_err(|_|unavailable())?;
                return Ok(serde_json::json!({"accepted":true}));
            }
            if input.operation == "cancel" {
                let active = {
                    let mut control=runtime.active_synthesis.lock().await;
                    if let Some(id)=&input.text { control.cancelled.push_back(id.clone());if control.cancelled.len()>256 { control.cancelled.pop_front(); } }
                    control.active.clone()
                };
                if let Some(active) = active.filter(|job| Some(&job.id)==input.text.as_ref() && job.generation==generation) {
                    let mut done = active.done.subscribe();
                    let mut pipe = active.input.lock().await;
                    let mut body = serde_json::to_vec(&serde_json::json!({"operation":"cancel","requestId":active.id})).map_err(|_| unavailable())?;
                    body.push(b'\n'); pipe.write_all(&body).await.map_err(|_| unavailable())?; pipe.flush().await.map_err(|_| unavailable())?; drop(pipe);
                    let _ = timeout(Duration::from_secs(10), done.wait_for(|finished| *finished)).await;
                    return Ok(serde_json::json!({"cancelled":true}));
                }
                return Ok(serde_json::json!({"cancelled":false}));
            }
            if input.operation == "status" {
                let state = match runtime.synthesis.try_lock() { Ok(slot) => if slot.as_ref().is_some_and(|worker|worker.ready) { "ready" } else { "idle" }, Err(_) => if runtime.active_synthesis.lock().await.active.is_some() { "busy" } else { "warming" } };
                return Ok(serde_json::json!({"synthesis":{"state":state,"configured":true}}));
            }
            let tts = input.operation.starts_with("synthesize") || input.operation == "warmup-tts";
            let engine = if tts { &runtime.synthesis } else { &runtime.recognition };
            let mut slot = engine.try_lock().map_err(|_| ApiError::new(429,"本机语音正在处理，请稍候"))?;
            if slot.is_none() { *slot = Some(Worker::start(if tts { "synthesize" } else { "recognize" })?); }
            let health = SpeechRequest { operation:"health".into(),audio:None,text:None,request_id:None,context:None,voice:None };
            let (done,_) = tokio::sync::watch::channel(false);
            let outcome = timeout(Duration::from_secs(if channel.is_some(){1200}else{180}), async {
                let worker = slot.as_mut().unwrap();
                let status = worker.request(&health).await?;
                if status["cudaAvailable"] != true { return Err(ApiError::new(409,"本机没有可用的CUDA显卡，请选择服务器语音")); }
                if !status["device"].as_str().unwrap_or("").starts_with("cuda") { return Err(ApiError::new(409,"本机语音尚未配置为显卡推理，请选择服务器语音")); }
                if tts { if let Some(id) = &input.request_id {
                    let mut control=runtime.active_synthesis.lock().await;
                    if let Some(position)=control.cancelled.iter().position(|cancelled|cancelled==id) { control.cancelled.remove(position);return Ok(serde_json::json!({"cancelled":true})); }
                    control.active=Some(ActiveSpeech{id:id.clone(),generation,input:worker.input.clone(),done:done.clone()});
                } }
                worker.request_frames(&input,channel.as_ref(),Some((api,generation))).await
            }).await;
            let resolved=match outcome { Ok(Ok(value)) => Ok(value), Ok(Err(error)) => { *slot=None; Err(error) }, Err(_) => { *slot=None;Err(unavailable()) } };
            drop(slot);
            if tts { let mut control=runtime.active_synthesis.lock().await;if control.active.as_ref().is_some_and(|job|Some(&job.id)==input.request_id.as_ref()) { control.active=None; } }
            let _=done.send(true);
            resolved?
        },
        _ => return Err(ApiError::new(400,"请选择服务器或本机显卡语音")),
    };
    api.get_for_session("/api/v1/me", generation).await?;
    Ok(result)
}

async fn forward_speech_stream(api:&JavaApi,generation:u64,mut response:reqwest::Response,channel:&Channel<Value>)->Result<Value,ApiError>{
    let mut pending=Vec::new();
    while let Some(bytes)=response.chunk().await.map_err(|_|unavailable())? {
        pending.extend_from_slice(&bytes);
        if pending.len()>8_000_000 {return Err(unavailable());}
        while let Some(end)=pending.iter().position(|b|*b==b'\n') {
            let frame:Value=serde_json::from_slice(&pending[..end]).map_err(|_|unavailable())?;
            pending.drain(..=end);
            if api.session_generation().await?!=generation {return Err(ApiError::new(401,"登录已变更"));}
            if frame["done"]==true {return Ok(frame);}
            channel.send(frame).map_err(|_|unavailable())?;
        }
    }
    Err(ApiError::new(502,"朗读音频未传输完整，已接收的部分可继续播放"))
}

fn is_same_machine(address:&str)->bool {
    reqwest::Url::parse(address).ok().is_some_and(|url|matches!(url.host_str(),Some("localhost"|"127.0.0.1"|"[::1]"|"::1")))
}
fn shares_gpu(address:&str,status:&Value)->bool {
    is_same_machine(address) && status["sameMachineClient"]==true && (status.pointer("/synthesis/device").and_then(Value::as_str).is_some_and(|device|device.starts_with("cuda")) || status.pointer("/synthesis/state").and_then(Value::as_str)==Some("warming"))
}

async fn authorize(api: &JavaApi, draft_id: &str, generation: u64) -> Result<Value, ApiError> {
    if draft_id.len() != 36 || !draft_id.chars().all(|c| c.is_ascii_hexdigit() || c == '-') {
        return Err(ApiError::new(400, "合同草稿编号无效"));
    }
    let draft: Value = JavaApi::json(
        api.get_for_session(
            &format!("/api/v1/contracts/intake/working-drafts/{draft_id}"),
            generation,
        )
        .await?,
    )
    .await?;
    if draft.get("registered").is_some_and(|v| !v.is_null()) {
        return Err(ApiError::new(409, "合同已登记，请从台账跟进"));
    }
    Ok(draft)
}

async fn evidence_root(
    app: &AppHandle,
    api: &JavaApi,
    draft_id: &str,
    generation: u64,
) -> Result<std::path::PathBuf, ApiError> {
    let viewer: Viewer =
        JavaApi::json(api.get_for_session("/api/v1/me", generation).await?).await?;
    let owner = Sha256::digest(format!("{}\0{}", api.server_address(), viewer.employee_id));
    Ok(app
        .path()
        .app_local_data_dir()
        .map_err(|_| unavailable())?
        .join("harness")
        .join(format!("{owner:x}"))
        .join("contracts")
        .join("speech")
        .join(draft_id))
}

#[tauri::command]
pub async fn process_contract_speech(
    app: AppHandle,
    api: State<'_, JavaApi>,
    runtime: State<'_, SpeechRuntime>,
    draft_id: String,
    mut input: SpeechRequest,
) -> Result<Value, ApiError> {
    validate(&input)?;
    let generation = api.session_generation().await?;
    authorize(&api, &draft_id, generation).await?;
    input.voice = if input.operation.starts_with("synthesize") || input.operation=="warmup-tts" {
        Some(JavaApi::json(api.get_for_session("/api/v1/speech/voice",generation).await?).await?)
    } else { None };
    let mut result = if std::env::var("MAILUO_SPEECH_ROUTE").as_deref() == Ok("server") {
        JavaApi::json(
            api.post_long_for_session(
                &format!("/api/v1/contracts/intake/working-drafts/{draft_id}/speech"),
                &input,
                generation,
            )
            .await?,
        )
        .await?
    } else {
        let engine = if input.operation == "synthesize" {
            &runtime.synthesis
        } else {
            &runtime.recognition
        };
        let mut slot = engine
            .try_lock()
            .map_err(|_| ApiError::new(429, "语音引擎正在处理上一段，请稍候"))?;
        if slot.is_none() {
            *slot = Some(Worker::start(&input.operation)?);
        }
        let response = timeout(
            Duration::from_secs(180),
            slot.as_mut().unwrap().request(&input),
        )
        .await;
        match response {
            Ok(Ok(value)) => value,
            _ => {
                *slot = None;
                return Err(unavailable());
            }
        }
    };
    if api.session_generation().await? != generation {
        return Err(ApiError::new(401, "登录会话已切换"));
    }
    let verified = authorize(&api, &draft_id, generation).await?;
    if input.operation == "recognize"
        && result["text"].as_str().is_some_and(|text| !text.is_empty())
    {
        let root = evidence_root(&app, &api, &draft_id, generation).await?;
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_err(|_| unavailable())?
            .as_millis();
        let digest = Sha256::digest(format!("{now}\0{}", input.audio.as_deref().unwrap_or("")));
        let receipt_id = format!("{digest:x}");
        let record = serde_json::json!({"draftId":draft_id,"draftVersion":verified["version"],"recordedAtUnixMs":now,
            "audioBase64":input.audio,"recognition":result,"timing":"utterance"});
        let saved = async {
            tokio::fs::create_dir_all(&root).await?;
            tokio::fs::write(
                root.join(format!("{receipt_id}.json")),
                serde_json::to_vec(&record).map_err(std::io::Error::other)?,
            )
            .await
        }
        .await;
        if saved.is_ok() {
            result["receiptId"] = Value::String(receipt_id);
        } else {
            result["persistenceWarning"] =
                Value::String("录音记录未能保存，请先检查识别文字；本次不自动校对".into());
        }
    }
    Ok(result)
}

fn protected_tokens(text: &str) -> Vec<String> {
    text.split(|c: char| {
        !c.is_ascii_digit() && !"零〇一二三四五六七八九十百千万亿两点年月日百分之.%％/-".contains(c)
    })
    .filter(|s| {
        s.chars()
            .any(|c| c.is_ascii_digit() || "零〇一二三四五六七八九十百千万亿两".contains(c))
    })
    .map(str::to_owned)
    .collect()
}

#[tauri::command]
pub async fn proofread_contract_speech(
    app: AppHandle,
    api: State<'_, JavaApi>,
    runtime: State<'_, SpeechRuntime>,
    draft_id: String,
    text: String,
    receipt_id: String,
) -> Result<Value, ApiError> {
    if text.is_empty() || text.chars().count() > 1500 {
        return Err(ApiError::new(400, "待校对语音文字无效"));
    }
    let generation = api.session_generation().await?;
    authorize(&api, &draft_id, generation).await?;
    if receipt_id.len() != 64 || !receipt_id.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err(ApiError::new(400, "语音记录编号无效"));
    }
    let root = evidence_root(&app, &api, &draft_id, generation).await?;
    let original: Value = serde_json::from_slice(
        &tokio::fs::read(root.join(format!("{receipt_id}.json")))
            .await
            .map_err(|_| unavailable())?,
    )
    .map_err(|_| unavailable())?;
    if original
        .pointer("/recognition/text")
        .and_then(Value::as_str)
        != Some(&text)
    {
        return Err(ApiError::new(400, "校对文字与原始识别不一致"));
    }
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(4))
        .redirect(reqwest::redirect::Policy::none())
        .build()
        .map_err(|_| unavailable())?;
    const LOCAL: &str = "http://127.0.0.1:18081";
    if client.get(format!("{LOCAL}/health")).send().await.is_err() {
        let mut process = runtime
            .correction
            .try_lock()
            .map_err(|_| ApiError::new(429, "本地校对模型正在启动"))?;
        if process
            .as_mut()
            .is_none_or(|child| child.try_wait().ok().flatten().is_some())
        {
            let mut command =
                Command::new("E:/AI/tools/llama.cpp/b12311-win-cpu-x64/bin/llama-server.exe");
            command
                .args([
                    "-m",
                    "E:/AI/models/Qwen3-4B-Instruct-2507/GGUF/Qwen3-4B-Instruct-2507-Q4_K_M.gguf",
                    "--host",
                    "127.0.0.1",
                    "--port",
                    "18081",
                    "--ctx-size",
                    "4096",
                    "--threads",
                    "8",
                    "--n-gpu-layers",
                    "0",
                    "--parallel",
                    "1",
                    "--no-webui",
                ])
                .env_clear()
                .stdin(Stdio::null())
                .stdout(Stdio::null())
                .stderr(Stdio::null())
                .kill_on_drop(true);
            for key in ["PATH", "SystemRoot", "WINDIR", "TEMP", "TMP"] {
                if let Some(value) = std::env::var_os(key) {
                    command.env(key, value);
                }
            }
            #[cfg(windows)]
            command.creation_flags(0x08000000);
            *process = Some(command.spawn().map_err(|_| unavailable())?);
        }
        // Cold load never blocks use of the already available ASR text.
        return Ok(serde_json::json!({"text": text, "changed": false, "status": "warming"}));
    }
    let draft: Value = JavaApi::json(
        api.get_for_session(
            &format!("/api/v1/contracts/intake/working-drafts/{draft_id}"),
            generation,
        )
        .await?,
    )
    .await?;
    let terms: Vec<&str> = [
        "/fields/review/partyA",
        "/fields/review/partyB",
        "/fields/review/title",
    ]
    .iter()
    .filter_map(|path| draft.pointer(path).and_then(Value::as_str))
    .filter(|v| v.len() < 300)
    .collect();
    let body = serde_json::json!({
        "model":"Qwen3-4B-Instruct-2507", "temperature":0, "max_tokens":256,
        "response_format":{"type":"json_object"},
        "messages":[{"role":"system","content":"你是语音错字校对器。仅修正明确的同音错字和标点。原始语音是事实，参考术语不能覆盖原始陈述。严禁改变金额、日期、比例、期限、否定词、事实和意图；不补充合同事实。不确定就原样返回。只输出JSON {\"text\":\"校对后的原句\"}，不解释，不思考。"},
            {"role":"user","content":serde_json::json!({"原始识别":text,"参考术语":terms}).to_string()}]
    });
    let response = client
        .post(format!("{LOCAL}/v1/chat/completions"))
        .json(&body)
        .send()
        .await;
    let result: Value = match response {
        Ok(value) if value.status().is_success() => value.json().await.unwrap_or(Value::Null),
        _ => Value::Null,
    };
    let candidate: Value = result
        .pointer("/choices/0/message/content")
        .and_then(Value::as_str)
        .and_then(|v| serde_json::from_str(v).ok())
        .unwrap_or(Value::Null);
    let expected_model = result["model"]
        .as_str()
        .is_some_and(|model| model.contains("Qwen3-4B-Instruct-2507"));
    let revised = candidate["text"].as_str().filter(|v| {
        expected_model
            && !v.is_empty()
            && v.chars().count() <= 1500
            && protected_tokens(v) == protected_tokens(&text)
    });
    authorize(&api, &draft_id, generation).await?;
    let proposal = serde_json::json!({"text": revised.unwrap_or(&text), "changed":revised.is_some_and(|v| v != text),
        "status":if revised.is_some() {"checked"} else {"unavailable"}, "model":result["model"],"receiptId":receipt_id});
    tokio::fs::write(
        root.join(format!("{receipt_id}.proofread.json")),
        serde_json::to_vec(&proposal).map_err(|_| unavailable())?,
    )
    .await
    .map_err(|_| unavailable())?;
    Ok(proposal)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    #[ignore = "需要已运行的真实Java服务、GPU和显式提供的本机测试配置"]
    fn real_java_voice_stream_uses_native_transport(){
        tauri::async_runtime::block_on(async{
            let config=std::fs::read_to_string(std::env::var("MAILUO_SPEECH_TEST_CONFIG").expect("需指定本机测试配置路径")).unwrap();
            let property=|name:&str|config.lines().find_map(|line|line.strip_prefix(&format!("{name}="))).expect("测试账号配置缺失").trim().to_owned();
            let api=JavaApi::from_env().unwrap();
            api.sign_in(crate::contracts::Login{username:property("mailuo.admin.username"),password:property("mailuo.admin.password")}).await.unwrap_or_else(|e|panic!("login HTTP {}",e.status));
            let generation=api.session_generation().await.unwrap_or_else(|e|panic!("session {}",e.status));
            let company_voice:Value=JavaApi::json(api.get_for_session("/api/v1/speech/voice",generation).await.unwrap_or_else(|e|panic!("voice HTTP {}",e.status))).await.unwrap_or_else(|e|panic!("voice JSON {}",e.status));
            let id=format!("00000000-0000-4000-8000-{:012x}",std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_micros()&0xffffffffffff);
            let input=SpeechRequest{operation:"synthesize-stream".into(),audio:None,text:Some("这是原生客户端的连续朗读测试。请保持相同的声音，完整读到最后。测试结束。".into()),request_id:Some(id),context:None,voice:None};
            let old=api.post_long_for_session("/api/v1/speech/stream",&input,generation).await;
            assert!(matches!(old,Err(ApiError{status:406,..})),"旧JSON请求头必须重现406，不能让替身掩盖媒体类型问题");
            let frames=Arc::new(std::sync::Mutex::new(Vec::<Value>::new()));let observed=frames.clone();
            let started=std::time::Instant::now();let first=Arc::new(std::sync::Mutex::new(None));let first_observed=first.clone();
            let channel=Channel::<Value>::new(move|body|{if let tauri::ipc::InvokeResponseBody::Json(data)=body {
                let frame:Value=serde_json::from_str(&data).unwrap();first_observed.lock().unwrap().get_or_insert(started.elapsed().as_millis());observed.lock().unwrap().push(frame);
            }Ok(())});
            let runtime=SpeechRuntime::default();
            let completion=process_speech_inner(&api,&runtime,input,Some("server".into()),Some(channel)).await.unwrap_or_else(|e|panic!("native stream HTTP {}: {}",e.status,e.message));
            let received=frames.lock().unwrap();assert!(received.len()>3);assert_eq!(completion["frames"].as_u64(),Some(received.len() as u64));assert!(completion.get("error").is_none());assert_eq!(completion["done"],true);
            let mut samples=0usize;
            for (n,frame) in received.iter().enumerate(){assert_eq!(frame["sequence"].as_u64(),Some(n as u64));assert_eq!(frame["voiceProfile"],company_voice["id"]);let pcm=frame["pcm"].as_str().unwrap();let padding=pcm.chars().rev().take_while(|c|*c=='=').count();samples+=(pcm.len()/4*3-padding)/2;}
            assert_eq!(completion["samples"].as_u64(),Some(samples as u64));
            let preview_frames=Arc::new(std::sync::Mutex::new(Vec::<Value>::new()));let preview_observed=preview_frames.clone();
            let preview_channel=Channel::<Value>::new(move|body|{if let tauri::ipc::InvokeResponseBody::Json(data)=body{preview_observed.lock().unwrap().push(serde_json::from_str(&data).unwrap());}Ok(())});
            let preview=stream_speech_preview_inner(&api,"serena".into(),"2d0367a4-b365-4a50-9f9b-2b45e14669d2".into(),preview_channel).await.unwrap_or_else(|e|panic!("preview HTTP {}: {}",e.status,e.message));
            assert_eq!(preview["voiceProfile"],"qwen3-serena-preview-v1");assert_eq!(preview["textComplete"],true);
            let preview_received=preview_frames.lock().unwrap();assert!(preview_received.len()>3);assert_eq!(preview_received.last().unwrap()["done"],true);
            for (index,frame) in preview_received.iter().filter(|f|f.get("pcm").is_some()).enumerate(){assert_eq!(frame["sequence"],index);assert_eq!(frame["voiceProfile"],"qwen3-serena-preview-v1");}
            let after:Value=JavaApi::json(api.get_for_session("/api/v1/speech/voice",generation).await.unwrap_or_else(|e|panic!("voice HTTP {}",e.status))).await.unwrap_or_else(|e|panic!("voice JSON {}",e.status));assert_eq!(after,company_voice);
            let report=serde_json::json!({"passed":true,"nativeTransport":true,"realJava":true,"physicalSpeaker":false,"oldAcceptStatus":406,"fixedAccept":"application/x-ndjson","firstFrameMs":*first.lock().unwrap(),"frames":received.len(),"samples":samples,"completion":completion,"independentPreview":preview,"previewChannelEvents":preview_received.len(),"companyVoiceUnchanged":true});
            if let Ok(path)=std::env::var("MAILUO_SPEECH_TEST_REPORT"){std::fs::write(path,serde_json::to_string_pretty(&report).unwrap()).unwrap();}
            println!("{report}");
        });
    }
    #[test]fn same_machine_gpu_is_reused_without_changing_remote_local_routes(){
        let gpu=serde_json::json!({"sameMachineClient":true,"synthesis":{"device":"cuda:0","state":"ready"}});
        assert!(shares_gpu("http://127.0.0.1:8080",&gpu));assert!(!shares_gpu("https://company.example",&gpu));
        assert!(!shares_gpu("http://127.0.0.1:8080",&serde_json::json!({"synthesis":{"device":"cpu","state":"ready"}})));
        assert!(shares_gpu("http://127.0.0.1:8080",&serde_json::json!({"sameMachineClient":true,"synthesis":{"state":"warming"}})));
        assert!(!shares_gpu("http://127.0.0.1:8080",&serde_json::json!({"synthesis":{"device":"cuda:0"}})));
    }
    #[test]
    fn speech_accepts_only_bounded_technical_operations() {
        for operation in ["synthesize-live","append-speech","finish-speech"] {
            let mut request=SpeechRequest{operation:operation.into(),audio:None,text:Some("第一句。第二句。".into()),request_id:Some("bc1743b9-a4ee-4fd0-b5e9-a77a0b9e6941".into()),context:None,voice:None};
            assert!(validate(&request).is_ok());request.text=Some("字".repeat(5001));assert!(validate(&request).is_err());
            request.text=Some("正文".into());request.request_id=None;assert!(validate(&request).is_err());
        }
        for operation in ["register", "delete", "execute", ""] {
            assert!(validate(&SpeechRequest {
                operation: operation.into(),
                audio: None,
                text: None,
                request_id: None,
                context: None,
                voice: None
            })
            .is_err());
        }
        assert!(validate(&SpeechRequest {
            operation: "recognize".into(),
            audio: Some("x".repeat(2_000_001)),
            text: None,
            request_id: None,
            context: None,
            voice: None
        })
        .is_err());
        assert!(validate(&SpeechRequest {
            operation: "synthesize".into(),
            audio: None,
            text: Some("合同已收到".into()),
            request_id: None,
            context: None,
            voice: None
        })
        .is_ok());
    }
    #[test]
    fn correction_cannot_replace_spoken_numbers_with_contract_numbers() {
        assert_ne!(
            protected_tokens("实际九十五万，六年"),
            protected_tokens("实际一百万，六年")
        );
        assert_ne!(
            protected_tokens("2026年3月1日，65%"),
            protected_tokens("2026年3月2日，65%")
        );
        assert_eq!(
            protected_tokens("质宝金5%，六年"),
            protected_tokens("质保金5%，六年。")
        );
    }
}
