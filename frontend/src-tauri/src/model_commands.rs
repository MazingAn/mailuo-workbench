use crate::java_api::{ApiError, JavaApi};
use serde::{Deserialize, Serialize};
use tauri::State;

#[derive(Serialize, Deserialize)]
pub struct ModelMessage {
    role: String,
    content: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    reasoning_content: Option<String>,
}

#[derive(Serialize, Deserialize)]
pub struct ModelInput {
    model: String,
    messages: Vec<ModelMessage>,
    max_tokens: Option<u32>,
}

#[tauri::command]
pub async fn list_company_models(api: State<'_, JavaApi>) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.get("/api/v1/me/models").await?).await
}

#[tauri::command]
pub async fn complete_company_model(api: State<'_, JavaApi>, input: ModelInput) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.post_long("/api/v1/model/chat/completions", &input).await?).await
}

#[tauri::command]
pub async fn read_personal_model_budget(api: State<'_, JavaApi>) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.get("/api/v1/me/model-budget").await?).await
}

#[tauri::command]
pub async fn read_company_model_usage(api: State<'_, JavaApi>, from: String, to: String) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.get_query("/api/v1/admin/models/company-usage", &[("from", from), ("to", to)]).await?).await
}

#[tauri::command]
pub async fn read_model_configuration(api: State<'_, JavaApi>) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.get("/api/v1/admin/models/settings").await?).await
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ModelDiscoveryInput {
    provider_id: String,
    api_key: Option<String>,
}

#[tauri::command]
pub async fn discover_provider_models(
    api: State<'_, JavaApi>,
    input: ModelDiscoveryInput,
) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.post_long("/api/v1/admin/models/discover", &input).await?).await
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ModelSelection {
    provider_id: String,
    model_id: String,
    api_key: Option<String>,
    enabled: bool,
    version: u64,
}

#[tauri::command]
pub async fn save_model_configuration(api: State<'_, JavaApi>, input: ModelSelection) -> Result<(), ApiError> {
    api.post_long("/api/v1/admin/models/subscriptions", &input).await.map(|_| ())
}

#[tauri::command]
pub async fn select_default_model(api: State<'_, JavaApi>, route_id: String) -> Result<(), ApiError> {
    api.put("/api/v1/admin/models/default", &serde_json::json!({ "routeId": route_id })).await.map(|_| ())
}

#[tauri::command]
pub async fn read_employee_model_allowances(api: State<'_, JavaApi>, person_id: String) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.post("/api/v1/admin/models/allowances/list", &serde_json::json!({ "personId": person_id })).await?).await
}

#[tauri::command]
pub async fn save_employee_model_allowance(api: State<'_, JavaApi>, input: serde_json::Value) -> Result<(), ApiError> {
    api.post("/api/v1/admin/models/allowances", &input).await.map(|_| ())
}

