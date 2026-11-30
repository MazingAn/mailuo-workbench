use crate::{contract_attachment::ContractAttachments, java_api::{ApiError, JavaApi}};
use serde::{Deserialize, Serialize};
use std::{io::SeekFrom, path::{Path, PathBuf}};
use tauri::{AppHandle, Manager, State, Url, WebviewUrl, WebviewWindowBuilder};
use tauri::ipc::Channel;
use tokio::{io::{AsyncReadExt, AsyncSeekExt, AsyncWriteExt}, sync::Mutex};

#[derive(Default)]
pub struct OpenContractOriginals(Mutex<Vec<tempfile::TempDir>>);

#[derive(Default)]
pub struct ContractPdfPreview(Mutex<PreviewCache>);

#[derive(Default)]
struct PreviewCache {
    request: u64,
    file: Option<PreviewFile>,
}

struct PreviewFile {
    draft_id: String,
    generation: u64,
    _directory: tempfile::TempDir,
    path: PathBuf,
    length: u64,
}

impl ContractPdfPreview {
    pub(crate) async fn clear(&self) {
        let mut cache = self.0.lock().await;
        cache.request = cache.request.wrapping_add(1);
        cache.file = None;
    }
}

const CONTRACT_PREVIEW_PREFIX: &str = "contract-original-";

pub(crate) fn close_contract_previews(app: &AppHandle) {
    for (label, window) in app.webview_windows() {
        if label.starts_with(CONTRACT_PREVIEW_PREFIX) {
            let _ = window.destroy();
        }
    }
}


#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IntakeContext {
    managed_organizations: Vec<String>,
    material_organizations: Option<Vec<String>>,
    registration_unavailable_reason: Option<String>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerOption {
    id: String,
    customer_number: Option<String>,
    name: String,
    organization_id: String,
    enabled: bool,
    #[serde(default)]
    aliases: Vec<String>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerOptions {
    items: Vec<CustomerOption>,
    has_more: bool,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IntakeSource {
    customer_id: Option<String>,
    filename: String,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Clause {
    text: String,
    due: Option<String>,
    source: Option<String>,
    planned_on: Option<String>,
    actual_on: Option<String>,
    actual_source: Option<String>,
    extension_months: Option<u8>,
    expected_on: Option<String>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct IntakeContent {
    summary: Option<String>,
    technical_excerpt: Option<String>,
    technical_source: Option<String>,
    milestones: Vec<Clause>,
    amount: Option<String>,
    currency: Option<String>,
    amount_source: Option<String>,
    payments: Vec<Clause>,
    delivery_cycle: Option<String>,
}

#[derive(Serialize, Deserialize)]
pub struct IntakePreview {
    content: IntakeContent,
    notices: Vec<String>,
    candidate: Option<ContractCandidate>,
    #[serde(default)]
    fulfillment: Option<FulfillmentSuggestion>,
    #[serde(default)]
    evidence: Vec<FieldEvidence>,
}

#[derive(Serialize, Deserialize)]
struct FieldEvidence {
    field: String,
    source: String,
    quote: String,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ContractCandidate {
    number: Option<String>,
    title: Option<String>,
    signed_on: Option<String>,
    #[serde(default)]
    signed_source: Option<String>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct FulfillmentSuggestion {
    status: String,
    effective_on: Option<String>,
    source: String,
    quote: String,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "kebab-case")]
enum AgentEngine {
    GlobalModel,
    WorkstationText,
    WorkstationLocal,
    DesktopHarness,
    DesktopHarnessDirect,
    AwaitingCustomer,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AgentIntakePreview {
    preview: IntakePreview,
    engine: AgentEngine,
    model_name: Option<String>,
    retry_id: Option<String>,
    progress: ExtractionProgress,
    parties: Option<serde_json::Value>,
    reference_on: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    direct_batches: Option<Vec<serde_json::Value>>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ContractSchedule {
    signed_on: Option<String>,
    milestones: Vec<Clause>,
    payments: Vec<Clause>,
}

#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExtractionProgress {
    phase: String,
    total_pages: u32,
    recognized_pages: u32,
    batch: usize,
    total_batches: usize,
    batch_pages: Vec<u32>,
    failed_pages: Vec<u32>,
    #[serde(default)]
    blank_pages: Vec<u32>,
    #[serde(default)]
    review_pages: Vec<u32>,
    #[serde(default)]
    reviewed_pages: Vec<u32>,
}

impl ExtractionProgress {
    pub(crate) fn harness_batch(&self, number: usize, total: usize, pages: Vec<u32>) -> Self {
        Self { phase: "agent".into(), batch: number, total_batches: total, batch_pages: pages, ..self.clone() }
    }
}

#[derive(Deserialize)]
#[serde(tag = "type", rename_all = "camelCase")]
enum ExtractionEvent {
    Progress { progress: ExtractionProgress },
    Result { result: AgentIntakePreview },
    Error { message: String },
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IntakeInput {
    id: String,
    number: String,
    title: String,
    customer_id: String,
    filename: Option<String>,
    content: Option<IntakeContent>,
    confirmed: bool,
    lifecycle: InitialLifecycle,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct InitialLifecycle {
    signed_on: Option<String>,
    status: String,
    effective_on: Option<String>,
    note: Option<String>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FulfillmentUpdate {
    version: u64,
    status: String,
    effective_on: Option<String>,
    note: Option<String>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct FulfillmentEvent {
    from: Option<String>,
    status: String,
    effective_on: Option<String>,
    note: Option<String>,
    recorded_by: String,
    recorded_at: String,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct FulfillmentState {
    version: u64,
    status: String,
    signed_on: Option<String>,
    effective_on: Option<String>,
    history: Vec<FulfillmentEvent>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FulfillmentView {
    state: FulfillmentState,
    next_statuses: Vec<String>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ContractRecord {
    id: String,
    number: String,
    title: String,
    customer_id: String,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ContractItem {
    id: String,
    number: String,
    title: String,
    customer_id: String,
    status: String,
    can_edit: bool,
    #[serde(default)]
    revision: u64,
    #[serde(default)]
    can_open_original: bool,
    signed_on: Option<String>,
    fulfillment_status: Option<String>,
    #[serde(default)]
    can_maintain_fulfillment: bool,
    #[serde(default)]
    can_view_draft: bool,
    #[serde(default)]
    can_finance: bool,
    #[serde(default)]
    can_delete: bool,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct IntakeDetails {
    party_a: Option<String>,
    party_b: Option<String>,
    our_side: Option<String>,
    summary: Option<String>,
    milestones: Vec<Clause>,
    payments: Vec<Clause>,
    delivery_cycle: Option<String>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ContractDraft {
    contract: ContractItem,
    amount: Option<String>,
    currency: Option<String>,
    amount_source: Option<String>,
    technical_excerpt: Option<String>,
    technical_source: Option<String>,
    filename: Option<String>,
    intake: Option<IntakeDetails>,
}

#[tauri::command]
pub async fn read_contract_intake_context(api: State<'_, JavaApi>) -> Result<IntakeContext, ApiError> {
    JavaApi::json(api.get("/api/v1/contracts/access/context").await?).await
}

#[tauri::command]
pub async fn search_contract_customers(
    api: State<'_, JavaApi>,
    query: String,
    offset: u32,
) -> Result<CustomerOptions, ApiError> {
    #[derive(Serialize)]
    struct Query {
        q: String,
        offset: u32,
        limit: u8,
    }
    let query = Query { q: query, offset, limit: 50 };
    JavaApi::json(api.get_query("/api/v1/crm/customers", &query).await?).await
}

#[tauri::command]
pub async fn preview_contract_intake(
    api: State<'_, JavaApi>, files: State<'_, ContractAttachments>, source: IntakeSource, attachment_id: String,
) -> Result<IntakePreview, ApiError> {
    let attachment = files.take(&attachment_id).await?;
    JavaApi::json(api.post_contract_file("/api/v1/contracts/intake/preview", &source, attachment).await?).await
}

const WORKING_DRAFTS: &str = "/api/v1/contracts/intake/working-drafts";

#[tauri::command]
pub async fn upload_contract_working_draft(
    api: State<'_, JavaApi>, files: State<'_, ContractAttachments>, filename: String, attachment_id: String,
) -> Result<serde_json::Value, ApiError> {
    let attachment = files.take(&attachment_id).await?;
    let generation = attachment.generation;
    let response = api.post_contract_file(WORKING_DRAFTS, &serde_json::json!({ "filename": filename }), attachment).await?;
    let draft = JavaApi::json(response).await?;
    if api.session_generation().await? != generation {
        return Err(ApiError::new(401, "登录会话已切换"));
    }
    Ok(draft)
}

#[tauri::command]
pub async fn list_contract_working_drafts(api: State<'_, JavaApi>, offset: u32, include_registered: Option<bool>) -> Result<serde_json::Value, ApiError> {
    let generation = api.session_generation().await?;
    let offset = offset.to_string();
    let query = [("includeRegistered", if include_registered.unwrap_or(true) { "true" } else { "false" }), ("offset", offset.as_str())];
    JavaApi::json(api.get_with_query_for_session(WORKING_DRAFTS, &query, generation).await?).await
}

#[tauri::command]
pub async fn get_contract_working_draft(api: State<'_, JavaApi>, id: String) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.get(&working_draft_path(&id)?).await?).await
}

#[tauri::command]
pub async fn open_contract_original(
    app: AppHandle, api: State<'_, JavaApi>, originals: State<'_, OpenContractOriginals>,
    id: String, filename: String, revision: Option<u64>, page: Option<u32>,
) -> Result<(), ApiError> {
    let path = match revision {
        Some(_) if !id.is_empty() && id.len() <= 128 && id.bytes().all(|byte| byte.is_ascii_alphanumeric() || b"-_".contains(&byte)) =>
            format!("/api/v1/contracts/{id}/original"),
        Some(_) => return Err(ApiError::new(400, "合同标识无效")),
        None => format!("{}/original", working_draft_path(&id)?),
    };
    let ext = Path::new(&filename).extension().and_then(|value| value.to_str()).map(str::to_ascii_lowercase);
    let ext = match ext.as_deref() {
        Some(ext @ ("pdf" | "docx" | "txt")) => ext,
        _ => return Err(ApiError::new(400, "原件格式不支持直接打开")),
    };
    let generation = api.session_generation().await?;
    let (directory, file_path, _) = download_original(&api, &path, revision, generation, ext).await?;
    let file_error = || ApiError::new(500, "无法保存合同原件，请检查临时目录和磁盘空间");
    if let Some(page) = page.filter(|page| *page > 0 && ext == "pdf") {
        let file_url = Url::from_file_path(&file_path).map_err(|_| file_error())?;
        let mut entry = file_url.clone();
        entry.set_fragment(Some(&format!("page={page}")));
        let preview_error = |_| ApiError::new(500, "无法打开原件页，可使用「打开原件」查看完整文件");
        let suffix = directory.path().file_name().and_then(|name| name.to_str()).ok_or_else(file_error)?;
        close_contract_previews(&app);
        WebviewWindowBuilder::new(&app, format!("{CONTRACT_PREVIEW_PREFIX}{suffix}"), WebviewUrl::External(entry))
            .title(format!("合同原件 · 第 {page} 页"))
            .inner_size(960.0, 820.0)
            .on_navigation(move |url| {
                let mut destination = url.clone();
                destination.set_fragment(None);
                destination == file_url
            })
            .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny)
            .build()
            .map_err(preview_error)?;
        originals.0.lock().await.push(directory);
        return Ok(());
    }
    #[cfg(target_os = "windows")]
    let opener = "explorer.exe";
    #[cfg(target_os = "macos")]
    let opener = "open";
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    let opener = "xdg-open";
    std::process::Command::new(opener).arg(&file_path).spawn()
        .map_err(|_| ApiError::new(500, "无法打开合同原件，请检查系统默认阅读器"))?;
    originals.0.lock().await.push(directory);
    Ok(())
}

async fn download_original(api: &JavaApi, path: &str, revision: Option<u64>, generation: u64, ext: &str)
    -> Result<(tempfile::TempDir, PathBuf, u64), ApiError> {
    let mut response = api.get_contract_original(path, revision, generation).await?;
    let expected = response.content_length();
    let directory = tempfile::Builder::new().prefix("mailuo-contract-").tempdir()
        .map_err(|_| ApiError::new(500, "无法创建合同原件临时目录"))?;
    let file_path = directory.path().join(format!("合同原件.{ext}"));
    let file_error = || ApiError::new(500, "无法保存合同原件，请检查临时目录和磁盘空间");
    let mut file = tokio::fs::File::create(&file_path).await.map_err(|_| file_error())?;
    let mut bytes = 0;
    while let Some(chunk) = response.chunk().await.map_err(|_| ApiError::new(503, "合同原件传输中断，请重试"))? {
        file.write_all(&chunk).await.map_err(|_| file_error())?;
        bytes += chunk.len() as u64;
    }
    file.flush().await.map_err(|_| file_error())?;
    drop(file);
    if bytes == 0 || expected.is_some_and(|length| length != bytes) {
        return Err(ApiError::new(502, "合同原件不完整，请重试"));
    }
    if api.session_generation().await? != generation {
        return Err(ApiError::new(401, "登录已切换，请重新打开合同原件"));
    }
    Ok((directory, file_path, bytes))
}

#[tauri::command]
pub async fn prepare_contract_pdf(
    api: State<'_, JavaApi>, preview: State<'_, ContractPdfPreview>, draft_id: String,
) -> Result<u64, ApiError> {
    let path = format!("{}/original", working_draft_path(&draft_id)?);
    let generation = api.session_generation().await?;
    let request = {
        let mut cache = preview.0.lock().await;
        if let Some(file) = cache.file.as_ref().filter(|file| file.draft_id == draft_id && file.generation == generation) {
            return Ok(file.length);
        }
        cache.request = cache.request.wrapping_add(1);
        cache.request
    };
    let (directory, path, length) = download_original(&api, &path, None, generation, "pdf").await?;
    let mut cache = preview.0.lock().await;
    if cache.request != request || api.session_generation().await? != generation {
        return Err(ApiError::new(409, "原件预览已切换，请重新打开"));
    }
    cache.file = Some(PreviewFile { draft_id, generation, _directory: directory, path, length });
    Ok(length)
}

#[tauri::command]
pub async fn read_contract_pdf_range(
    api: State<'_, JavaApi>, preview: State<'_, ContractPdfPreview>, draft_id: String, begin: u64, end: u64,
) -> Result<tauri::ipc::Response, ApiError> {
    const MAX_RANGE: u64 = 4 * 1024 * 1024;
    let generation = api.session_generation().await?;
    let cached = preview.0.lock().await;
    let file = cached.file.as_ref().filter(|file| file.draft_id == draft_id && file.generation == generation)
        .ok_or_else(|| ApiError::new(409, "请重新打开合同原件预览"))?;
    if begin >= end || end > file.length || end - begin > MAX_RANGE {
        return Err(ApiError::new(400, "合同原件读取范围无效"));
    }
    let failure = |_| ApiError::new(500, "无法读取合同原件，请重试");
    let mut stream = tokio::fs::File::open(&file.path).await.map_err(failure)?;
    stream.seek(SeekFrom::Start(begin)).await.map_err(failure)?;
    let mut bytes = vec![0; (end - begin) as usize];
    stream.read_exact(&mut bytes).await.map_err(failure)?;
    if api.session_generation().await? != generation {
        return Err(ApiError::new(401, "登录已切换，请重新打开合同原件"));
    }
    Ok(tauri::ipc::Response::new(bytes))
}

#[tauri::command]
pub async fn save_contract_working_draft(
    api: State<'_, JavaApi>, id: String, input: serde_json::Value,
) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.put(&working_draft_path(&id)?, &input).await?).await
}

#[tauri::command]
pub async fn read_contract_working_draft(
    api: State<'_, JavaApi>, id: String, instruction: String, progress: Channel<ExtractionProgress>,
) -> Result<AgentIntakePreview, ApiError> {
    let generation = api.session_generation().await?;
    let path = working_draft_path(&id)?;
    let response = api.post_long(&format!("{path}/read"), &serde_json::json!({ "instruction": instruction })).await?;
    read_for_session(&api, generation, response, &progress).await
}

#[tauri::command]
pub async fn register_contract_working_draft(
    api: State<'_, JavaApi>, id: String, input: serde_json::Value,
) -> Result<ContractRecord, ApiError> {
    let path = working_draft_path(&id)?;
    JavaApi::json(api.post_long(&format!("{path}/register"), &input).await?).await
}

pub(crate) fn working_draft_path(id: &str) -> Result<String, ApiError> {
    if id.len() != 36 || !id.bytes().all(|byte| byte.is_ascii_hexdigit() || byte == b'-') {
        return Err(ApiError::new(400, "合同草稿标识无效"));
    }
    Ok(format!("{WORKING_DRAFTS}/{id}"))
}

#[tauri::command]
pub async fn extract_contract_with_agent(
    api: State<'_, JavaApi>, files: State<'_, ContractAttachments>, source: IntakeSource, attachment_id: String, instruction: String,
    progress: Channel<ExtractionProgress>,
) -> Result<AgentIntakePreview, ApiError> {
    let attachment = files.take(&attachment_id).await?;
    let generation = attachment.generation;
    let metadata = serde_json::json!({
        "customerId": source.customer_id,
        "filename": source.filename,
        "includeText": false,
        "instruction": instruction,
    });
    let response = api.post_contract_file("/api/v1/contracts/intake/extractions", &metadata, attachment).await?;
    read_for_session(&api, generation, response, &progress).await
}

#[tauri::command]
pub async fn retry_contract_pages(
    api: State<'_, JavaApi>, retry_id: String, pages: Vec<u32>, instruction: String, progress: Channel<ExtractionProgress>,
) -> Result<AgentIntakePreview, ApiError> {
    let generation = api.session_generation().await?;
    let path = extraction_path(&retry_id)?;
    let metadata = serde_json::json!({ "pages": pages, "includeText": true, "instruction": instruction });
    let response = api.post_long(&format!("{path}/retry"), &metadata).await?;
    read_for_session(&api, generation, response, &progress).await
}

#[tauri::command]
pub async fn refine_contract_with_agent(
    api: State<'_, JavaApi>, retry_id: String, instruction: String, progress: Channel<ExtractionProgress>,
) -> Result<AgentIntakePreview, ApiError> {
    let generation = api.session_generation().await?;
    let path = extraction_path(&retry_id)?;
    let response = api.post_long(&format!("{path}/turns"), &serde_json::json!({ "instruction": instruction })).await?;
    read_for_session(&api, generation, response, &progress).await
}

#[tauri::command]
pub async fn associate_contract_customer(
    api: State<'_, JavaApi>, retry_id: String, customer_id: String,
) -> Result<serde_json::Value, ApiError> {
    let generation = api.session_generation().await?;
    let path = extraction_path(&retry_id)?;
    let response = api.post_long(&format!("{path}/customer"), &serde_json::json!({ "customerId": customer_id })).await?;
    let customer = JavaApi::json(response).await?;
    if api.session_generation().await? != generation {
        return Err(ApiError::new(401, "登录会话已切换"));
    }
    Ok(customer)
}

#[tauri::command]
pub async fn calculate_contract_schedule(
    api: State<'_, JavaApi>, input: ContractSchedule,
) -> Result<ContractSchedule, ApiError> {
    JavaApi::json(api.post("/api/v1/contracts/intake/schedule", &input).await?).await
}

#[tauri::command]
pub async fn discard_contract_extraction(api: State<'_, JavaApi>, retry_id: String) -> Result<(), ApiError> {
    api.delete(&extraction_path(&retry_id)?).await.map(|_| ())
}

fn extraction_path(id: &str) -> Result<String, ApiError> {
    if id.len() != 36 || !id.bytes().all(|byte| byte.is_ascii_hexdigit() || byte == b'-') {
        return Err(ApiError::new(400, "合同识别记录标识无效"));
    }
    Ok(format!("/api/v1/contracts/intake/extractions/{id}"))
}

async fn read_for_session(api: &JavaApi, generation: u64, response: reqwest::Response, progress: &Channel<ExtractionProgress>) -> Result<AgentIntakePreview, ApiError> {
    let result = read_extraction(response, progress).await?;
    if api.session_generation().await? != generation {
        return Err(ApiError::new(401, "登录会话已切换"));
    }
    Ok(result)
}

async fn read_extraction(mut response: reqwest::Response, channel: &Channel<ExtractionProgress>) -> Result<AgentIntakePreview, ApiError> {
    let mut line = Vec::new();
    while let Some(chunk) = response.chunk().await.map_err(|_| ApiError::new(503, "工作站识别连接中断"))? {
        for part in chunk.split_inclusive(|&byte| byte == b'\n') {
            line.extend_from_slice(part);
            if part.last() == Some(&b'\n') {
                match serde_json::from_slice(&line).map_err(|_| ApiError::new(502, "工作站返回的识别进度格式无效"))? {
                    ExtractionEvent::Progress { progress } => channel.send(progress)
                        .map_err(|_| ApiError::new(409, "合同录入对话已关闭"))?,
                    ExtractionEvent::Result { result } => return Ok(result),
                    ExtractionEvent::Error { message } => return Err(ApiError::new(503, message)),
                }
                line.clear();
            }
        }
    }
    Err(ApiError::new(502, "工作站未返回完整的合同识别结果"))
}

#[tauri::command]
pub async fn record_contract_intake(
    api: State<'_, JavaApi>, files: State<'_, ContractAttachments>, input: IntakeInput, attachment_id: Option<String>,
) -> Result<ContractRecord, ApiError> {
    const PATH: &str = "/api/v1/contracts/intake";
    let response = if let Some(id) = attachment_id {
        api.post_contract_file(PATH, &input, files.take(&id).await?).await?
    } else {
        api.post(PATH, &input).await?
    };
    JavaApi::json(response).await
}

#[tauri::command]
pub async fn list_intake_contracts(
    api: State<'_, JavaApi>, offset: u32, fulfillment_status: Option<String>,
) -> Result<Vec<ContractItem>, ApiError> {
    #[derive(Serialize)]
    #[serde(rename_all = "camelCase")]
    struct Query {
        offset: u32,
        limit: u8,
        #[serde(skip_serializing_if = "Option::is_none")]
        fulfillment_status: Option<String>,
    }
    let query = Query { offset, limit: 50, fulfillment_status };
    JavaApi::json(api.get_query("/api/v1/contracts/ledger", &query).await?).await
}

#[tauri::command]
pub async fn read_intake_contract(api: State<'_, JavaApi>, id: String) -> Result<ContractDraft, ApiError> {
    JavaApi::json(api.get(&format!("{}/draft", contract_path(&id)?)).await?).await
}

#[tauri::command]
pub async fn delete_intake_contract(api: State<'_, JavaApi>, id: String) -> Result<(), ApiError> {
    api.delete(&contract_path(&id)?).await.map(|_| ())
}

pub(crate) fn contract_path(id: &str) -> Result<String, ApiError> {
    if id.is_empty() || id.len() > 128 || !id.bytes().all(|byte| byte.is_ascii_alphanumeric() || byte == b'-' || byte == b'_') {
        return Err(ApiError::new(400, "合同 ID 无效"));
    }
    Ok(format!("/api/v1/contracts/{id}"))
}

#[tauri::command]
pub async fn read_contract_follow_up(api: State<'_, JavaApi>, id: String) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.get(&format!("{}/follow-up", contract_path(&id)?)).await?).await
}

#[tauri::command]
pub async fn ask_contract_follow_up(app: AppHandle, api: State<'_, JavaApi>, id: String, question: String, references:Option<Vec<serde_json::Value>>,progress:Channel<crate::reply_stream::ReplyEvent>,expected_question_id:Option<String>)
        -> Result<serde_json::Value, ApiError> {
    crate::contract_harness::follow_up_conversation(&app, &api, &id, Some(question),references,Some(progress),expected_question_id).await
}

#[tauri::command]
pub async fn read_contract_follow_up_questions(app: AppHandle, api: State<'_, JavaApi>, id: String) -> Result<serde_json::Value, ApiError> {
    crate::contract_harness::follow_up_conversation(&app, &api, &id, None,None,None,None).await
}

#[tauri::command]
pub async fn read_follow_up_for_task(api: State<'_, JavaApi>, task_id: String) -> Result<serde_json::Value, ApiError> {
    if !task_id.starts_with("contract-follow-up-") || !task_id.bytes().all(|byte| byte.is_ascii_alphanumeric() || byte == b'-') {
        return Err(ApiError::new(400, "待办标识无效"));
    }
    JavaApi::json(api.get(&format!("/api/v1/contracts/follow-up/by-task/{task_id}")).await?).await
}

#[tauri::command]
pub async fn save_follow_up_date(api: State<'_, JavaApi>, id: String, node_id: String, planned: bool,
    date: String, evidence: String, expected_version: Option<u64>, request_id: Option<String>) -> Result<serde_json::Value, ApiError> {
    if node_id.len() != 36 || !node_id.bytes().all(|byte| byte.is_ascii_hexdigit() || byte == b'-') {
        return Err(ApiError::new(400, "履约节点标识无效"));
    }
    let (suffix, mut body) = if planned {
        ("plan", serde_json::json!({ "plannedOn": date, "evidence": evidence }))
    } else {
        ("actual", serde_json::json!({ "actualOn": date, "evidence": evidence }))
    };
    if let Some(version) = expected_version {
        body["expectedVersion"] = version.into();
    }
    if let Some(request) = request_id {
        body["requestId"] = request.into();
    }
    let path = format!("{}/follow-up/{node_id}/{suffix}", contract_path(&id)?);
    JavaApi::json(api.put(&path, &body).await?).await
}

#[tauri::command]
pub async fn read_contract_fulfillment(api: State<'_, JavaApi>, id: String) -> Result<FulfillmentView, ApiError> {
    let path = format!("{}/fulfillment", contract_path(&id)?);
    JavaApi::json(api.get(&path).await?).await
}

#[tauri::command]
pub async fn save_contract_fulfillment(
    api: State<'_, JavaApi>, id: String, input: FulfillmentUpdate,
) -> Result<FulfillmentView, ApiError> {
    let path = format!("{}/fulfillment", contract_path(&id)?);
    JavaApi::json(api.put(&path, &input).await?).await
}

#[tauri::command]
pub async fn read_contract_ocr_page(
    api: State<'_, JavaApi>, retry_id: String, page: u32, draft_id: Option<String>,
) -> Result<Option<serde_json::Value>, ApiError> {
    if page == 0 { return Err(ApiError::new(400, "原文页码无效")); }
    let path = format!("{}/pages/{page}/geometry", extraction_path(&retry_id)?);
    let generation = api.session_generation().await?;
    let response = api.get_for_session(&path, generation).await?;
    let bytes = response.bytes().await.map_err(|_| ApiError::new(502, "无法读取原文定位信息"))?;
    if api.session_generation().await? != generation { return Err(ApiError::new(409, "登录状态已切换，请重新打开原件")); }
    let cached: Option<serde_json::Value> = if bytes.is_empty() { None } else {
        serde_json::from_slice(&bytes).map_err(|_| ApiError::new(502, "原文定位信息格式无效"))?
    };
    if cached.is_some() || draft_id.is_none() { return Ok(cached); }
    let path = format!("{}/pages/{page}/geometry", working_draft_path(&draft_id.unwrap())?);
    let result = JavaApi::json(api.post_long_for_session(&path, &serde_json::json!({ "extractionId": retry_id }), generation).await?).await?;
    if api.session_generation().await? != generation { return Err(ApiError::new(409, "登录状态已切换，请重新打开原件")); }
    Ok(result)
}

#[tauri::command]
pub async fn create_contract_working_draft(api: State<'_, JavaApi>) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.post(WORKING_DRAFTS, &serde_json::json!({})).await?).await
}

#[tauri::command]
pub async fn attach_contract_working_original(
    api: State<'_, JavaApi>, files: State<'_, ContractAttachments>, id: String, version: u64, filename: String, attachment_id: String,
) -> Result<serde_json::Value, ApiError> {
    let attachment = files.take(&attachment_id).await?;
    let generation = attachment.generation;
    let path = format!("{}/original", working_draft_path(&id)?);
    let result = JavaApi::json(api.post_contract_file(&path, &serde_json::json!({"version":version,"filename":filename}), attachment).await?).await?;
    if api.session_generation().await? != generation { return Err(ApiError::new(401, "登录会话已切换")); }
    Ok(result)
}
