use crate::{contract_harness::general_reply, java_api::{ApiError, JavaApi}};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tauri::{State,ipc::Channel};
use crate::reply_stream::{ReplySink,ReplyEvent};
use crate::contract_attachment::ContractAttachments;

#[tauri::command]
pub async fn preview_chat_attachment(api: State<'_, JavaApi>, files: State<'_, ContractAttachments>, filename: String, attachment_id: String) -> Result<Value, ApiError> {
    let attachment = files.take(&attachment_id).await?;
    JavaApi::json(api.post_contract_file("/api/v1/agent/attachments/preview", &json!({"filename":filename}), attachment).await?).await
}

const CONVERSATIONS: &str = "/api/v1/agent/conversations";
const PROJECT_CONTRACT_AMOUNT: &str = "PROJECT_CONTRACT_AMOUNT";

fn conversation_path(id: &str) -> Result<String, ApiError> {
    if id.len() != 36 || !id.bytes().enumerate().all(|(i, b)| match i {
        8 | 13 | 18 | 23 => b == b'-',
        _ => b.is_ascii_digit() || (b'a'..=b'f').contains(&b),
    }) { return Err(ApiError::new(404, "对话不存在")); }
    Ok(format!("{CONVERSATIONS}/{id}"))
}

async fn general_conversation(api: &JavaApi, path: &str, generation: u64) -> Result<Value, ApiError> {
    let mut item: Value = JavaApi::json(api.get_for_session(path, generation).await?).await?;
    let turns = item["turns"].as_array().ok_or_else(|| ApiError::new(502, "工作站未返回对话记录"))?;
    if turns.iter().any(|turn| !turn["sopId"].is_null()) {
        return Err(ApiError::new(409, "请从对应业务入口打开此对话"));
    }
    item["turns"]=json!(crate::resource_commands::filter_turns(api,item["turns"].as_array().unwrap(),generation).await?);
    Ok(item)
}

#[tauri::command]
pub async fn list_general_conversations(api: State<'_, JavaApi>) -> Result<Value, ApiError> {
    JavaApi::json(api.get_query(CONVERSATIONS, &[("generalOnly", "true")]).await?).await
}

#[tauri::command]
pub async fn create_general_conversation(api: State<'_, JavaApi>, title: String) -> Result<Value, ApiError> {
    JavaApi::json(api.post(CONVERSATIONS, &json!({ "title": title })).await?).await
}

#[tauri::command]
pub async fn read_general_conversation(api: State<'_, JavaApi>, id: String) -> Result<Value, ApiError> {
    let generation = api.session_generation().await?;
    general_conversation(&api, &conversation_path(&id)?, generation).await
}

#[tauri::command]
pub async fn ask_general_conversation(app:tauri::AppHandle,api: State<'_, JavaApi>, id: String, prompt: String, references: Option<Vec<Value>>, progress:Channel<ReplyEvent>) -> Result<Value, ApiError> {
    let prompt = prompt.trim();
    if prompt.is_empty() || prompt.encode_utf16().count() > 16000 {
        return Err(ApiError::new(400, "请输入 1 至 16000 个字符"));
    }
    let generation = api.session_generation().await?;
    let mut sink=ReplySink::new(Some(progress),false);sink.status("preparing")?;
    let path = conversation_path(&id)?;
    let references = references.unwrap_or_default();
    let plan: Value = JavaApi::json(api.post_long_for_session(&format!("{path}/general-turn/prepare"),
        &json!({"prompt":prompt,"references":references}), generation).await?).await?;
    match plan["mode"].as_str() {
        Some("PUBLISH") => {
            let turn_id = plan["turnId"].as_str().filter(|id| conversation_path(id).is_ok())
                .ok_or_else(|| ApiError::new(502, "工作站未返回有效的查询轮次"))?;
            sink.status("tools")?;
            let turn: Value = JavaApi::json(api.post_long_for_session(
                &format!("{path}/general-turn/{turn_id}/finalize"), &json!({}), generation).await?).await?;
            if turn["id"] != turn_id || turn["response"].as_str().is_none_or(str::is_empty) {
                return Err(ApiError::new(502, "工作站未返回已核验的查询结果"));
            }
            if api.session_generation().await? != generation {
                return Err(ApiError::new(401, "登录会话已切换"));
            }
            sink.finish()?;
            return Ok(json!({"response":turn["response"],"committedTurn":turn}));
        }
        Some("HARNESS") => {}
        _ => return Err(ApiError::new(502, "工作站未返回有效的对话处理方式")),
    }
    let item = general_conversation(&api, &path, generation).await?;
    let model: Value = JavaApi::json(api.get_for_session("/api/v1/me/models/default", generation).await?).await?;
    let route = model["id"].as_str().ok_or_else(|| ApiError::new(502, "工作站未返回默认模型"))?;
    let context=crate::resource_commands::resolve_question(&app,&api,prompt,references.into_iter().filter(|reference|reference["kind"]!=PROJECT_CONTRACT_AMOUNT).collect(),generation).await?;
    let turns: Vec<_> = item["turns"].as_array().unwrap().iter().filter(|turn|
        !turn["references"].as_array().into_iter().flatten().any(|reference|reference["kind"]==PROJECT_CONTRACT_AMOUNT)
    ).cloned().collect();
    let (response,refs) = general_reply(&api, route, prompt, &turns, generation, &context,&mut sink).await?;
    crate::resource_commands::require_available(&api,&refs,generation).await?;
    sink.finish()?;Ok(json!({ "response": response, "modelId": route,"references":refs }))
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GeneralTurn {
    id: String,
    prompt: String,
    response: String,
    model_id: String,
    references: Option<Vec<Value>>,
}

#[tauri::command]
pub async fn append_general_turn(api: State<'_, JavaApi>, id: String, turn: GeneralTurn) -> Result<Value, ApiError> {
    let path = format!("{}/turns", conversation_path(&id)?);
    JavaApi::json(api.post_long(&path, &turn).await?).await
}
