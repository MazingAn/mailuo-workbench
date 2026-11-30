use crate::crm_commands::customer_path;
use crate::customer_feedback_commands::Dimension;
use crate::java_api::{ApiError, JavaApi};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use tauri::State;

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct AttributeSection {
    selections: BTreeMap<String, Vec<String>>,
    source: String,
    observed_on: Option<String>,
    observation: Option<String>,
    guidance: Option<String>,
}

#[derive(Deserialize, Serialize)]
pub struct AttributeDraft {
    version: u64,
    sections: BTreeMap<String, AttributeSection>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AttributeProfile {
    person_id: String,
    #[serde(flatten)]
    draft: AttributeDraft,
    updated_by_id: Option<String>,
    updated_by_name: Option<String>,
    updated_at: Option<String>,
}

#[derive(Deserialize, Serialize)]
pub struct AttributeView {
    profile: AttributeProfile,
    dimensions: Vec<Dimension>,
}

#[tauri::command]
pub async fn read_customer_attributes(
    api: State<'_, JavaApi>,
    person_id: String,
) -> Result<AttributeView, ApiError> {
    let path = format!("{}/attributes", customer_path(&person_id)?);
    JavaApi::json(api.get(&path).await?).await
}

#[tauri::command]
pub async fn save_customer_attributes(
    api: State<'_, JavaApi>,
    person_id: String,
    draft: AttributeDraft,
) -> Result<AttributeProfile, ApiError> {
    let path = format!("{}/attributes", customer_path(&person_id)?);
    JavaApi::json(api.put(&path, &draft).await?).await
}
