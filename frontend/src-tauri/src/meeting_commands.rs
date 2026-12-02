use crate::java_api::{ApiError, JavaApi};
use serde_json::Value;
use tauri::State;

const ROOT: &str = "/api/v1/meetings";

#[tauri::command]
pub async fn meeting_workspace(
    api: State<'_, JavaApi>,
    operation: String,
    id: Option<String>,
    query: Option<String>,
    from: Option<String>,
    to: Option<String>,
    offset: Option<u32>,
    input: Option<Value>,
) -> Result<Value, ApiError> {
    let session = api.session_generation().await?;
    let body = input.unwrap_or_else(|| serde_json::json!({}));
    let response = match operation.as_str() {
        "budget" => api.get_for_session(&format!("{ROOT}/budget"), session).await?,
        "budget-update" => api.put_for_session(&format!("{ROOT}/budget"), &body, session).await?,
        "task-source" => {
            api.get_with_query_for_session(
                &format!("{ROOT}/task-source"),
                &[("taskId", id.as_deref().unwrap_or(""))],
                session,
            )
            .await?
        }
        "my-minutes" => api.get_for_session(&format!("{ROOT}/my-minutes"), session).await?,
        "list" => {
            api.get_with_query_for_session(
                ROOT,
                &[
                    ("offset", &offset.unwrap_or(0).to_string()),
                    ("limit", "30"),
                ],
                session,
            )
            .await?
        }
        "calendar" => {
            api.get_with_query_for_session(
                &format!("{ROOT}/calendar"),
                &[
                    ("from", from.as_deref().unwrap_or("")),
                    ("to", to.as_deref().unwrap_or("")),
                ],
                session,
            )
            .await?
        }
        "calendar-add" => {
            api.post_long_for_session(&format!("{ROOT}/calendar"), &body, session)
                .await?
        }
        "calendar-remove" => {
            let key = valid_id(id.as_deref())?;
            let response = api.delete(&format!("{ROOT}/calendar/{key}")).await?;
            if !response.status().is_success() {
                return JavaApi::json(response).await;
            }
            return Ok(Value::Null);
        }
        "participants" => {
            api.get_with_query_for_session(
                &format!("{ROOT}/participants"),
                &[("q", query.as_deref().unwrap_or(""))],
                session,
            )
            .await?
        }
        "plan" => {
            api.post_long_for_session(&format!("{ROOT}/plan"), &body, session)
                .await?
        }
        "create" => api.post_long_for_session(ROOT, &body, session).await?,
        "transcribe" => {
            let id = valid_id(id.as_deref())?;
            api.post_long_for_session(&format!("{ROOT}/{id}/transcribe"), &body, session)
                .await?
        }
        "detail" | "segments" | "speaker-bindings" | "highlights" | "insights" | "minutes" | "confirm" => {
            let id = valid_id(id.as_deref())?;
            if operation == "detail" {
                api.get_for_session(&format!("{ROOT}/{id}"), session)
                    .await?
            } else {
                api.post_long_for_session(&format!("{ROOT}/{id}/{operation}"), &body, session)
                    .await?
            }
        }
        _ => return Err(ApiError::new(400, "会议操作无效")),
    };
    JavaApi::json(response).await
}

fn valid_id(id: Option<&str>) -> Result<&str, ApiError> {
    id.filter(|value| {
        !value.is_empty()
            && value.len() <= 128
            && value
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    })
    .ok_or_else(|| ApiError::new(400, "会议或日历记录标识无效"))
}
