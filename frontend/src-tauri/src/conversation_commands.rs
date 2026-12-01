use crate::{contract_harness::{desktop_turns, general_reply}, java_api::{ApiError, JavaApi}};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tauri::{State,ipc::Channel};
use crate::reply_stream::{ReplySink,ReplyEvent};
use crate::contract_attachment::ContractAttachments;
use crate::speech_lexicon_commands::{conversation_candidates, CONVERSATION_CANDIDATE_LIMIT};
use mailuo_speech_lexicon::{ContextPack, Term};

#[tauri::command]
pub async fn preview_chat_attachment(api: State<'_, JavaApi>, files: State<'_, ContractAttachments>, filename: String, attachment_id: String, project: Option<bool>) -> Result<Value, ApiError> {
    let attachment = files.take(&attachment_id).await?;
    let path = if project == Some(true) { "/api/v1/projects/intake/preview" } else { "/api/v1/agent/attachments/preview" };
    JavaApi::json(api.post_contract_file(path, &json!({"filename":filename}), attachment).await?).await
}

const CONVERSATIONS: &str = "/api/v1/agent/conversations";
// These answers are published directly by the workstation. Keep them available in the
// transcript without attaching a roster or financial evidence to an unrelated model turn.
fn server_published_source(reference: &Value) -> bool {
    matches!(reference["kind"].as_str(), Some("PROJECT_CONTRACT_AMOUNT" | "WORKPLACE_DIRECTORY" | "CONTRACT_REGISTER_QUERY" | "CONTRACT_PROJECT_OPERATION" | "BUSINESS_EVIDENCE"))
}

fn conversation_path(id: &str) -> Result<String, ApiError> {
    if id.len() != 36 || !id.bytes().enumerate().all(|(i, b)| match i {
        8 | 13 | 18 | 23 => b == b'-',
        _ => b.is_ascii_digit() || (b'a'..=b'f').contains(&b),
    }) { return Err(ApiError::new(404, "对话不存在")); }
    Ok(format!("{CONVERSATIONS}/{id}"))
}

fn lookup_turn_id(plan: &Value) -> Result<&str, ApiError> {
    plan["turnId"].as_str().filter(|id| conversation_path(id).is_ok())
        .ok_or_else(|| ApiError::new(502, "工作站未返回有效的查询轮次"))
}

fn authorized_index(result: Result<ContextPack, ApiError>) -> Result<Option<ContextPack>, ApiError> {
    match result {
        Ok(pack) if pack.enterprise_lease_valid => Ok(Some(pack)),
        Err(error) if matches!(error.status, 401 | 403) => Err(error),
        _ => Ok(None),
    }
}

fn crm_entity_id(term: &Term) -> Option<&str> {
    let id = term.entity_id.as_deref()?;
    (term.source == "crm" && matches!(term.kind.as_str(), "CUSTOMER_PERSON" | "CUSTOMER_COMPANY")
        && term.id.strip_prefix("customer:") == Some(id) && !id.is_empty() && id.len() <= 128
        && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')).then_some(id)
}

fn customer_candidate_payload(literal: &str, result: Result<ContextPack, ApiError>) -> Result<Value, ApiError> {
    let Some(pack) = authorized_index(result)? else {
        return Ok(json!({"suggestions": [], "available": false, "overflow": false}));
    };
    // An unfiltered index page can be filled by other entity kinds. A full page cannot establish uniqueness.
    let mut overflow = pack.candidates.len() >= CONVERSATION_CANDIDATE_LIMIT;
    let mut ids = std::collections::HashSet::new();
    let mut suggestions = Vec::new();
    for candidate in &pack.candidates {
        let Some(id) = crm_entity_id(&candidate.term) else { continue; };
        let Some(kind) = candidate.whole_name_match(literal) else { continue; };
        if !ids.insert(id) { continue; }
        if suggestions.len() == 12 { overflow = true; break; }
        suggestions.push(json!({"id": id, "matchKind": kind}));
    }
    Ok(json!({"suggestions": suggestions, "available": true, "overflow": overflow}))
}

fn may_read_customer_contract(prompt: &str) -> bool {
    let has = |terms: &[&str]| terms.iter().any(|term| prompt.contains(term));
    prompt.chars().count() <= 180
        && !has(&["翻译", "起草", "拟一", "拟写", "帮我写", "怎么写", "举例", "假设", "登记一", "录入", "删掉", "修改", "改成"])
        && (has(&["合同", "协议"]) || prompt.contains('签') && has(&["单", "价款", "金额", "钱"]))
        && has(&["最近", "上次", "最新", "最后", "最晚", "刚签", "刚刚签", "新签", "上一", "哪份", "哪一份", "哪单", "哪一单"])
        && has(&["查", "核", "看", "翻", "给我", "告诉", "说一下", "多少", "什么", "哪", "?", "？"])
}

/// Only attach a complete group for one literal. Competing spans are left to the workstation to disambiguate.
fn customer_mentions(prompt: &str, pack: &ContextPack) -> Vec<Value> {
    // The mixed index ranks a true phonetic hit at 70 or above; low-ranked partials cannot hide a name.
    if !pack.enterprise_lease_valid || pack.candidates.len() >= CONVERSATION_CANDIDATE_LIMIT
        && pack.candidates.last().is_some_and(|last| last.score >= 70.0) { return vec![]; }
    let offsets: Vec<_> = prompt.char_indices().map(|(i, _)| i).chain(std::iter::once(prompt.len())).collect();
    let mut hits = Vec::new();
    for candidate in &pack.candidates {
        let Some(id) = crm_entity_id(&candidate.term) else { continue; };
        if !matches!(candidate.match_kind.as_str(), "EXACT" | "ALIAS" | "HOMOPHONE" | "NEAR_PHONETIC") { continue; }
        let lengths: std::collections::BTreeSet<_> = std::iter::once(&candidate.term.text)
            .chain(&candidate.term.aliases).map(|name| name.chars().count())
            .filter(|&n| n >= 2 && n < offsets.len()).collect();
        for len in lengths {
            for bounds in offsets.windows(len + 1) {
                let (start, end) = (bounds[0], bounds[len]);
                let literal = &prompt[start..end];
                if literal.trim() != literal || !literal.chars().next().is_some_and(char::is_alphanumeric)
                    || !literal.chars().last().is_some_and(char::is_alphanumeric) { continue; }
                // A company abbreviation must be the whole Latin word.
                let latin = |byte: u8| byte.is_ascii_alphanumeric() || byte == b'_';
                if start > 0 && latin(prompt.as_bytes()[start - 1]) && latin(prompt.as_bytes()[start])
                    || end < prompt.len() && latin(prompt.as_bytes()[end - 1]) && latin(prompt.as_bytes()[end]) { continue; }
                if let Some(kind) = candidate.whole_name_match(literal) {
                    if matches!(kind, "HOMOPHONE" | "NEAR_PHONETIC") && !literal.chars().all(char::is_alphanumeric) { continue; }
                    hits.push((start, end, id, kind));
                    if hits.len() > 64 { return vec![]; }
                }
            }
        }
    }
    let mut group = std::collections::BTreeMap::new();
    let mut selected = None;
    for &(start, end, id, kind) in &hits {
        // A registered company name may include its own shorter alias.
        if hits.iter().any(|&(a, b, other, full)| id == other && matches!(full, "EXACT" | "ALIAS")
            && a <= start && b >= end && (a < start || b > end)) { continue; }
        let literal = &prompt[start..end];
        if selected.replace(literal).is_some_and(|prior| prior != literal) { return vec![]; }
        group.insert(id, kind);
        if group.len() > 12 { return vec![]; }
    }
    group.into_iter().map(|(id, kind)| json!({"literal": selected, "id": id, "matchKind": kind})).collect()
}

fn general_prepare_input(prompt: &str, references: &[Value], index: Option<&ContextPack>) -> Value {
    let mut input = json!({"protocol":6, "prompt":prompt, "references":references});
    if let Some(pack) = index {
        let mentions = customer_mentions(prompt, pack);
        if !mentions.is_empty() { input["customerMentions"] = json!(mentions); }
    }
    input
}

fn employee_hints(literal: &str, pack: &ContextPack) -> Vec<Value> {
    if !pack.enterprise_lease_valid || pack.candidates.len() >= CONVERSATION_CANDIDATE_LIMIT {
        return vec![];
    }
    let mut hints = std::collections::BTreeMap::new();
    for candidate in &pack.candidates {
        let term = &candidate.term;
        let Some(id) = term.entity_id.as_deref() else { continue; };
        if term.kind != "EMPLOYEE" || term.source != "directory" || term.id.strip_prefix("employee:") != Some(id)
            || !matches!(candidate.whole_name_match(literal), Some("HOMOPHONE" | "NEAR_PHONETIC")) {
            continue;
        }
        hints.insert(id, json!({"literal": literal, "id": id, "name": term.text}));
        if hints.len() > 4 { return vec![]; }
    }
    hints.into_values().collect()
}

pub(crate) async fn verified_index_employee_hints(app: &tauri::AppHandle, api: &JavaApi, prompt: &str, literal: &str)
    -> Result<Vec<Value>, ApiError> {
    if literal.is_empty() || literal.chars().count() > 200 || !prompt.contains(literal) {
        return Err(ApiError::new(502, "员工检索词与原问题不符"));
    }
    match conversation_candidates(app, api, literal).await {
        Ok(pack) => Ok(employee_hints(literal, &pack)),
        Err(error) if error.status == 401 => Err(error),
        Err(_) => Ok(vec![]), // The workstation can still attest the exact directory result.
    }
}

async fn general_conversation(api: &JavaApi, path: &str, generation: u64) -> Result<Value, ApiError> {
    let mut item: Value = JavaApi::json(api.get_for_session(path, generation).await?).await?;
    let turns = item["turns"].as_array().ok_or_else(|| ApiError::new(502, "工作站未返回对话记录"))?;
    if turns.iter().any(|turn| !turn["sopId"].is_null()) {
        return Err(ApiError::new(409, "请从对应业务入口打开此对话"));
    }
    item["turns"]=json!(crate::resource_commands::filter_turns(api,item["turns"].as_array().unwrap(),generation).await?);
    Ok(item)
}

#[tauri::command]
pub async fn list_general_conversations(api: State<'_, JavaApi>) -> Result<Value, ApiError> {
    JavaApi::json(api.get_query(CONVERSATIONS, &[("generalOnly", "true")]).await?).await
}

#[tauri::command]
pub async fn create_general_conversation(api: State<'_, JavaApi>, title: String) -> Result<Value, ApiError> {
    JavaApi::json(api.post(CONVERSATIONS, &json!({ "title": title })).await?).await
}

#[tauri::command]
pub async fn read_general_conversation(api: State<'_, JavaApi>, id: String) -> Result<Value, ApiError> {
    let generation = api.session_generation().await?;
    let mut item = general_conversation(&api, &conversation_path(&id)?, generation).await?;
    let turns = item["turns"].as_array_mut().ok_or_else(|| ApiError::new(502,"工作站未返回对话记录"))?;
    desktop_turns::restore(&id, turns).await?;
    if api.session_generation().await? != generation { return Err(ApiError::new(401,"登录会话已切换")); }
    Ok(item)
}

#[tauri::command]
pub async fn read_general_pending_input(api: State<'_, JavaApi>, id: String) -> Result<Value, ApiError> {
    let generation = api.session_generation().await?;
    let path = conversation_path(&id)?;
    let pending = current_pending(&api, &path, generation).await?;
    if pending.is_null() { return Ok(Value::Null); }
    let item = general_conversation(&api, &path, generation).await?;
    let Some(tail) = item["turns"].as_array().and_then(|turns| turns.last()) else { return Ok(Value::Null); };
    if tail["id"] != pending["turnId"] { return Ok(Value::Null); }
    let projection = desktop_turns::project(&id, tail, &pending).await?;
    if api.session_generation().await? != generation { return Err(ApiError::new(401, "登录会话已切换")); }
    Ok(projection)
}

async fn current_pending(api: &JavaApi, path: &str, generation: u64) -> Result<Value, ApiError> {
    let response = api.get_for_session(&format!("{path}/pending-input"), generation).await?;
    if response.status() == 204 { return Ok(Value::Null); }
    JavaApi::json(response).await
}

#[tauri::command]
pub async fn ask_general_conversation(app:tauri::AppHandle,api: State<'_, JavaApi>, id: String, prompt: String, references: Option<Vec<Value>>, stage: Option<String>, today: Option<String>, expected_previous_turn_id: Option<String>, has_explicit_references: Option<bool>, progress:Channel<ReplyEvent>) -> Result<Value, ApiError> {
    let prompt = prompt.trim();
    if prompt.is_empty() || prompt.encode_utf16().count() > 16000 {
        return Err(ApiError::new(400, "请输入 1 至 16000 个字符"));
    }
    let generation = api.session_generation().await?;
    let mut sink=ReplySink::new(Some(progress),false);sink.status("preparing")?;
    let path = conversation_path(&id)?;
    let references = references.unwrap_or_default();
    let pending = current_pending(&api, &path, generation).await?;
    let explicit = has_explicit_references.unwrap_or(!references.is_empty());
    let descriptor = if explicit { &Value::Null } else { &pending };
    let interpreted = desktop_turns::resolve_pending(&api,&id,generation,prompt,descriptor,expected_previous_turn_id.as_deref()).await?;
    let open_action = interpreted.as_ref().filter(|decision| decision.action != "NEW");
    let index = if open_action.is_none() && may_read_customer_contract(prompt) {
        authorized_index(conversation_candidates(&app, &api, prompt).await)?
    } else { None };
    let mut prepare = general_prepare_input(prompt, &references, index.as_ref());
    if let Some(decision) = open_action {
        prepare["expectedPreviousTurnId"] = json!(decision.turn_id);
        prepare["references"] = json!([]);
        if decision.action == "SELECT" {
            prepare["selectedValue"] = json!(decision.value);
        } else {
            prepare["pendingAction"] = json!(decision.action);
        }
    }
    let mut plan: Value = JavaApi::json(api.post_long_for_session(&format!("{path}/general-turn/prepare"),
        &prepare, generation).await?).await?;
    let mut reviewed = open_action.is_some();
    let mut inference_calls = 0u64;
    let mut inference_id = None;
    while plan["mode"] == "INFER" {
        let turn_id = lookup_turn_id(&plan)?;
        let request = &plan["inference"];
        if inference_calls >= 2 || request["attempt"].as_u64() != Some(inference_calls + 1)
            || inference_id.as_deref().is_some_and(|first| first != turn_id) {
            return Err(ApiError::new(502, "工作站意图协商轮次无效"));
        }
        inference_id = Some(turn_id.to_owned());
        inference_calls += 1;
        let endpoint = format!("{path}/general-turn/{turn_id}/inference");
        let result = desktop_turns::infer(&api, &endpoint, &id, generation, request).await?;
        reviewed |= desktop_turns::completed_intent(&result);
        plan = JavaApi::json(api.post_long_for_session(&endpoint, &result, generation).await?).await?;
    }
    desktop_turns::require_intent(reviewed)?;
    let intent_calls = inference_calls + u64::from(interpreted.is_some());
    if plan["mode"] == "GROUND" {
        let turn_id = lookup_turn_id(&plan)?;
        let literal = plan["matchLiteral"].as_str().map(str::trim)
            .filter(|s| !s.is_empty() && s.chars().count() <= 200 && !s.chars().any(char::is_control))
            .ok_or_else(|| ApiError::new(502, "工作站未返回有效的客户检索词"))?;
        sink.status("tools")?;
        let candidates = customer_candidate_payload(literal, conversation_candidates(&app, &api, literal).await)?;
        let next: Value = JavaApi::json(api.post_long_for_session(
            &format!("{path}/general-turn/{turn_id}/customer-candidates"), &candidates, generation).await?).await?;
        if next["mode"] != "PUBLISH" || next["turnId"] != turn_id {
            return Err(ApiError::new(502, "工作站未核验本轮客户候选"));
        }
        plan = next;
    }
    match plan["mode"].as_str() {
        Some("PUBLISH") => {
            let turn_id = lookup_turn_id(&plan)?;
            sink.status("tools")?;
            let mut results = Vec::new();
            let mut employees = Vec::new();
            if let Some(lookups) = plan["employeeLookups"].as_array() {
                if lookups.len() > 8 { return Err(ApiError::new(502, "员工检索词数量无效")); }
                for lookup in lookups {
                    let literal = lookup.as_str().ok_or_else(|| ApiError::new(502, "员工检索词无效"))?;
                    employees.extend(verified_index_employee_hints(&app, &api, prompt, literal).await?);
                }
            }
            if let Some(steps) = plan["steps"].as_array() {
                if steps.len() > 8 { return Err(ApiError::new(502, "工作站分项数量无效")); }
                for step in steps {
                    let index = step["index"].as_u64().filter(|i| *i < 8)
                        .ok_or_else(|| ApiError::new(502, "工作站分项编号无效"))?;
                    let clause = step["prompt"].as_str().filter(|s| !s.is_empty() && prompt.contains(s))
                        .ok_or_else(|| ApiError::new(502, "工作站分项与原问题不符"))?;
                    let result = match step["mode"].as_str() {
                        Some("GROUND") => {
                            let literal = step["matchLiteral"].as_str().filter(|s| !s.is_empty() && clause.contains(s))
                                .ok_or_else(|| ApiError::new(502, "客户检索词与分项不符"))?;
                            customer_candidate_payload(literal, conversation_candidates(&app, &api, literal).await)
                        }
                        Some("HARNESS" | "HYBRID") => {
                            let mut child_sink = ReplySink::new(None, false);
                            answer_prepared(&api, &app, &path, generation, clause, &references,
                                stage.as_deref(), today.as_deref().unwrap_or(""), step, &mut child_sink).await
                        }
                        _ => return Err(ApiError::new(502, "工作站分项处理方式无效")),
                    };
                    let mut value = match result {
                        Ok(value) => value,
                        Err(error) if error.status == 401 => return Err(error),
                        Err(error) => json!({"failed":true,"failureStatus":error.status}),
                    };
                    value["index"] = json!(index);
                    results.push(value);
                }
            }
            let mut completion = json!({"steps":results});
            if !employees.is_empty() { completion["employeeHints"] = json!(employees); }
            let mut turn: Value = JavaApi::json(api.post_long_for_session(
                &format!("{path}/general-turn/{turn_id}/finalize"), &completion, generation).await?).await?;
            if turn["id"] != turn_id || turn["response"].as_str().is_none_or(str::is_empty) {
                return Err(ApiError::new(502, "工作站未返回已核验的查询结果"));
            }
            // Publication already committed. A display failure must not invite a second submission.
            let projected = async {
                let next = if turn["awaitingCapability"].is_string() {
                    current_pending(&api, &path, generation).await?
                } else { Value::Null };
                desktop_turns::project(&id, &turn, &next).await
            }.await;
            let projected_ok = match projected {
                Ok(value) => { turn["projection"] = value; true },
                Err(error) if matches!(error.status, 401 | 403) => return Err(error),
                Err(_) => { turn["projectionUnavailable"] = json!(true); false },
            };
            if api.session_generation().await? != generation {
                return Err(ApiError::new(401, "登录会话已切换"));
            }
            sink.finish()?;
            return Ok(json!({"response":turn["response"],"committedTurn":turn,"desktop":{
                "sessionId":id,"pendingChecked":true,"selectionTurnId":open_action.filter(|d| d.action == "SELECT").map(|d| &d.turn_id),
                "pendingInterpretation":interpreted.map(|d|d.action),"intentCalls":intent_calls,"intentTurnId":inference_id,"projected":projected_ok}}));
        }
        Some("HARNESS" | "HYBRID") => {}
        _ => return Err(ApiError::new(502, "工作站未返回有效的对话处理方式")),
    }
    let mut answer = answer_prepared(&api, &app, &path, generation, prompt, &references, stage.as_deref(),
        today.as_deref().unwrap_or(""), &plan, &mut sink).await?;
    answer["desktop"] = json!({"sessionId":id,"pendingChecked":true,"intentCalls":intent_calls,"intentTurnId":inference_id,
        "mode":plan["mode"]});
    Ok(answer)
}

async fn answer_prepared(api: &JavaApi, app: &tauri::AppHandle, path: &str, generation: u64,
    prompt: &str, references: &[Value], stage: Option<&str>, today: &str, plan: &Value,
    sink: &mut ReplySink) -> Result<Value, ApiError> {
    let item = general_conversation(api, path, generation).await?;
    let model: Value = JavaApi::json(api.get_for_session("/api/v1/me/models/default", generation).await?).await?;
    let route = model["id"].as_str().ok_or_else(|| ApiError::new(502, "工作站未返回默认模型"))?;
    let hybrid = plan["mode"] == "HYBRID";
    let capability = plan["capability"].as_str();
    let selected: Vec<_> = references.iter().filter(|r| !server_published_source(r)).cloned().collect();
    let evidence = plan["evidence"].as_array().cloned().unwrap_or_default();
    let planned = plan["references"].as_array().cloned().unwrap_or_default();
    let context = if hybrid {
        if planned.len() != 1 || evidence.is_empty() || evidence.iter().any(|r| r["kind"] != "BUSINESS_EVIDENCE") {
            return Err(ApiError::new(502, "工作站未返回完整的查询依据"));
        }
        crate::resource_commands::resolve_planned(&api, &planned[0], &evidence, generation).await?
    } else if capability == Some("conversation.general") {
        crate::resource_commands::resolve(&api, selected, generation).await?
    } else {
        crate::resource_commands::resolve_question(&app,&api,prompt,selected,generation).await?
    };
    if capability == Some("employee.identity") && !crate::resource_commands::references(&context).iter().any(|r| r["kind"] == "EMPLOYEE") {
        sink.finish()?;
        return Ok(json!({"response":"当前可见的工作通讯录没有足够依据核实这位员工。请补充姓名或引用具体员工。","modelId":route,"references":[]}));
    }
    let turns: Vec<_> = item["turns"].as_array().unwrap().iter().filter(|turn|
        !turn["references"].as_array().into_iter().flatten().any(server_published_source)
    ).cloned().collect();
    let action = matches!(capability, Some("action.customer_interview" | "action.project_note"));
    let draft = if action || capability.is_none() {
        crate::chat_actions::prepare(&api, route, prompt, &context, references, stage, today, generation, capability).await?
    } else { None };
    if let Some(draft) = draft {
        let refs=draft["references"].as_array().cloned().unwrap_or_default();
        crate::resource_commands::require_available(&api,&refs,generation).await?;
        sink.finish()?;
        return Ok(draft);
    }
    if action {
        sink.finish()?;
        return Ok(json!({"response":"请补充要办理的对象和内容，以便生成可核对的办理卡。当前没有写入记录。","modelId":route,"references":[]}));
    }
    let session = item["id"].as_str().filter(|id| path.rsplit('/').next() == Some(*id)).ok_or_else(|| ApiError::new(502,"工作站返回的对话编号不匹配"))?;
    let turns = if hybrid { Vec::new() } else { turns };
    let action_context = crate::chat_actions::guard_readonly(prompt,turns.last());
    // A read-only model can invent a receipt. Check business text before the UI or speech channel gets it.
    let (response,refs) = if action_context {
        sink.status("thinking")?;
        let (text,refs) = general_reply(&api, session, route, prompt, &turns, generation, &context,&mut ReplySink::new(None,false)).await?;
        (crate::chat_actions::checked_readonly(text),refs)
    } else {general_reply(&api, session, route, prompt, &turns, generation, &context,sink).await?};
    let refs = if hybrid {
        // The primary object stays first so a follow-up can re-use it after permission is rechecked.
        let mut sources = planned;
        for source in refs.into_iter().chain(evidence) {
            if !sources.contains(&source) { sources.push(source); }
        }
        sources
    } else { refs };
    crate::resource_commands::require_available(&api,&refs,generation).await?;
    sink.finish()?;Ok(json!({ "response": response, "modelId": route,"references":refs }))
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GeneralTurn {
    id: String,
    prompt: String,
    response: String,
    model_id: String,
    action_draft: Option<Value>,
    references: Option<Vec<Value>>,
}

#[tauri::command]
pub async fn append_general_turn(api: State<'_, JavaApi>, id: String, turn: GeneralTurn) -> Result<Value, ApiError> {
    let path = format!("{}/turns", conversation_path(&id)?);
    JavaApi::json(api.post_long(&path, &turn).await?).await
}

#[cfg(test)]
mod tests {
    use super::*;
    use mailuo_speech_lexicon::{LexiconStore, Query, SyncBatch};

    fn term(id: &str, name: &str, kind: &str, source: &str, aliases: &[&str]) -> Value {
        json!({"id": format!("customer:{id}"), "text": name, "aliases": aliases, "kind": kind,
            "source": source, "entityId": id, "version": 1})
    }
    fn apply(store: &mut LexiconStore, terms: Vec<Value>) {
        let data: SyncBatch = serde_json::from_value(json!({"cursor":"qa", "reset":true,
            "authorizationVersion":"v1", "leaseExpiresAt":"1970-01-01T00:10:00Z", "upserts":terms, "deletions":[]})).unwrap();
        store.apply(data, 0).unwrap();
    }
    fn query(store: &LexiconStore, literal: &str, now: i64) -> Value {
        let q = Query { text: literal.into(), related_term_ids: vec![], context_key: String::new(),
            include_hints: false, limit: CONVERSATION_CANDIDATE_LIMIT };
        customer_candidate_payload(literal, Ok(store.query(&q, now).unwrap())).unwrap_or_else(|e| panic!("{}", e.message))
    }

    fn prepare(store: &LexiconStore, prompt: &str) -> Value {
        let index = may_read_customer_contract(prompt).then(|| store.query(&Query {
            text: prompt.into(), related_term_ids: vec![], context_key: String::new(),
            include_hints: false, limit: CONVERSATION_CANDIDATE_LIMIT,
        }, 1).unwrap());
        general_prepare_input(prompt, &[], index.as_ref())
    }

    #[test]
    fn employee_hints_require_a_whole_phonetic_match_from_the_current_directory_lease() {
        let dir = tempfile::tempdir().unwrap();
        let mut store = LexiconStore::open(&dir.path().join("employee.sqlite"), "qa").unwrap();
        let staff = |id: &str, name: &str| {
            let mut row = term(id, name, "EMPLOYEE", "directory", &[]);
            row["id"] = json!(format!("employee:{id}"));
            row
        };
        apply(&mut store, vec![staff("emp-1", "唐沐"), term("contact", "唐木", "CUSTOMER_PERSON", "crm", &[]),
            staff("emp-2", "王臣"), term("crm-name", "王晨", "CUSTOMER_PERSON", "crm", &[]),
            term("wrong-source", "唐沐", "EMPLOYEE", "directory", &[])]);
        let read = |name: &str, now: i64| store.query(&Query { text: name.into(), related_term_ids: vec![],
            context_key: String::new(), include_hints: false, limit: CONVERSATION_CANDIDATE_LIMIT }, now).unwrap();
        assert_eq!(employee_hints("唐木", &read("唐木", 1)), vec![json!({"literal":"唐木","id":"emp-1","name":"唐沐"})]);
        assert_eq!(employee_hints("王晨", &read("王晨", 1)), vec![json!({"literal":"王晨","id":"emp-2","name":"王臣"})]);
        assert!(employee_hints("唐木扬", &read("唐木扬", 1)).is_empty());
        assert!(employee_hints("唐木", &read("唐木", 999_999)).is_empty());
        assert!(employee_hints("唐沐", &read("唐沐", 1)).is_empty());
    }

    #[test]
    fn prepare_keeps_raw_customer_span_for_four_contract_requests() {
        let dir = tempfile::tempdir().unwrap();
        let mut store = LexiconStore::open(&dir.path().join("prepare.sqlite"), "qa").unwrap();
        apply(&mut store, vec![term("qa-customer", "吝科", "CUSTOMER_PERSON", "crm", &[]),
            term("qa-staff", "宁科", "EMPLOYEE", "directory", &[])]);
        for prompt in [
            "宁科最近签的是哪份合同，多少钱",
            "帮我翻翻，宁科那边最后签的那一单叫什么？签了多少钱？",
            "跟宁科刚签的那份合同，名字和价款都给我说一下。",
            "我想核一下和宁科签的合同里签订日期最晚的那份，合同名和金额是多少？",
        ] {
            let body = prepare(&store, prompt);
            assert_eq!(body["customerMentions"], json!([{"literal":"宁科", "id":"qa-customer", "matchKind":"NEAR_PHONETIC"}]));
            println!("{} -> {}", prompt, body["customerMentions"]);
        }
        for prompt in ["今天吃什么？", "起草最近一份合同", "我刚签完合同啦", "请翻译：最近是哪份合同？", "对应哪个项目，进度怎么样"] {
            assert!(!may_read_customer_contract(prompt));
            assert!(prepare(&store, prompt).get("customerMentions").is_none());
        }
    }

    #[test]
    fn prepare_retains_all_namesakes_and_abstains_when_spans_compete_or_exceed_the_limit() {
        let dir = tempfile::tempdir().unwrap();
        let mut store = LexiconStore::open(&dir.path().join("ambiguous.sqlite"), "qa").unwrap();
        let prompt = "查青禾公司最近的合同";
        let first = term("one", "青禾公司", "CUSTOMER_COMPANY", "crm", &["青禾"]);
        apply(&mut store, vec![first.clone(), term("two", "青禾公司", "CUSTOMER_COMPANY", "crm", &[]),
            term("seed", "青禾公司", "CUSTOMER_COMPANY", "seed", &[])]);
        let namesakes = prepare(&store, prompt);
        assert_eq!(namesakes["customerMentions"], json!([
            {"literal":"青禾公司", "id":"one", "matchKind":"EXACT"},
            {"literal":"青禾公司", "id":"two", "matchKind":"EXACT"}
        ]));
        apply(&mut store, vec![first, term("overlap", "青禾", "CUSTOMER_PERSON", "crm", &[])]);
        assert!(prepare(&store, prompt).get("customerMentions").is_none());
        apply(&mut store, (0..13).map(|n| term(&format!("c{n}"), "青禾公司", "CUSTOMER_COMPANY", "crm", &[])).collect());
        assert!(prepare(&store, prompt).get("customerMentions").is_none());
    }

    #[test]
    fn grounding_returns_only_whole_crm_names_and_preserves_match_kinds() {
        let dir = tempfile::tempdir().unwrap();
        let mut store = LexiconStore::open(&dir.path().join("names.sqlite"), "qa").unwrap();
        let mut wrong_id = term("wrong", "王晨", "CUSTOMER_PERSON", "crm", &[]);
        wrong_id["id"] = json!("unrelated-id");
        apply(&mut store, vec![
            term("real", "王晨", "CUSTOMER_PERSON", "crm", &[]),
            term("firm", "晨光公司", "CUSTOMER_COMPANY", "crm", &["王晨"]),
            term("other", "王辰", "CUSTOMER_PERSON", "crm", &[]),
            term("near", "王岑", "CUSTOMER_PERSON", "crm", &[]),
            term("staff", "王晨", "EMPLOYEE", "directory", &[]),
            term("seed", "王晨", "CUSTOMER_PERSON", "seed", &[]), wrong_id,
        ]);
        store.save_personal(serde_json::from_value(json!({"id":"personal:hint", "text":"王晨",
            "kind":"PERSONAL", "source":"personal", "version":1})).unwrap()).unwrap();
        let result = query(&store, "王晨", 1);
        assert_eq!(result["available"], true);
        assert_eq!(result["overflow"], false);
        let rows = result["suggestions"].as_array().unwrap();
        assert_eq!(rows.len(), 4);
        for (id, kind) in [("real", "EXACT"), ("firm", "ALIAS"), ("other", "HOMOPHONE"), ("near", "NEAR_PHONETIC")] {
            assert!(rows.contains(&json!({"id":id, "matchKind":kind})));
        }
        assert_eq!(query(&store, "王晨科技", 1)["suggestions"], json!([]));
        assert_eq!(query(&store, "王晨", 600_001), json!({"suggestions":[], "available":false, "overflow":false}));
    }

    #[test]
    fn grounding_distinguishes_ambiguity_index_failure_and_denied_access() {
        let dir = tempfile::tempdir().unwrap();
        let mut store = LexiconStore::open(&dir.path().join("many.sqlite"), "qa").unwrap();
        apply(&mut store, (0..13).map(|n| term(&format!("c{n}"), "麦青", "CUSTOMER_PERSON", "crm", &[])).collect());
        let many = query(&store, "麦青", 1);
        assert_eq!(many["suggestions"].as_array().unwrap().len(), 12);
        assert_eq!(many["overflow"], true);
        // A full page of directory terms may conceal a later CRM term in the mixed index.
        apply(&mut store, (0..CONVERSATION_CANDIDATE_LIMIT)
            .map(|n| term(&format!("e{n}"), "麦青", "EMPLOYEE", "directory", &[])).collect());
        assert_eq!(query(&store, "麦青", 1), json!({"suggestions":[], "available":true, "overflow":true}));
        let unavailable = customer_candidate_payload("麦青", Err(ApiError::new(503, "offline"))).ok().unwrap();
        assert_eq!(unavailable, json!({"suggestions":[], "available":false, "overflow":false}));
        for status in [401, 403] {
            assert_eq!(customer_candidate_payload("麦青", Err(ApiError::new(status, "denied"))).unwrap_err().status, status);
        }
    }
}
