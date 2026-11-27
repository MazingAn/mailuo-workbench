use crate::java_api::{ApiError,JavaApi};
use serde::Deserialize;
use serde_json::{json,Value};
use tauri::State;
#[derive(Deserialize)]
#[serde(rename_all="camelCase")]
pub struct Request{operation:String,id:Option<String>,query:Option<String>,customer_id:Option<String>,contract_id:Option<String>,project_id:Option<String>,status:Option<String>,offset:Option<u32>,input:Option<Value>}
fn identifier(id:&str)->Result<&str,ApiError>{if id.is_empty()||id.len()>128||!id.bytes().all(|c|c.is_ascii_alphanumeric()||b"_-".contains(&c)){return Err(ApiError::new(400,"发票资料标识无效"));}Ok(id)}
#[tauri::command]
pub async fn invoice_request(api:State<'_,JavaApi>,request:Request)->Result<Value,ApiError>{
    let response=match request.operation.as_str(){
        "context"=>api.get("/api/v1/invoices/context").await?,
        "preview-links"=>api.post("/api/v1/invoices/link-preview",&request.input.unwrap_or(json!({}))).await?,
        "list"=>{let offset=request.offset.unwrap_or(0).to_string();let mut query=vec![("offset",offset.as_str()),("limit","20"),("q",request.query.as_deref().unwrap_or(""))];if let Some(id)=request.customer_id.as_deref(){query.push(("customerId",identifier(id)?));}if let Some(id)=request.contract_id.as_deref(){query.push(("contractId",identifier(id)?));}if let Some(id)=request.project_id.as_deref(){query.push(("projectId",identifier(id)?));}if let Some(status)=request.status.as_deref(){query.push(("status",status));}api.get_query("/api/v1/invoices",&query).await?},
        operation=>{let path=format!("/api/v1/invoices/{}",identifier(request.id.as_deref().unwrap_or(""))?);match operation{
            "get"=>api.get(&path).await?,"save"=>api.put(&path,&request.input.unwrap_or(json!({}))).await?,"void"=>api.post(&format!("{path}/void"),&request.input.unwrap_or(json!({}))).await?,_=>return Err(ApiError::new(400,"发票操作无效"))}},
    };
    JavaApi::json(response).await
}
#[tauri::command]
pub async fn upload_invoice_attachment(api:State<'_,JavaApi>,files:State<'_,crate::contract_attachment::ContractAttachments>,id:String,version:u64,attachment_id:String,filename:String)->Result<Value,ApiError>{
    let path=format!("/api/v1/invoices/{}/attachments",identifier(&id)?);let file=files.take(&attachment_id).await?;
    JavaApi::json(api.post_contract_file(&path,&json!({"version":version,"filename":filename}),file).await?).await
}
#[tauri::command]
pub async fn read_invoice_attachment(api:State<'_,JavaApi>,id:String,attachment_id:String)->Result<tauri::ipc::Response,ApiError>{
    let generation=api.session_generation().await?;let path=format!("/api/v1/invoices/{}/attachments/{}",identifier(&id)?,identifier(&attachment_id)?);let response=api.get_for_session(&path,generation).await?;
    let bytes=response.bytes().await.map_err(|_|ApiError::new(502,"读取发票原件失败"))?;if bytes.len()>20*1024*1024{return Err(ApiError::new(400,"发票原件超过20MB"));}api.get_for_session("/api/v1/me",generation).await?;Ok(tauri::ipc::Response::new(bytes.to_vec()))
}
