use crate::java_api::{ApiError, JavaApi};
use serde_json::{json, Value};
use tauri::State;

#[tauri::command]
pub async fn read_work_task(api: State<'_, JavaApi>, id: String) -> Result<Value, ApiError> {
    JavaApi::json(api.get_by_id("/api/v1/tasks", &id).await?).await
}

#[tauri::command]
pub async fn change_work_task(api: State<'_, JavaApi>, operation: String, id: String, version: u64) -> Result<Value, ApiError> {
    let path = match operation.as_str() {
        "complete" => "/api/v1/tasks/complete",
        "expire" => "/api/v1/tasks/expire",
        "archive" => "/api/v1/tasks/archive",
        "delete" => "/api/v1/tasks/delete",
        "restore" => "/api/v1/tasks/restore",
        "reopen" => "/api/v1/tasks/reopen",
        _ => return Err(ApiError::new(400, "待办操作无效")),
    };
    JavaApi::json(api.post(path, &json!({"id":id, "version":version})).await?).await
}

#[tauri::command]
pub async fn read_interview_task_sources(api: State<'_, JavaApi>, task_ids: Vec<String>) -> Result<Value, ApiError> {
    JavaApi::json(api.post("/api/v1/crm/interview-actions/task-sources", &json!({"taskIds":task_ids})).await?).await
}

#[tauri::command]
pub async fn read_contract_task_summaries(api: State<'_, JavaApi>, task_ids: Vec<String>) -> Result<Value, ApiError> {
    JavaApi::json(api.post("/api/v1/contracts/follow-up/task-summaries", &json!({"taskIds":task_ids})).await?).await
}
