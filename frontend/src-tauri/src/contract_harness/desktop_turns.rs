use super::{read_frame, send_frame, worker_error, Frame, Worker};
use crate::java_api::{ApiError, JavaApi};
use serde::Deserialize;
use serde_json::{json, Value};
use tokio::sync::Mutex;

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Selection {
    pub turn_id: String,
    pub value: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct PendingAction {
    pub turn_id: String,
    pub action: String,
    pub value: Option<String>,
}

pub(crate) async fn interpret_pending(api: &JavaApi, session: &str, generation: u64, prompt: &str, pending: &Value) -> Result<PendingAction, ApiError> {
    let route: Value = JavaApi::json(api.get_for_session("/api/v1/me/models/default", generation).await?).await?;
    let model = route["id"].as_str().ok_or_else(worker_error)?;
    let mut worker = Worker::start()?;
    send_frame(&mut worker.writer, json!({"type":"interpret-pending","session":session,
        "model":model,"input":prompt,"pending":pending})).await?;
    let Frame::ConversationModel { messages, tools, .. } = read_frame(&mut worker.reader).await? else { return Err(worker_error()) };
    if !tools.is_empty() || messages.len()!=2 || messages[0]["role"]!="system" || messages[1]["role"]!="user" {
        return Err(worker_error());
    }
    let body = json!({"model":model,"messages":messages,"max_tokens":256});
    let result: Value = JavaApi::json(api.post_long_for_session("/api/v1/model/pending-interpretation/completions", &body, generation).await?).await?;
    let choice = &result["choices"][0];
    let text = choice["message"]["content"].as_str().filter(|s| !s.trim().is_empty()).ok_or_else(worker_error)?;
    if choice["finish_reason"] != "stop" { return Err(ApiError::new(502,"模型未完整返回待答项的判断，请选择选项或重试")); }
    send_frame(&mut worker.writer, json!({"type":"model-result","text":text})).await?;
    let Frame::PendingInterpretation { decision } = read_frame(&mut worker.reader).await? else { return Err(worker_error()) };
    if pending["turnId"] != decision.turn_id || !matches!(decision.action.as_str(), "SELECT" | "CANCEL" | "CLARIFY" | "NEW") {
        return Err(worker_error());
    }
    worker.finish().await;
    Ok(decision)
}

/// An explicit option click must still refer to the open question and the model must
/// select that same value. Typed replies may also cancel, clarify or start a new subject.
pub(crate) async fn resolve_pending(api: &JavaApi, session: &str, generation: u64, prompt: &str,
    descriptor: &Value, expected: Option<&str>) -> Result<Option<PendingAction>, ApiError> {
    let changed = || ApiError::new(409, "待确认选项已更新，请重新打开当前对话");
    if descriptor.is_null() {
        return if expected.is_some() { Err(changed()) } else { Ok(None) };
    }
    let clicked = if let Some(id) = expected {
        let choice = preprocess(session, prompt, descriptor).await?.ok_or_else(changed)?;
        if choice.turn_id != id { return Err(changed()); }
        Some(choice.value)
    } else { None };
    let decision = interpret_pending(api, session, generation, prompt, descriptor).await?;
    if clicked.as_ref().is_some_and(|value| decision.action != "SELECT" || decision.value.as_ref() != Some(value)) {
        return Err(ApiError::new(422, "模型未确认本次选择，请重试或补充说明。"));
    }
    Ok(Some(decision))
}

/// A stale workstation may return a local plan without issuing a model challenge.
/// Keep it out of both the publication and delegated execution paths.
pub(crate) fn require_intent(reviewed: bool) -> Result<(), ApiError> {
    if reviewed { Ok(()) } else { Err(ApiError::new(502, "本轮未取得完整的模型意图判断，请重试。")) }
}

pub(crate) fn completed_intent(submission: &Value) -> bool {
    submission["finishReason"] == "stop" && submission["content"].as_str().is_some_and(|s| !s.trim().is_empty())
}

// A worker creates and disposes a new Cordis Context for every frame. Reuse its
// executable for short projections only. A cancelled exchange drops its child
// and pipe together; no unread response can be consumed by the next employee.
static PROJECTIONS: Mutex<Option<Worker>> = Mutex::const_new(None);

pub(crate) async fn restore(session: &str, turns: &mut [Value]) -> Result<(), ApiError> {
    let history: Vec<_> = turns.iter().map(|t| json!({"id":t["id"], "prompt":t["prompt"],
        "response":t["response"],"modelId":t["modelId"],"createdAt":t["createdAt"]})).collect();
    let mut worker = Worker::start()?;
    send_frame(&mut worker.writer,json!({"type":"restore-conversation","session":session,"history":history})).await?;
    for turn in turns.iter_mut() {
        // The API permits up to 100k UTF-16 units in a reply; even fully escaped
        // control characters must fit alongside a 16k prompt and event envelopes.
        let Frame::RestoredTurn{id,events} = super::read_frame_bounded(&mut worker.reader, 1024*1024).await? else {return Err(worker_error())};
        if turn["id"] != id {return Err(worker_error())}
        turn["sessionEvents"] = json!(events);
    }
    let Frame::SessionRestored{session:restored,count} = read_frame(&mut worker.reader).await? else {return Err(worker_error())};
    if restored != session || count != turns.len() {return Err(worker_error())}
    worker.finish().await;
    Ok(())
}

async fn exchange(input: Value) -> Result<Frame, ApiError> {
    let mut slot = PROJECTIONS.lock().await;
    let mut worker = match slot.take() {
        Some(worker) if worker.child.id().is_some() => worker,
        _ => Worker::start()?,
    };
    send_frame(&mut worker.writer, input).await?;
    let frame = read_frame(&mut worker.reader).await?;
    if matches!(frame, Frame::Error) { return Err(worker_error()); }
    *slot = Some(worker);
    Ok(frame)
}

pub(crate) async fn preprocess(session: &str, prompt: &str, pending: &Value) -> Result<Option<Selection>, ApiError> {
    let frame = exchange(json!({"type":"preprocess-pending","session":session,"prompt":prompt,"pending":pending})).await?;
    let Frame::PendingDecision { selection } = frame else { return Err(worker_error()) };
    if let Some(pick) = &selection {
        if pending["turnId"] != pick.turn_id || !pending["choices"].as_array()
            .is_some_and(|choices| choices.iter().any(|c| c["value"] == pick.value)) {
            return Err(worker_error());
        }
    }
    Ok(selection)
}

pub(crate) async fn project(session: &str, turn: &Value, pending: &Value) -> Result<Value, ApiError> {
    let receipt = json!({"id":turn["id"],"response":turn["response"],"awaitingCapability":turn["awaitingCapability"]});
    let frame = exchange(json!({"type":"project-published","session":session,"turn":receipt,"pending":pending})).await?;
    let Frame::PublishedProjection { projection } = frame else { return Err(worker_error()) };
    if projection["turnId"] != turn["id"] || projection["answer"] != turn["response"] || projection["origin"] != "workstation" {
        return Err(worker_error());
    }
    Ok(projection)
}

// The workstation offers only the current authorized catalog and context.
// DSH drives inference without mixing employee-facing conversation text or tools
// into the machine-readable intent. The gateway verifies and meters the grant.
pub(crate) async fn infer(api: &JavaApi, path: &str, session: &str, generation: u64, request: &Value) -> Result<Value, ApiError> {
    let attempt = request["attempt"].as_u64().filter(|n| (1..=2).contains(n)).ok_or_else(worker_error)?;
    let system = request["system"].as_str().ok_or_else(worker_error)?;
    let user = request["user"].as_str().ok_or_else(worker_error)?;
    let model = request["modelId"].as_str().ok_or_else(worker_error)?;
    let max_tokens = request["maxTokens"].as_u64().filter(|n| *n > 0).ok_or_else(worker_error)?;
    let mut worker = Worker::start()?;
    send_frame(&mut worker.writer, json!({"type":"intent","session":session,"model":model,"system":system,"input":user})).await?;
    let Frame::ConversationModel { mut messages, tools, .. } = read_frame(&mut worker.reader).await? else { return Err(worker_error()) };
    if !tools.is_empty() || messages.len() != 2 || messages[0]["role"] != "system"
        || messages[0]["content"].as_str().map(str::trim) != Some(system.trim())
        || messages[1]["role"] != "user" || messages[1]["content"] != user {
        return Err(ApiError::new(502, "桌面意图插件的模型请求与工作站授权不一致"));
    }
    // SystemPrompt normalizes leading/trailing whitespace. Preserve the signed
    // request bytes after checking the complete projected text above.
    messages[0]["content"] = json!(system);
    let body = json!({"model":model,"messages":messages,"max_tokens":max_tokens});
    let response = match api.post_completion_for_attempt(&format!("{path}/completions"), attempt, &body, generation).await {
        Ok(response) => response,
        Err(error) => {
            if let Some(reason) = error.code.as_deref().and_then(|code| code.strip_prefix("INTENT_")) {
                if matches!(reason,"TIMEOUT" | "DAILY_QUOTA" | "NO_DEFAULT" | "NOT_AUTHORIZED" | "UNAVAILABLE" | "INTERRUPTED") {
                    return Ok(json!({"attempt":attempt,"failure":reason}));
                }
            }
            return Err(error);
        }
    };
    let completion: Value = JavaApi::json(response).await?;
    let choice = completion["choices"].as_array().filter(|items|items.len()==1)
        .and_then(|items|items.first()).unwrap_or(&Value::Null);
    let text = choice["message"]["content"].as_str().unwrap_or_default();
    let finish = choice["finish_reason"].as_str().unwrap_or_default();
    if finish == "stop" && !text.trim().is_empty() && text.encode_utf16().count() <= 8192 {
        send_frame(&mut worker.writer, json!({"type":"model-result","text":text})).await?;
        let Frame::Result { text: committed } = read_frame(&mut worker.reader).await? else { return Err(worker_error()) };
        if committed != text { return Err(worker_error()); }
        worker.finish().await;
    }
    Ok(json!({"attempt":attempt,"content":choice["message"]["content"].as_str(),"finishReason":choice["finish_reason"].as_str()}))
}

#[cfg(test)]
mod intent_review_tests {
    use super::*;
    #[test]
    fn only_a_completed_nonempty_decision_can_open_the_execution_gate() {
        for submission in [json!({"failure":"DAILY_QUOTA"}), json!({"finishReason":"length","content":"{"}),
            json!({"finishReason":"stop","content":"  "}), Value::Null] {
            assert!(require_intent(completed_intent(&submission)).is_err());
        }
        assert!(require_intent(completed_intent(&json!({"finishReason":"stop","content":"{}"}))).is_ok());
    }
}
