use super::*;
use crate::resource_commands::{
    merge_sources, references, require_available, resolve, resolve_question,
};
use std::collections::HashMap;
use std::sync::{Arc, LazyLock, Mutex, Weak};

type TurnLock = tokio::sync::Mutex<()>;
static SESSIONS: LazyLock<Mutex<HashMap<PathBuf,Weak<TurnLock>>>> = LazyLock::new(Default::default);

fn turn_lock(root: &std::path::Path, session: &str) -> Arc<TurnLock> {
    let mut entries = SESSIONS.lock().unwrap_or_else(|e| e.into_inner());
    entries.retain(|_, entry| entry.strong_count() > 0);
    let entry = entries.entry(root.join(session)).or_default();
    if let Some(lock) = entry.upgrade() { return lock; }
    let lock = Arc::new(TurnLock::new(()));
    *entry = Arc::downgrade(&lock);
    lock
}

#[derive(Copy, Clone)]
pub(super) enum Scene {
    Intake,
    FollowUp,
}

#[derive(Deserialize)]
#[serde(tag = "mode", rename_all = "SCREAMING_SNAKE_CASE")]
enum Plan {
    Answer {
        reply: String,
        references: Vec<Value>,
        #[serde(default)]
        parts: Vec<AnswerPart>,
        #[serde(rename = "employeeContinuation")]
        employee_continuation: Option<EmployeeContinuation>,
        #[serde(rename = "contextReceipt")]
        context_receipt: Option<Value>,
    },
    Context {
        references: Vec<Value>,
        #[serde(rename = "contextReceipt")]
        context_receipt: Option<Value>,
    },
    Delegate {
        capability: String,
    },
}

#[derive(Deserialize, serde::Serialize)]
pub(super) struct EmployeeContinuation {
    references: Vec<Value>,
    signature: String,
    #[serde(default, rename="turnId", skip_serializing_if="Option::is_none")]
    turn_id: Option<String>,
}

impl Scene {
    fn path(self, id: &str) -> String {
        let scene = match self { Self::Intake => "CONTRACT_INTAKE", Self::FollowUp => "CONTRACT_FOLLOW_UP" };
        format!("/api/v1/agent/scoped-turn/{scene}/{id}")
    }
}

async fn pending_input(api: &JavaApi, path: &str, receipt: &EmployeeContinuation, generation: u64) -> Result<Value, ApiError> {
    let response: Value = JavaApi::json(api.post_long_for_session(
        &format!("{path}/employee-pending"), &json!(receipt), generation).await?).await?;
    Ok(response["pending"].clone())
}

pub(super) async fn attach_question(api: &JavaApi, session: &str, scene: Scene, id: &str, turn: &mut Value,
    receipt: Option<&EmployeeContinuation>, generation: u64) -> Result<(), ApiError> {
    let Some(receipt) = receipt else { return Ok(()); };
    let pending = pending_input(api, &scene.path(id), receipt, generation).await?;
    if pending.is_null() || turn["origin"] != "workstation" { return Ok(()); }
    let result = json!({"id":pending["turnId"],"response":turn["answer"],"awaitingCapability":pending["capability"]});
    let published = super::desktop_turns::project(session, &result, &pending).await?;
    turn["pendingQuestion"] = published["question"].clone();
    Ok(())
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct AnswerPart {
    reply: String,
    references: Vec<Value>,
    employee_literal: Option<String>,
}

fn combine_parts(parts: Vec<AnswerPart>) -> Result<(String, Vec<Value>), ApiError> {
    let text = parts.iter().map(|part| part.reply.as_str()).collect::<Vec<_>>().join("\n\n");
    let refs = merge_sources(parts.into_iter().flat_map(|part| part.references))?;
    Ok((text, refs))
}

pub(super) struct ScopedSession<'a> {
    pub scene: Scene,
    pub id: &'a str,
    pub root: PathBuf,
    pub session: String,
    pub generation: u64,
}

impl ScopedSession<'_> {
    pub async fn respond(
        self,
        app: &AppHandle,
        api: &JavaApi,
        question: &str,
        explicit: Vec<Value>,
        expected_question_id: Option<&str>,
        contract: Value,
        sink: &mut ReplySink,
    ) -> Result<(Value, String), ApiError> {
        let lock = turn_lock(&self.root, &self.session);
        let _ordered = lock.lock().await;
        let connection_path = match self.scene {
            Scene::Intake => format!("{}/harness/connection", working_draft_path(self.id)?),
            Scene::FollowUp => format!("{}/follow-up/harness/connection", contract_path(self.id)?),
        };
        let path = self.scene.path(self.id);
        let (previous, pending, receipt) = self.previous_sources().await?;
        let descriptor = match pending.as_ref().filter(|_| explicit.is_empty()) {
            Some(receipt) => pending_input(api, &path, receipt, self.generation).await?,
            None => Value::Null,
        };
        let decision = super::desktop_turns::resolve_pending(api,&self.session,self.generation,question,
            &descriptor,expected_question_id).await?;
        let mut reviewed = decision.as_ref().is_some_and(|d| d.action != "NEW");
        let decision = decision.map(|d| json!({"turnId":d.turn_id,"value":d.value,"action":d.action}));
        let request = json!({
            "prompt": question, "references": explicit, "previousReferences": previous,
            "employeeContinuation": pending,"selection":decision,"contextReceipt":receipt,"protocol":6
        });
        let mut response: Value = JavaApi::json(
            api.post_long_for_session(&path, &request, self.generation)
                .await?,
        )
        .await?;
        let mut grant = None;
        let mut attempt = 0u64;
        while response["mode"] == "INFER" {
            let id = response["turnId"].as_str().filter(|id| working_draft_path(id).is_ok()).ok_or_else(invalid_plan)?;
            let challenge = &response["inference"];
            attempt += 1;
            if attempt > 2 || challenge["attempt"].as_u64() != Some(attempt) || grant.as_deref().is_some_and(|first| first != id) {
                return Err(invalid_plan());
            }
            grant = Some(id.to_owned());
            let endpoint = format!("{path}/turn/{id}/inference");
            let submission = super::desktop_turns::infer(api, &endpoint, &self.session, self.generation, challenge).await?;
            reviewed |= super::desktop_turns::completed_intent(&submission);
            response = JavaApi::json(api.post_long_for_session(&endpoint, &submission, self.generation).await?).await?;
        }
        super::desktop_turns::require_intent(reviewed)?;
        let plan: Plan = serde_json::from_value(response).map_err(|_| invalid_plan())?;
        let (mut input, context, proof) = match plan {
            Plan::Answer {
                mut reply, mut references, mut parts, mut employee_continuation, mut context_receipt,
            } => {
                if parts.len() > 8 { return Err(invalid_plan()); }
                if !parts.is_empty() {
                    let single = parts.len() == 1;
                    for part in &mut parts {
                        let Some(literal) = part.employee_literal.as_deref() else { continue; };
                        let hints = crate::conversation_commands::verified_index_employee_hints(app, api, question, literal).await?;
                        if hints.is_empty() { continue; }
                        let body = json!({"literal":literal, "hints":hints});
                        let checked: Plan = JavaApi::json(api.post_long_for_session(
                            &format!("{path}/employee-candidates"), &body, self.generation).await?).await?;
                        let Plan::Answer { reply, references, employee_continuation: checked_pending, context_receipt:checked_receipt, .. } = checked
                        else { return Err(invalid_plan()); };
                        part.reply = reply;
                        part.references = references;
                        if single {
                            employee_continuation = checked_pending;
                            context_receipt = checked_receipt;
                        }
                    }
                    (reply, references) = combine_parts(parts)?;
                }
                return self
                    .commit_answer(api, question, &reply, references, employee_continuation, context_receipt, sink)
                    .await;
            }
            Plan::Context { references,context_receipt } => {
                let (root, proof) = context_sources(&references)?;
                let context = crate::resource_commands::resolve_planned(api, root, proof, self.generation).await?;
                (
                    json!({"queryOnly":true,"readOnly":true,"scopedTopicReferences":references,"contextReceipt":context_receipt}),
                    context,
                    proof.to_vec(),
                )
            }
            Plan::Delegate { capability } => match capability.as_str() {
                "scene.current" => {
                    let follow_up = matches!(self.scene, Scene::FollowUp);
                    let context =
                        resolve_question(app, api, question, explicit, self.generation).await?;
                    (
                        json!({"contract":contract,"readOnly":follow_up,"allowActualForms":follow_up}),
                        context,
                        vec![],
                    )
                }
                "employee.identity" => {
                    let context =
                        resolve_question(app, api, question, explicit, self.generation).await?;
                    if !references(&context).iter().any(|r| r["kind"] == "EMPLOYEE") {
                        return self.commit_answer(api, question, "当前资料无法核实这位员工的身份，请提供工作姓名或员工编号。",
                            vec![], None, None, sink).await;
                    }
                    (json!({"queryOnly":true,"readOnly":true}), context, vec![])
                }
                "conversation.general" => {
                    let context = resolve(api, explicit, self.generation).await?;
                    (json!({"queryOnly":true,"readOnly":true}), context, vec![])
                }
                _ => return Err(invalid_plan()),
            },
        };
        let sources = merge_sources(references(&context).into_iter().chain(proof))?;
        input["question"] = json!(question);
        input["references"] = json!(sources);
        input["resourceContext"] = context;
        let connection = JavaApi::json(
            api.post_long_for_session(&connection_path, &json!({}), self.generation)
                .await?,
        )
        .await?;
        let scope = match self.scene { Scene::Intake => "draft", Scene::FollowUp => "follow-up" };
        let model = DirectModel::new(connection, api, self.generation, scope, self.id)?;
        let name = model.model().to_owned();
        let turn = run_conversation(
            api,
            self.root,
            self.session,
            input,
            model,
            self.generation,
            sink,
        )
        .await?;
        Ok((turn, name))
    }

    async fn previous_sources(&self) -> Result<(Vec<Value>, Option<EmployeeContinuation>, Option<Value>), ApiError> {
        let mut worker = Worker::start()?;
        send_frame(
            &mut worker.writer,
            json!({"type":"previous-sources","root":self.root,"session":self.session}),
        )
        .await?;
        let result = read_frame(&mut worker.reader).await?;
        worker.finish().await;
        match result {
            Frame::Sources { references, employee_continuation, context_receipt } if references.len() <= 50 => {
                Ok((references, employee_continuation, context_receipt))
            }
            _ => Err(worker_error()),
        }
    }

    async fn commit_answer(
        &self,
        api: &JavaApi,
        question: &str,
        reply: &str,
        refs: Vec<Value>,
        employee_continuation: Option<EmployeeContinuation>,
        context_receipt: Option<Value>,
        sink: &mut ReplySink,
    ) -> Result<(Value, String), ApiError> {
        if reply.trim().is_empty() {
            return Err(invalid_plan());
        }
        let refs = merge_sources(refs)?;
        require_available(api, &refs, self.generation).await?;
        ensure_session(api, self.generation).await?;
        let descriptor = match employee_continuation.as_ref() {
            Some(receipt) => pending_input(api, &self.scene.path(self.id), receipt, self.generation).await?,
            None => Value::Null,
        };
        let mut worker = Worker::start()?;
        let input = json!({"question":question, "references":refs,"employeeContinuation":employee_continuation,
            "pendingInput":descriptor,"contextReceipt":context_receipt});
        send_frame(
            &mut worker.writer,
            json!({"type":"workstation-answer","root":self.root,
            "session":self.session,"input":input.to_string(),"reply":reply}),
        )
        .await?;
        let Frame::Turn { mut turn } = read_frame(&mut worker.reader).await? else {
            return Err(worker_error());
        };
        worker.finish().await;
        if turn["origin"] != "workstation" || turn["answer"].as_str() != Some(reply.trim()) {
            return Err(worker_error());
        }
        require_available(api, &refs, self.generation).await?;
        ensure_session(api, self.generation).await?;
        sink.consume(&json!({"answer":reply}).to_string())?;
        turn["references"] = json!(refs);
        Ok((turn, "工作站资料".to_owned()))
    }
}

fn invalid_plan() -> ApiError {
    ApiError::new(502, "工作站未返回可用于当前合同对话的处理结果")
}

fn context_sources(refs: &[Value]) -> Result<(&Value, &[Value]), ApiError> {
    let (root, proof) = refs.split_first().ok_or_else(invalid_plan)?;
    if !matches!(
        root["kind"].as_str(),
        Some("PROJECT" | "CONTRACT" | "CUSTOMER")
    ) || proof.len() != 1
        || proof.iter().any(|r| r["kind"] != "BUSINESS_EVIDENCE")
    {
        return Err(invalid_plan());
    }
    Ok((root, proof))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn employee_receipt_round_trips_separately_from_sorted_history_sources() {
        let name = json!({"kind":"WORKPLACE_DIRECTORY","id":"p/王晨#proof"});
        let employee = json!({"kind":"WORKPLACE_DIRECTORY","id":"p/10#proof"});
        let receipt = json!({"references":[name,employee],"signature":"a".repeat(64)});
        let scoped: Plan = serde_json::from_value(json!({"mode":"ANSWER","reply":"请确认编号",
            "references":[name,employee], "employeeContinuation":receipt})).unwrap();
        let Plan::Answer { employee_continuation: Some(pending), .. } = scoped
        else { panic!("expected an employee confirmation") };
        let history: Frame = serde_json::from_value(json!({"type":"sources","references":[employee,name],
            "employeeContinuation":pending})).unwrap();
        let Frame::Sources { references, employee_continuation: Some(restored), .. } = history
        else { panic!("expected persisted employee confirmation") };
        assert_eq!(references, vec![employee.clone(), name.clone()]);
        assert_eq!(restored.references, vec![name, employee]);
        assert_eq!(serde_json::to_value(restored).unwrap(), receipt);
    }

    #[test]
    fn scoped_context_accepts_one_primary_object_and_its_proof() {
        let refs = vec![
            json!({"kind":"PROJECT","id":"p"}),
            json!({"kind":"BUSINESS_EVIDENCE","id":"p/PROJECT/p#digest"}),
        ];
        let (root, proof) = context_sources(&refs).unwrap_or_else(|e| panic!("{}", e.message));
        assert_eq!(root, &refs[0]);
        assert_eq!(proof, &refs[1..]);
        assert!(context_sources(&[refs[0].clone(), refs[1].clone(), refs[1].clone()]).is_err());
        assert!(context_sources(&[]).is_err());
        assert!(context_sources(&refs[..1]).is_err());
        assert!(context_sources(&[refs[0].clone(), json!({"kind":"CUSTOMER","id":"c"})]).is_err());
    }
}
    #[test]
    fn scoped_answer_keeps_independent_items_and_their_verified_sources() {
        let one = json!({"kind":"WORKPLACE_DIRECTORY","id":"p/employee#proof"});
        let two = json!({"kind":"WORKPLACE_DIRECTORY","id":"p/second#proof"});
        let plan: Plan = serde_json::from_value(json!({"mode":"ANSWER","reply":"原文答复","references":[one,two],
            "parts":[{"reply":"当前可见通讯录没有精确匹配","references":[one],"employeeLiteral":"唐木"},
                     {"reply":"第二项已核对","references":[two],"employeeLiteral":null}]})).unwrap();
        let Plan::Answer {mut parts, ..} = plan else { panic!("expected a workstation answer") };
        assert_eq!(parts[0].employee_literal.as_deref(), Some("唐木"));
        assert!(parts[1].employee_literal.is_none());
        parts[0].reply = "原声词的候选，请确认编号".into();
        let (reply, refs) = combine_parts(parts).unwrap_or_else(|error| panic!("{}", error.message));
        assert_eq!(reply, "原声词的候选，请确认编号\n\n第二项已核对");
        assert!(refs.contains(&one) && refs.contains(&two));
        let old: Plan = serde_json::from_value(json!({"mode":"ANSWER","reply":"已有精确答复","references":[one]})).unwrap();
        assert!(matches!(old, Plan::Answer {parts,..} if parts.is_empty()));
    }
