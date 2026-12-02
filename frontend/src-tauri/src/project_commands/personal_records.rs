use super::identifier;
use crate::java_api::{ApiError, JavaApi};
use serde_json::Value;

pub(super) async fn handle(
    api: &JavaApi,
    operation: &str,
    id: Option<&str>,
    input: Value,
) -> Result<Value, ApiError> {
    let path = "/api/v1/me/work-records";
    let response = match operation {
        "work-record-week" | "work-record-draft" => {
            let day = input["day"].as_str().ok_or_else(|| ApiError::new(400, "请选择工作日期"))?;
            let endpoint = if operation == "work-record-draft" { format!("{path}/draft") } else { path.to_owned() };
            api.get_query(&endpoint, &[("day", day)]).await?
        }
        "work-record-save" => api.put(&format!("{path}/{}", identifier(id)?), &input).await?,
        _ => return Err(ApiError::new(400, "工作记录操作无效")),
    };
    JavaApi::json(response).await
}
