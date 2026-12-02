use crate::java_api::{ApiError, JavaApi};
use serde_json::Value;
use tauri::State;
mod draft;

#[tauri::command]
pub async fn draft_office_request(
    api: State<'_, JavaApi>,
    source: String,
) -> Result<Value, ApiError> {
    draft::prepare(&api, &source).await
}

#[tauri::command]
pub async fn submit_office_request(
    api: State<'_, JavaApi>,
    input: Value,
) -> Result<Value, ApiError> {
    let generation = api.session_generation().await?;
    let path = "/api/v1/sops/employee.office-request/versions/1/runs";
    JavaApi::json(api.post_long_for_session(path, &input, generation).await?).await
}

#[tauri::command]
pub async fn read_office_receipt(
    api: State<'_, JavaApi>,
    approval_id: String,
) -> Result<Value, ApiError> {
    let id =
        uuid::Uuid::parse_str(&approval_id).map_err(|_| ApiError::new(400, "审批单编号无效"))?;
    let generation = api.session_generation().await?;
    JavaApi::json(
        api.get_for_session(
            &format!("/api/v1/approvals/{id}/office-receipt"),
            generation,
        )
        .await?,
    )
    .await
}
