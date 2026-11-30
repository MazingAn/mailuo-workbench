use crate::{
    contracts::EmployeeProfile,
    java_api::{ApiError, JavaApi},
};
use serde::{Deserialize, Serialize};
use tauri::State;

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProfileInput {
    id: String,
    display_name: String,
    profile: EmployeeProfile,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AccountInput {
    person_id: String,
    username: String,
    password: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AccountRename {
    person_id: String,
    username: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AccountStatus {
    person_id: String,
    enabled: bool,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PasswordReset {
    person_id: String,
    password: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AppointmentRevision {
    person_id: String,
    position_id: String,
    effective_from: String,
    new_position_id: String,
    new_effective_from: String,
    new_effective_until: Option<String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PersonId {
    person_id: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OffboardingPreview {
    plan_version: String,
    account_enabled: bool,
    appointment_count: u64,
    future_appointment_count: u64,
    tasks: Vec<OffboardingTask>,
    recipients: Vec<Recipient>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct OffboardingTask {
    id: String,
    title: String,
    organization_id: String,
    version: u64,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct Recipient {
    id: String,
    display_name: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OffboardingRequest {
    person_id: String,
    plan_version: String,
    transfers: Vec<TaskTransfer>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct TaskTransfer {
    task_id: String,
    version: u64,
    recipient_id: String,
}

#[tauri::command]
pub async fn save_employee_profile(
    api: State<'_, JavaApi>,
    input: ProfileInput,
    editing: bool,
) -> Result<(), ApiError> {
    let path = if editing {
        "/api/v1/admin/people/update"
    } else {
        "/api/v1/admin/people"
    };
    api.post(path, &input).await.map(|_| ())
}

#[tauri::command]
pub async fn open_employee_account(
    api: State<'_, JavaApi>,
    input: AccountInput,
) -> Result<(), ApiError> {
    api.post("/api/v1/admin/accounts", &input).await.map(|_| ())
}

#[tauri::command]
pub async fn rename_employee_account(
    api: State<'_, JavaApi>,
    input: AccountRename,
) -> Result<(), ApiError> {
    api.post("/api/v1/admin/accounts/update", &input)
        .await
        .map(|_| ())
}

#[tauri::command]
pub async fn set_employee_account_enabled(
    api: State<'_, JavaApi>,
    input: AccountStatus,
) -> Result<(), ApiError> {
    api.post("/api/v1/admin/accounts/status", &input)
        .await
        .map(|_| ())
}

#[tauri::command]
pub async fn reset_employee_password(
    api: State<'_, JavaApi>,
    input: PasswordReset,
) -> Result<(), ApiError> {
    api.post("/api/v1/admin/accounts/password", &input)
        .await
        .map(|_| ())
}

#[tauri::command]
pub async fn revise_appointment(
    api: State<'_, JavaApi>,
    input: AppointmentRevision,
) -> Result<(), ApiError> {
    api.post("/api/v1/admin/appointments/update", &input)
        .await
        .map(|_| ())
}

#[tauri::command]
pub async fn preview_offboarding(
    api: State<'_, JavaApi>,
    input: PersonId,
) -> Result<OffboardingPreview, ApiError> {
    JavaApi::json(
        api.post("/api/v1/admin/people/offboard/preview", &input)
            .await?,
    )
    .await
}

#[tauri::command]
pub async fn confirm_offboarding(
    api: State<'_, JavaApi>,
    input: OffboardingRequest,
) -> Result<(), ApiError> {
    api.post("/api/v1/admin/people/offboard", &input)
        .await
        .map(|_| ())
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProfileImportRow {
    line: u32,
    #[serde(flatten)]
    profile: ProfileInput,
}

#[tauri::command]
pub async fn import_employee_profiles(
    api: State<'_, JavaApi>, rows: Vec<ProfileImportRow>, commit: bool,
) -> Result<serde_json::Value, ApiError> {
    let path = if commit { "/api/v1/admin/people/import" } else { "/api/v1/admin/people/import/preview" };
    JavaApi::json(api.post(path, &serde_json::json!({ "rows": rows })).await?).await
}
