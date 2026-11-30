use crate::java_api::{ApiError,JavaApi};
use serde::Deserialize;
use serde_json::{json,Value};
use tauri::State;

#[derive(Deserialize)]
#[serde(rename_all="camelCase")]
pub struct Request{operation:String,id:String,query:Option<String>,page:Option<u32>,item_id:Option<String>,input:Option<Value>}
#[tauri::command]
pub async fn customer_relationship_request(api:State<'_,JavaApi>,request:Request)->Result<Value,ApiError>{
    if request.id.is_empty()||request.id.len()>128||!request.id.bytes().all(|c|c.is_ascii_alphanumeric()||b"_-".contains(&c)){return Err(ApiError::new(400,"客户标识无效"));}
    let path=format!("/api/v1/crm/customers/{}",request.id);
    let item_id = || request.item_id.as_deref().filter(|s|!s.is_empty() && s.len()<=128 && s.bytes().all(|c|c.is_ascii_alphanumeric()||b"_-".contains(&c))).ok_or_else(||ApiError::new(400,"业务记录标识无效"));
    let response=match request.operation.as_str(){
        "confirm-interview"=>api.post_long(&format!("{path}/interview-actions/confirm"),&request.input.unwrap_or(json!({}))).await?,
        "interview-receipt"=>api.get(&format!("{path}/interview-actions/{}",item_id()?)).await?,
        "interview"=>api.get(&format!("{path}/follow-ups/{}",item_id()?)).await?,
        "interview-links"=>api.get(&format!("{path}/follow-ups/{}/receipt",item_id()?)).await?,
        "task"=>api.get(&format!("/api/v1/tasks/{}",item_id()?)).await?,
        "graph"=>api.get(&format!("{path}/relationships")).await?,
        "assignees"=>api.get_query(&format!("{path}/assignees"),&[("q",request.query.as_deref().unwrap_or(""))]).await?,
        "replace"=>api.put(&format!("{path}/relationships"),&request.input.unwrap_or(json!({}))).await?,
        "history"=>{let page=request.page.unwrap_or(0).to_string();api.get_query(&format!("{path}/follow-ups"),&[("page",page.as_str()),("size","20")]).await?},
        "record"=>api.post(&format!("{path}/follow-ups"),&request.input.unwrap_or(json!({}))).await?,
        _=>return Err(ApiError::new(400,"客户关系操作无效")),
    };
    if response.status()==reqwest::StatusCode::NO_CONTENT {return Ok(Value::Null)}
    JavaApi::json(response).await
}
