use crate::java_api::{ApiError, JavaApi};
use serde::Deserialize;
use serde_json::{json, Value};
use tauri::{AppHandle, State};
mod intake;
mod design_topic;
mod quantity_check;
mod stage_coach;
mod personal_records;

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectRequest {
    operation: String,
    id: Option<String>,
    conversation_id: Option<String>,
    contract_id: Option<String>,
    document_id: Option<String>,
    step_id: Option<String>,
    task_id: Option<String>,
    item_id: Option<String>,
    request_id: Option<String>,
    organization_id: Option<String>,
    query: Option<String>,
    offset: Option<u32>,
    after: Option<String>,
    version: Option<u64>,
    input: Option<Value>,
}

fn identifier(value: Option<&str>) -> Result<&str, ApiError> {
    value.filter(|s| !s.is_empty() && s.len() <= 128
        && s.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_'))
        .ok_or_else(|| ApiError::new(400, "资源编号无效"))
}

fn design_task_id(value: Option<&str>) -> Result<&str, ApiError> {
    value.filter(|id| id.strip_prefix("project-work:").is_some_and(|hash|
        hash.len() == 64 && hash.bytes().all(|b| b.is_ascii_hexdigit())))
        .ok_or_else(|| ApiError::new(400, "研发任务编号无效"))
}

#[tauri::command]
pub async fn project_request(app: AppHandle, api: State<'_, JavaApi>, request: ProjectRequest) -> Result<Value, ApiError> {
    let input = request.input.unwrap_or(json!({}));
    if request.operation.starts_with("work-record-") {
        return personal_records::handle(&api, &request.operation, request.id.as_deref(), input).await;
    }
    if request.operation == "design-recent" {
        return JavaApi::json(api.get("/api/v1/projects/design-topics/recent").await?).await;
    }
    if request.operation == "intake-scope" {
        let generation = api.session_generation().await?;
        let actor: Value = JavaApi::json(api.get_for_session("/api/v1/me", generation).await?).await?;
        return Ok(json!([api.server_address(), actor["employeeId"]]));
    }
    if request.operation == "interpret-source" {
        return intake::interpret(&api, input).await;
    }
    if matches!(request.operation.as_str(), "design-topic" | "design-consult") {
        return design_topic::handle(&api, identifier(request.id.as_deref())?, &request.operation, input).await;
    }
    if matches!(request.operation.as_str(), "stage-topic" | "stage-topic-ask") {
        return stage_coach::topic::handle(&app, &api, identifier(request.id.as_deref())?, identifier(request.step_id.as_deref())?, &request.operation, input).await;
    }
    if request.operation == "coach-stage" {
        return stage_coach::ask(&api, identifier(request.id.as_deref())?, identifier(request.step_id.as_deref())?, input).await;
    }
    let offset = request.offset.unwrap_or(0).to_string();
    let response = match request.operation.as_str() {
        "templates" => api.get("/api/v1/projects/templates").await?,
        "context" => api.get("/api/v1/projects/context").await?,
        "contract-project-review" | "confirm-contract-project" => {
            let conversation = identifier(request.conversation_id.as_deref())?;
            let turn = identifier(request.request_id.as_deref())?;
            let path = format!("/api/v1/agent/conversations/{conversation}/turns/{turn}/contract-project");
            if request.operation == "contract-project-review" {
                api.get(&path).await?
            } else {
                api.post(&format!("{path}/confirm"), &input).await?
            }
        },
        "contract-progress" => api.get(&format!("/api/v1/projects/by-contract/{}/execution",
            identifier(request.contract_id.as_deref())?)).await?,
        "archive-targets" => api.get_query("/api/v1/projects/contract-archive-targets", &[
            ("contractId", identifier(request.contract_id.as_deref())?)]).await?,
        "owners" => api.get_query("/api/v1/projects/owners", &[
            ("organizationId", request.organization_id.as_deref().unwrap_or("")),
            ("q", request.query.as_deref().unwrap_or(""))]).await?,
        "list" => api.get_query("/api/v1/projects", &[("offset", offset.as_str()), ("limit", "100")]).await?,
        "mine" => api.get_query("/api/v1/me/projects", &[("after", request.after.as_deref().unwrap_or(""))]).await?,
        operation => {
            let path = format!("/api/v1/projects/{}", identifier(request.id.as_deref())?);
            match operation {
                "get" => api.get(&path).await?,
                "save" => api.put(&path, &input).await?,
                "candidates" => api.get_query(&format!("{path}/contract-candidates"), &[("offset", offset.as_str())]).await?,
                "confirm" => api.put(&format!("{path}/contracts/{}", identifier(request.contract_id.as_deref())?), &input).await?,
                "unlink" => {
                    let version = request.version.ok_or_else(|| ApiError::new(400, "需要项目当前版本"))?;
                    api.delete_query(&format!("{path}/contracts/{}", identifier(request.contract_id.as_deref())?), &[("version", version)]).await?
                },
                "knowledge" => match request.contract_id.as_deref() {
                    Some(contract) => api.get_query(&format!("{path}/knowledge-space"), &[
                        ("archiveContract", identifier(Some(contract))?)]).await?,
                    None => api.get(&format!("{path}/knowledge-space")).await?,
                },
                "design-work" => api.get(&format!("{path}/design-work")).await?,
                "design-source" => {
                    let version = request.version.ok_or_else(|| ApiError::new(400, "需要设计文档版本"))?;
                    api.get(&format!("{path}/design-work/documents/{version}")).await?
                }
                "design-save" => api.put(&format!("{path}/design-work/document"), &input).await?,
                "design-suggestions" => api.get(&format!("{path}/design-work/suggestions")).await?,
                "design-confirm" => api.post(&format!("{path}/design-work/confirm"), &input).await?,
                "design-submit" | "design-review" => {
                    let task = design_task_id(request.task_id.as_deref())?;
                    let action = if operation == "design-submit" { "submit" } else { "review" };
                    api.post(&format!("{path}/design-work/tasks/{task}/{action}"), &input).await?
                }
                "governance" => api.get(&format!("{path}/governance")).await?,
                "save-governance-item" => {
                    let item = identifier(request.item_id.as_deref())?;
                    api.put(&format!("{path}/governance/{item}"), &input).await?
                }
                "execution" => api.get(&format!("{path}/execution")).await?,
                "confirm-stage-note" => api.post(&format!("{path}/execution/stages/{}/notes", identifier(request.step_id.as_deref())?), &input).await?,
                "stage-note-receipt" => api.get(&format!("{path}/execution/stages/{}/notes/{}",
                    identifier(request.step_id.as_deref())?, identifier(request.request_id.as_deref())?)).await?,
                "save-execution" => api.put(&format!("{path}/execution"), &input).await?,
                "materials" => api.get(&format!("{path}/materials")).await?,
                "material" => api.get(&format!("{path}/materials/{}", identifier(request.document_id.as_deref())?)).await?,
                "review" => api.get(&format!("{path}/retrospective")).await?,
                "save-review" => api.put(&format!("{path}/retrospective"), &input).await?,
                _ => return Err(ApiError::new(400, "不支持的项目操作")),
            }
        }
    };
    JavaApi::json(response).await
}

#[tauri::command]
pub async fn upload_project_material(api:State<'_,JavaApi>,files:State<'_,crate::contract_attachment::ContractAttachments>,id:String,attachment_id:String,input:Value)->Result<Value,ApiError>{
    let path=format!("/api/v1/projects/{}/materials",identifier(Some(&id))?);
    let attachment=files.take(&attachment_id).await?;
    JavaApi::json(api.post_contract_file(&path,&input,attachment).await?).await
}
#[tauri::command]
pub async fn read_project_material_file(api:State<'_,JavaApi>,id:String,document_id:String)->Result<tauri::ipc::Response,ApiError>{
    let generation=api.session_generation().await?;
    let path=format!("/api/v1/projects/{}/materials/{}/original",identifier(Some(&id))?,identifier(Some(&document_id))?);
    let response=api.get_for_session(&path,generation).await?;
    let bytes=response.bytes().await.map_err(|_|ApiError::new(502,"无法读取项目原件"))?;
    if bytes.len()>20*1024*1024{return Err(ApiError::new(400,"项目原件过大"));}
    api.get_for_session("/api/v1/me",generation).await?;
    Ok(tauri::ipc::Response::new(bytes.to_vec()))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrganizationRequest {
    operation: String,
    kind: Option<String>,
    id: Option<String>,
    input: Option<Value>,
    state: Option<String>,
    category: Option<String>,
    project_id: Option<String>,
    query: Option<String>,
    offset: Option<u32>,
}

#[tauri::command]
pub async fn conversation_organization_request(app: AppHandle, api: State<'_, JavaApi>, request: OrganizationRequest) -> Result<Value, ApiError> {
    if request.operation == "recover-local" { return crate::contract_harness::recover_conversation_index(&app, &api).await; }
    let base = "/api/v1/agent/conversation-organization";
    let offset = request.offset.unwrap_or(0).to_string();
    let response = match request.operation.as_str() {
        "list" => api.get_query(base, &[("offset", offset.as_str()), ("limit", "100")]).await?,
        "history" => {
            let mut query = vec![("offset", offset.as_str()), ("limit", "50"),
                ("state", request.state.as_deref().unwrap_or("ACTIVE")), ("q", request.query.as_deref().unwrap_or(""))];
            if let Some(kind) = request.kind.as_deref() { query.push(("kind", kind)); }
            if let Some(category) = request.category.as_deref() { query.push(("category", category)); }
            if let Some(project) = request.project_id.as_deref() { query.push(("projectId", project)); }
            api.get_query(&format!("{base}/history"), &query).await?
        },
        operation => {
            let kind = request.kind.as_deref().filter(|k| matches!(*k, "GENERAL" | "CONTRACT_DRAFT" | "CONTRACT_FOLLOW_UP"))
                .ok_or_else(|| ApiError::new(400, "会话类型无效"))?;
            let path = format!("{base}/{kind}/{}", identifier(request.id.as_deref())?);
            match operation {
                "read" => api.get(&path).await?,
                "start" => api.post(&format!("{path}/start"), &json!({})).await?,
                "activity" => api.post(&format!("{path}/activity"), &json!({})).await?,
                "save" => api.put(&path, &request.input.unwrap_or(json!({}))).await?,
                _ => return Err(ApiError::new(400, "不支持的对话整理操作")),
            }
        }
    };
    JavaApi::json(response).await
}
