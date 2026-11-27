use crate::java_api::{ApiError, JavaApi};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use tauri::State;

#[derive(Deserialize, Serialize)]
struct OptionItem {
    id: String,
    name: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct CustomerScope {
    readable: Vec<OptionItem>,
    managed: Vec<OptionItem>,
    importable: Vec<OptionItem>,
    #[serde(default)]
    feedback_readable: Vec<OptionItem>,
    #[serde(default)]
    feedback_writable: Vec<OptionItem>,
    #[serde(default)]
    attributes_readable: Vec<OptionItem>,
    #[serde(default)]
    attributes_writable: Vec<OptionItem>,
}

#[derive(Deserialize, Serialize)]
pub struct UnitNature {
    id: String,
    name: String,
    enabled: bool,
    version: u64,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CrmContext {
    managed_organizations: Vec<OptionItem>,
    readable_organizations: Vec<OptionItem>,
    classifications: Vec<OptionItem>,
    can_configure: bool,
    customer_scopes: BTreeMap<String, CustomerScope>,
    unit_natures: Vec<UnitNature>,
    can_manage_unit_natures: bool,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
enum CustomerType {
    Person,
    Company,
}

#[derive(Deserialize, Serialize)]
struct CustomerRating {
    stars: Option<u8>,
    reason: Option<String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerCard {
    id: String,
    customer_number: Option<String>,
    name: String,
    organization_id: String,
    category_id: Option<String>,
    contact_name: Option<String>,
    phone: Option<String>,
    email: Option<String>,
    notes: Option<String>,
    enabled: bool,
    version: u64,
    #[serde(rename = "type")]
    customer_type: CustomerType,
    company_id: Option<String>,
    #[serde(default)]
    aliases: Vec<String>,
    rating: Option<CustomerRating>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerSearch {
    q: String,
    offset: u32,
    limit: u32,
    #[serde(rename = "type")]
    customer_type: CustomerType,
    #[serde(skip_serializing_if = "Option::is_none")]
    organization_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    company_id: Option<String>,
    #[serde(default)]
    enabled_only: bool,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerPage {
    items: Vec<CustomerCard>,
    has_more: bool,
    company_names: BTreeMap<String, String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
enum CrmPositionCapability {
    CustomerMaintainer,
    CustomerPersonMaintainer,
    CustomerCompanyMaintainer,
    Marketing,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CrmPosition {
    position_id: String,
    position_name: String,
    organization_id: String,
    organization_name: String,
    version: u64,
    capabilities: Vec<CrmPositionCapability>,
}

#[derive(Deserialize, Serialize)]
pub struct PositionUpdate {
    version: u64,
    capabilities: Vec<CrmPositionCapability>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct CustomerImportRow {
    line: u32,
    id: Option<String>,
    name: String,
    company: Option<String>,
    phone: Option<String>,
    email: Option<String>,
    notes: Option<String>,
    aliases: Vec<String>,
    expected_company_id: Option<String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerImportBatch {
    #[serde(rename = "type")]
    customer_type: CustomerType,
    organization_id: String,
    rows: Vec<CustomerImportRow>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerImportResult {
    line: u32,
    name: Option<String>,
    status: String,
    message: String,
    customer_id: Option<String>,
    customer_number: Option<String>,
    company_id: Option<String>,
    company_name: Option<String>,
}

pub(crate) fn customer_path(id: &str) -> Result<String, ApiError> {
    let valid = !id.is_empty()
        && id.len() <= 128
        && id.bytes().all(|byte| byte.is_ascii_alphanumeric() || byte == b'-' || byte == b'_');
    if !valid {
        return Err(ApiError { status: 400, message: "客户编号格式无效".into(), request_id: None });
    }
    Ok(format!("/api/v1/crm/customers/{id}"))
}

#[tauri::command]
pub async fn read_crm_context(api: State<'_, JavaApi>) -> Result<CrmContext, ApiError> {
    JavaApi::json(api.get("/api/v1/crm/context").await?).await
}

#[tauri::command]
pub async fn read_crm_unit_natures(api: State<'_, JavaApi>) -> Result<Vec<UnitNature>, ApiError> {
    let query = [("kind", "CUSTOMER_UNIT_NATURE")];
    JavaApi::json(api.get_query("/api/v1/admin/reference/classifications", &query).await?).await
}

#[tauri::command]
pub async fn save_crm_unit_nature(api: State<'_, JavaApi>, nature: UnitNature) -> Result<(), ApiError> {
    #[derive(Serialize)]
    struct ClassificationUpdate {
        #[serde(flatten)]
        nature: UnitNature,
        kind: &'static str,
    }

    api.post("/api/v1/admin/reference/classifications", &ClassificationUpdate {
        nature,
        kind: "CUSTOMER_UNIT_NATURE",
    }).await.map(|_| ())
}

#[tauri::command]
pub async fn list_crm_customers(api: State<'_, JavaApi>, filters: CustomerSearch) -> Result<CustomerPage, ApiError> {
    JavaApi::json(api.get_query("/api/v1/crm/customers", &filters).await?).await
}

#[tauri::command]
pub async fn read_crm_customer(api: State<'_, JavaApi>, id: String) -> Result<CustomerCard, ApiError> {
    let path = customer_path(&id)?;
    JavaApi::json(api.get(&path).await?).await
}

#[tauri::command]
pub async fn save_crm_customer(api: State<'_, JavaApi>, card: CustomerCard) -> Result<CustomerCard, ApiError> {
    let result = if card.version == 0 {
        api.post("/api/v1/crm/customers", &card).await?
    } else {
        let path = customer_path(&card.id)?;
        api.put(&path, &card).await?
    };
    JavaApi::json(result).await
}

#[tauri::command]
pub async fn read_crm_positions(api: State<'_, JavaApi>) -> Result<Vec<CrmPosition>, ApiError> {
    JavaApi::json(api.get("/api/v1/admin/crm/positions").await?).await
}

#[tauri::command]
pub async fn configure_crm_position(
    api: State<'_, JavaApi>,
    id: String,
    update: PositionUpdate,
) -> Result<CrmPosition, ApiError> {
    let url = api.endpoint_with_segment("/api/v1/admin/crm/positions", &id)?;
    JavaApi::json(api.put_at(url, &update).await?).await
}

#[tauri::command]
pub async fn import_crm_customers(
    api: State<'_, JavaApi>,
    batch: CustomerImportBatch,
    commit: bool,
) -> Result<Vec<CustomerImportResult>, ApiError> {
    let path = if commit { "/api/v1/crm/customers/import" } else { "/api/v1/crm/customers/import/preview" };
    JavaApi::json(api.post(path, &batch).await?).await
}
