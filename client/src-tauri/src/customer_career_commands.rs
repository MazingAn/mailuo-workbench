use crate::crm_commands::customer_path;
use crate::java_api::{ApiError, JavaApi};
use serde::{Deserialize, Serialize};
use tauri::State;

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CareerPage<T> {
    items: Vec<T>,
    has_more: bool,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Appointment {
    id: String,
    version: u64,
    unit_name: String,
    department: Option<String>,
    title: String,
    current: bool,
    started_on: Option<String>,
    ended_on: Option<String>,
    managed_scope: Option<String>,
    responsibilities: Option<String>,
    business_scope: Option<String>,
}

#[tauri::command]
pub async fn read_customer_appointments(
    api: State<'_, JavaApi>, person_id: String, offset: u32, limit: u32,
) -> Result<CareerPage<Appointment>, ApiError> {
    let path = format!("{}/career/appointments", customer_path(&person_id)?);
    JavaApi::json(api.get_query(&path, &[("offset", offset), ("limit", limit)]).await?).await
}

#[tauri::command]
pub async fn save_customer_appointment(
    api: State<'_, JavaApi>, person_id: String, appointment: Appointment,
) -> Result<Appointment, ApiError> {
    let path = format!("{}/career/appointments", customer_path(&person_id)?);
    JavaApi::json(api.put(&path, &appointment).await?).await
}

