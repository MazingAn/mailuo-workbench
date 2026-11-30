use crate::java_api::{ApiError, JavaApi};
use std::{collections::HashMap, io::SeekFrom};
use tauri::{ipc::{InvokeBody, Request}, State};
use tokio::{fs::File, io::{AsyncSeekExt, AsyncWriteExt}, sync::Mutex};

#[derive(Default)]
pub struct ContractAttachments(Mutex<HashMap<String, Attachment>>);

pub struct Attachment {
    pub file: File,
    pub generation: u64,
}

impl ContractAttachments {
    pub async fn take(&self, id: &str) -> Result<Attachment, ApiError> {
        let mut attachment = self.0.lock().await.remove(id).ok_or_else(missing_file)?;
        attachment.file.flush().await.map_err(|_| file_error())?;
        attachment.file.seek(SeekFrom::Start(0)).await.map_err(|_| file_error())?;
        Ok(attachment)
    }
}

#[tauri::command]
pub async fn open_contract_attachment(api: State<'_, JavaApi>, files: State<'_, ContractAttachments>, id: String) -> Result<(), ApiError> {
    if id.len() != 36 || !id.bytes().all(|byte| byte.is_ascii_hexdigit() || byte == b'-') {
        return Err(missing_file());
    }
    let generation = api.session_generation().await?;
    let mut uploads = files.0.lock().await;
    if uploads.contains_key(&id) {
        return Err(ApiError::new(409, "合同附件正在上传"));
    }
    let file = tempfile::tempfile().map_err(|_| file_error())?;
    uploads.insert(id, Attachment { file: File::from_std(file), generation });
    Ok(())
}

#[tauri::command]
pub async fn append_contract_attachment(files: State<'_, ContractAttachments>, request: Request<'_>) -> Result<(), ApiError> {
    let id = request.headers().get("x-contract-attachment").and_then(|value| value.to_str().ok())
        .ok_or_else(missing_file)?;
    let InvokeBody::Raw(bytes) = request.body() else {
        return Err(ApiError::new(400, "合同附件传输格式无效"));
    };
    if bytes.is_empty() || bytes.len() > 1024 * 1024 {
        return Err(ApiError::new(400, "合同附件分段长度无效"));
    }
    let mut uploads = files.0.lock().await;
    let attachment = uploads.get_mut(id).ok_or_else(missing_file)?;
    attachment.file.write_all(bytes).await.map_err(|_| file_error())
}

#[tauri::command]
pub async fn close_contract_attachment(files: State<'_, ContractAttachments>, id: String) -> Result<(), ApiError> {
    files.0.lock().await.remove(&id);
    Ok(())
}

fn missing_file() -> ApiError {
    ApiError::new(400, "合同附件已失效，请重新选择文件")
}

fn file_error() -> ApiError {
    ApiError::new(500, "无法准备合同附件，请检查临时目录和磁盘空间")
}
