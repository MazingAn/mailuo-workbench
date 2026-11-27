use serde::{Deserialize, Serialize};

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Term {
    pub id: String,
    pub text: String,
    #[serde(default)]
    pub aliases: Vec<String>,
    #[serde(default)]
    pub pronunciations: Vec<String>,
    pub kind: String,
    pub source: String,
    pub entity_id: Option<String>,
    pub organization_id: Option<String>,
    pub version: u64,
}
impl Term {
    pub fn validate(&self, personal: bool) -> Result<(), String> {
        if self.id.is_empty()
            || self.id.len() > 200
            || !self
                .id
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b":_-".contains(&b))
            || self.text.trim().is_empty()
            || self.text.chars().any(char::is_control)
            || self.text.chars().count() > 200
            || self.aliases.len() > 30
            || self.pronunciations.len() > 12
            || self.aliases.iter().any(|v| {
                v.trim().is_empty() || v.chars().any(char::is_control) || v.chars().count() > 200
            })
            || self.pronunciations.iter().any(|v| {
                v.is_empty()
                    || v.len() > 300
                    || !v.chars().all(|c| {
                        c.is_ascii_alphabetic() || c == 'ü' || c == 'Ü' || c == ' ' || c == '\''
                    })
            })
        {
            return Err("词条格式无效".into());
        }
        if !personal
            && (self.source == "personal"
                || !matches!(
                    self.kind.as_str(),
                    "EMPLOYEE" | "CUSTOMER_PERSON" | "CUSTOMER_COMPANY" | "INDUSTRY"
                ))
        {
            return Err("企业词包不能伪造个人词条或未知类型".into());
        }
        if personal != self.id.starts_with("personal:")
            || (personal
                && (self.source != "personal"
                    || self.kind != "PERSONAL"
                    || self.entity_id.is_some()
                    || self.organization_id.is_some()))
        {
            return Err("个人词条不能伪造企业实体".into());
        }
        Ok(())
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncBatch {
    pub cursor: String,
    pub reset: bool,
    pub authorization_version: String,
    pub lease_expires_at: chrono::DateTime<chrono::Utc>,
    pub upserts: Vec<Term>,
    pub deletions: Vec<String>,
}
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Query {
    pub text: String,
    #[serde(default)]
    pub related_term_ids: Vec<String>,
    #[serde(default)]
    pub context_key: String,
    /// 仅录音前准备词包时补充常用身份词，不制造识别后的匹配候选。
    #[serde(default)]
    pub include_hints: bool,
    #[serde(default = "default_limit")]
    pub limit: usize,
}
fn default_limit() -> usize {
    12
}
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Candidate {
    pub term: Term,
    pub match_kind: String,
    pub score: f64,
    pub requires_confirmation: bool,
}
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Feedback {
    pub event_id: String,
    pub term_id: String,
    pub before: String,
    pub after: String,
    pub action: String,
    #[serde(default)]
    pub context_key: String,
}
#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ContextPack {
    pub cursor: Option<String>,
    pub enterprise_lease_valid: bool,
    pub words: Vec<String>,
    pub candidates: Vec<Candidate>,
}
#[derive(Clone, Debug, Default)]
pub struct Usage {
    pub uses: u32,
    pub corrections: u32,
    pub last_at: i64,
    pub contexts: std::collections::HashSet<String>,
    pub examples: Vec<(String, String)>,
}
