use super::*;
use crate::resource_commands::{
    merge_sources, references, require_available, resolve, resolve_question,
};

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
    },
    Context {
        references: Vec<Value>,
    },
    Delegate {
        capability: String,
    },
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
        contract: Value,
        sink: &mut ReplySink,
    ) -> Result<(Value, String), ApiError> {
        let (scene, connection_path) = match self.scene {
            Scene::Intake => (
                "CONTRACT_INTAKE",
                format!("{}/harness/connection", working_draft_path(self.id)?),
            ),
            Scene::FollowUp => (
                "CONTRACT_FOLLOW_UP",
                format!("{}/follow-up/harness/connection", contract_path(self.id)?),
            ),
        };
        let path = format!("/api/v1/agent/scoped-turn/{scene}/{}", self.id);
        let previous = self.previous_sources().await?;
        let request =
            json!({"prompt":question,"references":explicit,"previousReferences":previous});
        let plan: Plan = JavaApi::json(
            api.post_long_for_session(&path, &request, self.generation)
                .await?,
        )
        .await?;
        let (mut input, context, proof) = match plan {
            Plan::Answer { mut reply, mut references, mut parts } => {
                if parts.len() > 8 { return Err(invalid_plan()); }
                if !parts.is_empty() {
                    for part in &mut parts {
                        let Some(literal) = part.employee_literal.as_deref() else { continue; };
                        let hints = crate::conversation_commands::verified_index_employee_hints(app, api, question, literal).await?;
                        if hints.is_empty() { continue; }
                        let body = json!({"literal":literal, "hints":hints});
                        let checked: Plan = JavaApi::json(api.post_long_for_session(
                            &format!("{path}/employee-candidates"), &body, self.generation).await?).await?;
                        let Plan::Answer { reply, references, .. } = checked else { return Err(invalid_plan()); };
                        part.reply = reply;
                        part.references = references;
                    }
                    (reply, references) = combine_parts(parts)?;
                }
                return self
                    .commit_answer(api, question, &reply, references, sink)
                    .await;
            }
            Plan::Context { references } => {
                let (root, proof) = context_sources(&references)?;
                let context = crate::resource_commands::resolve_planned(api, root, proof, self.generation).await?;
                (
                    json!({"queryOnly":true,"readOnly":true,"scopedTopicReferences":references}),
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
                        return self.commit_answer(api, question, "当前资料无法核实这位员工的身份，请提供工作姓名或员工编号。", vec![], sink).await;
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
        let model = DirectModel::new(connection)?;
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

    async fn previous_sources(&self) -> Result<Vec<Value>, ApiError> {
        let mut worker = Worker::start()?;
        send_frame(
            &mut worker.writer,
            json!({"type":"previous-sources","root":self.root,"session":self.session}),
        )
        .await?;
        let result = read_frame(&mut worker.reader).await?;
        worker.finish().await;
        match result {
            Frame::Sources { references } if references.len() <= 50 => Ok(references),
            _ => Err(worker_error()),
        }
    }

    async fn commit_answer(
        &self,
        api: &JavaApi,
        question: &str,
        reply: &str,
        refs: Vec<Value>,
        sink: &mut ReplySink,
    ) -> Result<(Value, String), ApiError> {
        if reply.trim().is_empty() {
            return Err(invalid_plan());
        }
        let refs = merge_sources(refs)?;
        require_available(api, &refs, self.generation).await?;
        ensure_session(api, self.generation).await?;
        let mut worker = Worker::start()?;
        let input = json!({"question":question, "references":refs});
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
