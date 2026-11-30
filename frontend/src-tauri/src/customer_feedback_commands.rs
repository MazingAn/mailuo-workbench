use crate::crm_commands::customer_path;
use crate::java_api::{ApiError, JavaApi};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use tauri::State;

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Category {
    Work,
    Personal,
    Hospitality,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
enum Source {
    Firsthand,
    CustomerStated,
    Reported,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Draft {
    id: String,
    version: u64,
    category: Category,
    source: Source,
    observed_on: Option<String>,
    observation: String,
    guidance: Option<String>,
    #[serde(default)]
    selections: BTreeMap<String, Vec<String>>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Entry {
    #[serde(flatten)]
    draft: Draft,
    author_id: String,
    author_name: String,
    created_at: String,
    updated_at: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Page {
    items: Vec<Entry>,
    has_more: bool,
}

#[derive(Deserialize, Serialize)]
struct Choice {
    code: String,
    label: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Dimension {
    category: Category,
    code: String,
    label: String,
    prompt: String,
    max_choices: usize,
    options: Vec<Choice>,
}

#[derive(Serialize)]
struct FeedbackQuery {
    #[serde(skip_serializing_if = "Option::is_none")]
    category: Option<Category>,
    offset: u32,
    limit: u32,
}

#[tauri::command]
pub async fn read_customer_feedback(
    api: State<'_, JavaApi>,
    person_id: String,
    category: Option<Category>,
    offset: u32,
    limit: u32,
) -> Result<Page, ApiError> {
    let path = format!("{}/feedback", customer_path(&person_id)?);
    let query = FeedbackQuery {
        category,
        offset,
        limit,
    };
    JavaApi::json(api.get_query(&path, &query).await?).await
}

#[tauri::command]
pub async fn read_customer_feedback_dimensions(
    api: State<'_, JavaApi>,
    person_id: String,
) -> Result<Vec<Dimension>, ApiError> {
    let path = format!("{}/feedback/dimensions", customer_path(&person_id)?);
    JavaApi::json(api.get(&path).await?).await
}
