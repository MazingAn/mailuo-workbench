use crate::java_api::{ApiError, JavaApi};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use tauri::State;

#[derive(Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Lane {
    Mine,
    Inbox,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "UPPERCASE")]
pub enum Decision {
    Approve,
    Return,
}

#[derive(Deserialize, Serialize)]
pub struct Choice {
    decision: Decision,
    reason: Option<String>,
}

#[tauri::command]
pub async fn list_approvals(
    api: State<'_, JavaApi>,
    lane: Lane,
    offset: u32,
    limit: u32,
) -> Result<Value, ApiError> {
    let path = match lane {
        Lane::Mine => "/api/v1/me/approvals",
        Lane::Inbox => "/api/v1/approvals/inbox",
    };
    JavaApi::json(
        api.get_query(path, &[("offset", offset), ("limit", limit)])
            .await?,
    )
    .await
}

#[tauri::command]
pub async fn read_approval(api: State<'_, JavaApi>, id: String) -> Result<Value, ApiError> {
    JavaApi::json(api.get_by_id("/api/v1/approvals", &id).await?).await
}

#[tauri::command]
pub async fn decide_approval(
    api: State<'_, JavaApi>,
    id: String,
    choice: Choice,
) -> Result<Value, ApiError> {
    let resource = api.endpoint_with_segment("/api/v1/approvals", &id)?;
    let path = format!("{}/decision", resource.path());
    JavaApi::json(api.post(&path, &choice).await?).await
}

#[tauri::command]
pub async fn office_chat_action(
    api: State<'_, JavaApi>,
    conversation_id: String,
    turn_id: String,
    confirmation: Option<Value>,
) -> Result<Value, ApiError> {
    let generation = api.session_generation().await?;
    let chat = api.endpoint_with_segment("/api/v1/agent/conversations", &conversation_id)?;
    let turn = api.endpoint_with_segment(&format!("{}/turns", chat.path()), &turn_id)?;
    let path = format!("{}/office-request", turn.path());
    let response = match confirmation {
        Some(input) => {
            api.post_long_for_session(&format!("{path}/confirm"), &input, generation)
                .await?
        }
        None => api.get_for_session(&path, generation).await?,
    };
    JavaApi::json(response).await
}
