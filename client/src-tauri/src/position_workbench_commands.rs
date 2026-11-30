use crate::java_api::{ApiError, JavaApi};
use serde_json::{json, Value};
use tauri::State;

fn nested(api: &JavaApi, base: &str, id: &str, suffix: &str) -> Result<String, ApiError> {
    let url = api.endpoint_with_segment(base, id)?;
    Ok(format!("{}/{}", url.path(), suffix))
}

#[tauri::command]
pub async fn my_position_workbench(api: State<'_, JavaApi>) -> Result<Value, ApiError> {
    JavaApi::json(api.get("/api/v1/me/workbench").await?).await
}

#[tauri::command]
pub async fn position_workbench_configuration(api: State<'_, JavaApi>, position_id: String) -> Result<Value, ApiError> {
    let path = nested(&api, "/api/v1/admin/positions", &position_id, "workbench")?;
    JavaApi::json(api.get(&path).await?).await
}

#[tauri::command]
pub async fn save_position_workbench(api: State<'_, JavaApi>, position_id: String, input: Value) -> Result<Value, ApiError> {
    let path = nested(&api, "/api/v1/admin/positions", &position_id, "workbench")?;
    JavaApi::json(api.put(&path, &input).await?).await
}

#[tauri::command]
pub async fn my_market_customers(api: State<'_, JavaApi>, query: String, offset: usize) -> Result<Value, ApiError> {
    JavaApi::json(api.get_query("/api/v1/crm/me/market-customers", &json!({"q":query,"offset":offset,"limit":20})).await?).await
}

#[tauri::command]
pub async fn my_customer_follow_ups(api: State<'_, JavaApi>, customer_id: String, page: usize) -> Result<Value, ApiError> {
    let path = nested(&api, "/api/v1/crm/me/market-customers", &customer_id, "follow-ups")?;
    JavaApi::json(api.get_query(&path, &json!({"page":page,"size":20})).await?).await
}

#[tauri::command]
pub async fn record_my_customer_follow_up(api: State<'_, JavaApi>, customer_id: String, input: Value) -> Result<Value, ApiError> {
    let path = nested(&api, "/api/v1/crm/me/market-customers", &customer_id, "follow-ups")?;
    JavaApi::json(api.post(&path, &input).await?).await
}
