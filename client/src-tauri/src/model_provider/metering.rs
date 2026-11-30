use crate::java_api::{ApiError, JavaApi};
use serde::Deserialize;
use serde_json::{json, Value};
use uuid::Uuid;

pub(super) struct ContractMeter<'a> {
    pub api: &'a JavaApi,
    pub generation: u64,
    pub path: String,
}

#[derive(Default)]
pub(super) struct SupplierUsage {
    input: Option<u64>,
    output: Option<u64>,
    response_id: Option<String>,
}

impl SupplierUsage {
    pub fn observe(&mut self, frame: &Value) {
        if let Some(id) = frame["id"]
            .as_str()
            .filter(|id| !id.is_empty() && id.len() <= 256)
        {
            self.response_id = Some(id.to_owned());
        }
        let usage = &frame["usage"];
        if let (Some(input), Some(output)) = (
            usage["prompt_tokens"].as_u64(),
            usage["completion_tokens"].as_u64(),
        ) {
            self.input = Some(input);
            self.output = Some(output);
        }
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Reservation {
    call_id: String,
    replayed: bool,
    state: String,
}

impl ContractMeter<'_> {
    pub async fn reserve(
        &self,
        route: &str,
        version: u64,
        input_bytes: usize,
        count: usize,
    ) -> Result<String, ApiError> {
        let body = json!({
            "requestId": Uuid::new_v4().to_string(), "routeId": route, "routeVersion": version,
            "inputBytes": input_bytes, "messageCount": count,
        });
        let endpoint = format!("{}/reserve", self.path);
        let ticket: Reservation = JavaApi::json(
            self.api
                .post_long_for_session(&endpoint, &body, self.generation)
                .await?,
        )
        .await?;
        if ticket.replayed || ticket.state != "STARTED" || Uuid::parse_str(&ticket.call_id).is_err()
        {
            return Err(ApiError::new(409, "合同模型调用已登记，请刷新后核对"));
        }
        Ok(ticket.call_id)
    }

    pub async fn settle(
        &self,
        call_id: &str,
        usage: &SupplierUsage,
        completed: bool,
    ) -> Result<(), ApiError> {
        let endpoint = format!("{}/{call_id}/receipt", self.path);
        let receipt = json!({
            "state": if completed || usage.input.is_some() { "SUCCEEDED" } else { "UNKNOWN" },
            "inputTokens": usage.input, "outputTokens": usage.output, "responseId": usage.response_id,
        });
        match self
            .api
            .put_for_session(&endpoint, &receipt, self.generation)
            .await
        {
            Ok(_) => Ok(()),
            Err(e) if e.status >= 500 || e.status == 0 => self
                .api
                .put_for_session(&endpoint, &receipt, self.generation)
                .await
                .map(|_| ()),
            Err(e) => Err(e),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model_provider::read_metered_stream;
    use crate::reply_stream::ReplySink;
    use std::io::{Read, Write};
    use std::net::TcpListener;

    #[test]
    fn streaming_receipt_accepts_the_usage_only_frame_after_the_text() {
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}", server.local_addr().unwrap());
        let sender = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            let mut request = [0; 2048];
            socket.read(&mut request).unwrap();
            let data = [
                json!({"id":"contract-call","choices":[{"delta":{"content":"完成"},"finish_reason":"stop"}]}),
                json!({"id":"contract-call","choices":[],"usage":{"prompt_tokens":13,"completion_tokens":2}}),
            ];
            let mut body = String::new();
            for frame in data {
                body.push_str(&format!("data: {frame}\n\n"));
            }
            body.push_str("data: [DONE]\n\n");
            write!(socket, "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}", body.len(), body).unwrap();
        });
        tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap()
            .block_on(async {
                let mut usage = SupplierUsage::default();
                let response = reqwest::Client::builder()
                    .no_proxy()
                    .build()
                    .unwrap()
                    .get(url)
                    .send()
                    .await
                    .unwrap();
                let result = read_metered_stream(
                    response,
                    &[],
                    &mut ReplySink::new(None, true),
                    None,
                    &mut usage,
                )
                .await;
                assert_eq!(
                    result.unwrap_or_else(|e| panic!("{}", e.message)).text,
                    "完成"
                );
                assert_eq!((usage.input, usage.output), (Some(13), Some(2)));
                assert_eq!(usage.response_id.as_deref(), Some("contract-call"));
            });
        sender.join().unwrap();
    }

    #[test]
    fn incomplete_usage_is_unknown_and_explicit_zero_is_reported() {
        let mut usage = SupplierUsage::default();
        usage.observe(&json!({"usage":{"prompt_tokens":0}}));
        assert_eq!((usage.input, usage.output), (None, None));
        usage.observe(&json!({"usage":{"prompt_tokens":0,"completion_tokens":0}}));
        assert_eq!((usage.input, usage.output), (Some(0), Some(0)));
    }
    #[test]
    #[ignore = "requires an isolated Java ledger, a test draft and a running model"]
    fn real_contract_stream_posts_the_suppliers_receipt() {
        use crate::contracts::Login;
        use crate::model_provider::DirectModel;
        let api = JavaApi::from_env().unwrap();
        let server = reqwest::Url::parse(&api.server_address()).unwrap();
        assert_eq!(server.host_str(), Some("127.0.0.1"));
        assert_ne!(server.port_or_known_default(), Some(8080));
        let get = |key| std::env::var(key).expect("missing isolated accounting fixture");
        let id = get("MAILUO_USAGE_QA_DRAFT");
        let login = Login {
            username: get("MAILUO_USAGE_QA_USER"),
            password: get("MAILUO_USAGE_QA_PASSWORD"),
        };
        tokio::runtime::Builder::new_current_thread().enable_all().build().unwrap().block_on(async {
            api.sign_in(login).await.unwrap_or_else(|e| panic!("{} {}", e.status, e.message));
            let generation = api.session_generation().await.unwrap_or_else(|e| panic!("{}", e.message));
            let base = crate::contract_intake_commands::working_draft_path(&id).unwrap_or_else(|e| panic!("{}", e.message));
            let response = api.post_long_for_session(&format!("{base}/harness/connection"), &json!({}), generation)
                .await.unwrap_or_else(|e| panic!("{}",e.message));
            let connection = JavaApi::json(response).await.unwrap_or_else(|e| panic!("{}",e.message));
            let model = DirectModel::new(connection, &api, generation, "draft", &id).unwrap_or_else(|e| panic!("{}",e.message));
            let reply = model.conversation_stream(vec![json!({"role":"user","content":"用一句话说明验收材料需要记录日期的原因。"})],
                vec![], &mut ReplySink::new(None,true)).await.unwrap_or_else(|e| panic!("{}",e.message));
            assert!(!reply.text.trim().is_empty());
            api.sign_out().await.unwrap_or_else(|e| panic!("{}",e.message));
        });
    }
}
