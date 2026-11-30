use crate::java_api::{ApiError, JavaApi};
use serde::{Deserialize, Serialize};
use tauri::State;

#[derive(Deserialize, Serialize)]
pub struct AccessRole {
    id: String,
    name: String,
    permissions: Vec<String>,
    enabled: bool,
    version: u64,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
enum GrantScope {
    All,
    #[serde(rename = "SELF")]
    SelfOnly,
    Department,
    Descendants,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GrantInput {
    person_id: String,
    role_id: String,
    scope: GrantScope,
    organization_ids: Vec<String>,
    effective_until: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    request_id: Option<String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AccessGrant {
    id: String,
    created_by: String,
    #[serde(flatten)]
    input: GrantInput,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PersonId {
    person_id: String,
}

#[derive(Deserialize, Serialize)]
pub struct GrantId {
    id: String,
}

#[derive(Deserialize, Serialize)]
pub struct PermissionModule {
    id: String,
    name: String,
    permissions: Vec<PermissionDefinition>,
}

#[derive(Deserialize, Serialize)]
struct PermissionDefinition {
    code: String,
    name: String,
}

#[derive(Deserialize, Serialize)]
pub struct ContractVerificationOptions {
    contracts: Vec<ContractTarget>,
    operations: Vec<ContractOperation>,
    parts: Vec<ContractPart>,
}

#[derive(Deserialize, Serialize)]
struct ContractTarget {
    id: String,
    number: String,
    title: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct ContractOperation {
    id: String,
    name: String,
    part_id: String,
}

#[derive(Deserialize, Serialize)]
struct ContractPart {
    id: String,
    name: String,
    fields: Vec<String>,
    labels: Vec<String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ContractCheck {
    person_id: String,
    contract_id: String,
    operation: String,
}

#[derive(Deserialize, Serialize)]
pub struct ContractVerification {
    status: String,
    reason: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
enum LabelSubjectType {
    Person,
    Department,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LabelSubject {
    subject_type: LabelSubjectType,
    subject_id: String,
}

#[derive(Deserialize, Serialize)]
pub struct LabelUpdate {
    version: u64,
    labels: Vec<String>,
}

#[derive(Deserialize, Serialize)]
pub struct LabelAssignment {
    #[serde(flatten)]
    subject: LabelSubject,
    #[serde(flatten)]
    update: LabelUpdate,
}

#[tauri::command]
pub async fn read_content_label_assignment(
    api: State<'_, JavaApi>,
    subject: LabelSubject,
) -> Result<LabelAssignment, ApiError> {
    JavaApi::json(api.get_query("/api/v1/admin/content-labels", &subject).await?).await
}

#[tauri::command]
pub async fn save_content_label_assignment(
    api: State<'_, JavaApi>,
    subject: LabelSubject,
    update: LabelUpdate,
) -> Result<LabelAssignment, ApiError> {
    JavaApi::json(api.put_query("/api/v1/admin/content-labels", &subject, &update).await?).await
}

#[tauri::command]
pub async fn read_access_roles(api: State<'_, JavaApi>) -> Result<Vec<AccessRole>, ApiError> {
    JavaApi::json(api.get("/api/v1/admin/access/roles").await?).await
}

#[tauri::command]
pub async fn read_access_actions(api: State<'_, JavaApi>) -> Result<Vec<String>, ApiError> {
    JavaApi::json(api.get("/api/v1/admin/access/actions").await?).await
}

#[tauri::command]
pub async fn read_permission_modules(
    api: State<'_, JavaApi>,
) -> Result<Vec<PermissionModule>, ApiError> {
    JavaApi::json(api.get("/api/v1/admin/access/modules").await?).await
}

#[tauri::command]
pub async fn read_contract_verification_options(
    api: State<'_, JavaApi>,
    offset: u32,
) -> Result<ContractVerificationOptions, ApiError> {
    let query = [("offset", offset), ("limit", 50)];
    JavaApi::json(
        api.get_query("/api/v1/admin/access/contracts", &query)
            .await?,
    )
    .await
}

#[tauri::command]
pub async fn verify_contract_access(
    api: State<'_, JavaApi>,
    input: ContractCheck,
) -> Result<ContractVerification, ApiError> {
    JavaApi::json(
        api.post("/api/v1/admin/access/contracts/verify", &input)
            .await?,
    )
    .await
}

#[tauri::command]
pub async fn save_access_role(api: State<'_, JavaApi>, role: AccessRole) -> Result<(), ApiError> {
    api.post("/api/v1/admin/access/roles", &role)
        .await
        .map(|_| ())
}

#[tauri::command]
pub async fn read_access_grants(
    api: State<'_, JavaApi>,
    input: PersonId,
) -> Result<Vec<AccessGrant>, ApiError> {
    JavaApi::json(api.post("/api/v1/admin/access/grants/list", &input).await?).await
}

#[tauri::command]
pub async fn create_access_grant(
    api: State<'_, JavaApi>,
    input: GrantInput,
) -> Result<GrantId, ApiError> {
    JavaApi::json(api.post("/api/v1/admin/access/grants", &input).await?).await
}

#[tauri::command]
pub async fn revoke_access_grant(api: State<'_, JavaApi>, input: GrantId) -> Result<(), ApiError> {
    api.post("/api/v1/admin/access/grants/revoke", &input)
        .await
        .map(|_| ())
}
