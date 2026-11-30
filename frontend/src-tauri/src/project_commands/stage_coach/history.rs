use super::{json, ApiError, History, Value};
use ring::{hmac, rand::SystemRandom};
use std::sync::LazyLock;

static KEY: LazyLock<Option<hmac::Key>> =
    LazyLock::new(|| hmac::Key::generate(hmac::HMAC_SHA256, &SystemRandom::new()).ok());

fn payload(scope: &str, prompt: &str, answer: &str, next: &str) -> String {
    json!([scope, prompt.trim(), answer, next]).to_string()
}

// The form holds the transcript. The native client needs only its process key to verify what it returned.
pub(super) fn receipt(scope: &str, question: &str, result: &Value) -> Result<String, ApiError> {
    let key = KEY
        .as_ref()
        .ok_or_else(|| ApiError::new(500, "无法建立阶段答复回执"))?;
    let answer = result["answer"].as_str().unwrap_or_default();
    let next = result["nextQuestion"].as_str().unwrap_or_default();
    let tag = hmac::sign(key, payload(scope, question, answer, next).as_bytes());
    Ok(tag.as_ref().iter().map(|b| format!("{b:02x}")).collect())
}

fn verified(key: &hmac::Key, scope: &str, turn: &History) -> Option<Value> {
    let id = turn.history_id.as_deref()?;
    let answer = turn.answer.as_deref()?;
    if turn.context_key != scope || id.len() != 64 || !id.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    let mut tag = [0; 32];
    for (index, byte) in tag.iter_mut().enumerate() {
        *byte = u8::from_str_radix(&id[index * 2..index * 2 + 2], 16).ok()?;
    }
    hmac::verify(
        key,
        payload(scope, &turn.question, answer, &turn.next_question).as_bytes(),
        &tag,
    )
    .ok()?;
    let response = [answer, &turn.next_question]
        .into_iter()
        .filter(|s| !s.is_empty())
        .collect::<Vec<_>>()
        .join("\n");
    Some(json!({"prompt":turn.question,"response":response}))
}

pub(super) fn seed(input: Vec<History>, scope: &str) -> Vec<Value> {
    let Some(key) = KEY.as_ref() else {
        return Vec::new();
    };
    let mut result: Vec<_> = input
        .iter()
        .rev()
        .map_while(|turn| verified(key, scope, turn))
        .collect();
    result.reverse();
    result
}
