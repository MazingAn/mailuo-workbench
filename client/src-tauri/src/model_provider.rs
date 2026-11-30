mod metering;
use metering::{ContractMeter, SupplierUsage};
use crate::java_api::ApiError;
use reqwest::{Client, Url};
use serde::Deserialize;
use serde_json::{json, Map, Value};
use std::time::Duration;
use crate::{java_api::JavaApi,reply_stream::ReplySink};

const MAX_REPLY_BYTES: usize = 2 * 1024 * 1024;

fn validate_tool_calls(calls: &[Value], enabled: &[String]) -> Result<(), ApiError> {
    if calls.len() > 8 || calls.iter().any(|call| {
        call["type"].as_str() != Some("function")
        || !call["id"].as_str().is_some_and(|id| !id.is_empty() && id.len() <= 256)
        || !call["function"]["name"].as_str().is_some_and(|name| enabled.iter().any(|item| item == name))
        || !call["function"]["arguments"].as_str().is_some_and(|args| args.len() <= 32_000 && serde_json::from_str::<Value>(args).is_ok_and(|value| value.is_object()))
    }) { return Err(ApiError::new(502, "模型请求了无效或未授权的本地工具")); }
    Ok(())
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct ProviderConnection {
    pub model: String,
    route_id: String,
    version: u64,
    endpoint: String,
    api_key: Option<String>,
    options: Map<String, Value>,
}

pub(crate) struct ProviderReply {
    pub text: String,
    pub tool_calls: Vec<Value>,
    pub provider_model: Option<String>,
    pub response_id: Option<String>,
}

pub(crate) struct DirectModel<'a> {
    meter: ContractMeter<'a>,
    client: Client,
    endpoint: Url,
    connection: ProviderConnection,
}

impl<'a> DirectModel<'a> {
    pub(crate) fn new(connection: ProviderConnection, api: &'a JavaApi, generation: u64, scope: &str, id: &str) -> Result<Self, ApiError> {
        let invalid = || ApiError::new(400, "工作站下发的模型地址无效");
        let endpoint = Url::parse(&connection.endpoint).map_err(|_| invalid())?;
        let loopback = matches!(endpoint.host_str(), Some("localhost" | "127.0.0.1" | "[::1]"));
        if !(endpoint.scheme() == "https" || endpoint.scheme() == "http" && loopback)
            || endpoint.host().is_none() || !endpoint.username().is_empty() || endpoint.password().is_some()
            || endpoint.query().is_some() || endpoint.fragment().is_some()
        {
            return Err(invalid());
        }
        let client = Client::builder().connect_timeout(Duration::from_secs(12)).timeout(Duration::from_secs(120))
            .redirect(reqwest::redirect::Policy::none())
            .build().map_err(|_| ApiError::new(502, "无法初始化直连模型"))?;
        let meter = ContractMeter {api, generation, path: format!("/api/v1/contracts/model-calls/{scope}/{id}")};
        Ok(Self { client, endpoint, connection, meter })
    }

    pub(crate) fn model(&self) -> &str { &self.connection.model }

    pub(crate) async fn complete(&self, messages: Vec<Value>) -> Result<ProviderReply, ApiError> {
        self.request(messages, Vec::new(),None).await
    }

    pub(crate) async fn conversation(&self, messages: Vec<Value>, tools: Vec<Value>) -> Result<ProviderReply, ApiError> {
        self.request(messages, tools,None).await
    }
    pub(crate) async fn conversation_stream(&self,messages:Vec<Value>,tools:Vec<Value>,sink:&mut ReplySink)->Result<ProviderReply,ApiError>{self.request(messages,tools,Some(sink)).await}

    async fn request(&self, messages: Vec<Value>, tools: Vec<Value>,mut sink:Option<&mut ReplySink>) -> Result<ProviderReply, ApiError> {
        const ALLOWED: &[&str] = &["contract_read_context", "contract_validate_changes"];
        if tools.len() > ALLOWED.len() || tools.iter().any(|tool| !tool["name"].as_str().is_some_and(|name| ALLOWED.contains(&name))) {
            return Err(ApiError::new(400, "客户端请求了未开放的本地工具"));
        }
        let enabled: Vec<String> = tools.iter().filter_map(|tool| tool["name"].as_str().map(str::to_owned)).collect();
        let mut body = self.connection.options.clone();
        body.insert("model".into(), json!(self.model()));
        body.insert("stream".into(), json!(sink.is_some()));
        let message_count = messages.len();
        body.insert("messages".into(), Value::Array(messages));
        if sink.is_some() {
            body.insert("stream_options".into(), json!({"include_usage":true}));
        }
        if !tools.is_empty() {
            body.insert("tools".into(), json!(tools.into_iter().map(|tool| json!({ "type": "function", "function": tool })).collect::<Vec<_>>()));
            body.insert("tool_choice".into(), json!("auto"));
        }
        let bytes = serde_json::to_vec(&body["messages"]).map_err(|_| ApiError::new(400, "合同消息格式有误"))?.len()
            + body.get("tools").map_or(0, |tools| tools.to_string().len());
        if let Some(progress) = sink.as_deref_mut() { progress.status("thinking")?; }
        let call_id = self.meter.reserve(&self.connection.route_id, self.connection.version, bytes, message_count).await?;
        let mut usage = SupplierUsage::default();
        let result = self.send(&body, &enabled, sink, &mut usage).await;
        let settled = self.meter.settle(&call_id, &usage, result.is_ok()).await;
        if let Err(error) = settled {
            // The server retains the reservation. Never repeat a completed supplier call to deliver a receipt.
            eprintln!("Contract model receipt pending: call={}, status={}", call_id, error.status);
        }
        result
    }

    async fn send(&self, body: &Map<String, Value>, enabled: &[String], sink: Option<&mut ReplySink>,
                  usage: &mut SupplierUsage) -> Result<ProviderReply, ApiError> {
        let mut request = self.client.post(self.endpoint.clone()).header("Accept",if sink.is_some(){"text/event-stream"}else{"application/json"}).json(&body);
        if let Some(key) = self.connection.api_key.as_deref().filter(|value| !value.is_empty()) {
            request = request.bearer_auth(key);
        }
        let mut response = request.send().await.map_err(|_| ApiError::new(502, "无法从客户端连接模型供应商"))?;
        let status = response.status();
        let request_id = response.headers().get("x-request-id").and_then(|value| value.to_str().ok())
            .filter(|value| value.len() <= 256).map(str::to_owned);
        if !status.is_success() {
            let reason = match status.as_u16() {
                401 | 403 => "模型供应商拒绝了工作站下发的密钥".into(),
                429 => "模型供应商返回限流或额度不足".into(),
                code => format!("模型供应商请求失败（{code}）"),
            };
            return Err(ApiError { code:None, status: 502, message: reason, request_id });
        }
        if let Some(sink)=sink{return read_metered_stream(response,enabled,sink,Some((self.meter.api,self.meter.generation)),usage).await;}
        let mut body = Vec::new();
        while let Some(chunk) = response.chunk().await.map_err(|_| ApiError::new(502, "模型供应商响应中断"))? {
            if body.len() + chunk.len() > MAX_REPLY_BYTES {
                return Err(ApiError::new(502, "模型供应商响应超过可处理大小"));
            }
            body.extend_from_slice(&chunk);
        }
        let value: Value = serde_json::from_slice(&body).map_err(|_| ApiError::new(502, "模型供应商返回的数据格式无效"))?;
        usage.observe(&value);
        let choice = &value["choices"][0];
        let tool_calls = choice["message"]["tool_calls"].as_array().cloned().unwrap_or_default();
        validate_tool_calls(&tool_calls, enabled)?;
        let text = choice["message"]["content"].as_str().unwrap_or("");
        if choice["finish_reason"].as_str() == Some("length") || text.encode_utf16().count() > 64_000
            || text.trim().is_empty() && tool_calls.is_empty() {
            return Err(ApiError::new(502, "模型供应商未返回完整文本"));
        }
        let label = |field: &str| value[field].as_str().filter(|text| !text.is_empty() && text.len() <= 256).map(str::to_owned);
        Ok(ProviderReply { text: text.to_owned(), tool_calls, provider_model: label("model"), response_id: label("id").or(request_id) })
    }
}

struct StreamReply{ text:String,calls:Vec<Value>,finish:Option<String>,model:Option<String>,id:Option<String> }
impl StreamReply{
    fn frame(&mut self,frame:&Value,sink:&mut ReplySink)->Result<(),ApiError>{
        if frame.get("error").is_some(){return Err(ApiError::new(502,"模型流未完成，请重试"))}
        if self.model.is_none(){self.model=frame["model"].as_str().filter(|v|v.len()<=256).map(str::to_owned)}
        if self.id.is_none(){self.id=frame["id"].as_str().filter(|v|v.len()<=256).map(str::to_owned)}
        let choice=&frame["choices"][0];let delta=&choice["delta"];
        if delta["reasoning"]==true||delta["reasoning_content"].as_str().is_some_and(|v|!v.is_empty()){sink.status("thinking")?;}
        if let Some(text)=delta["content"].as_str(){self.text.push_str(text);if self.text.encode_utf16().count()>100_000{return Err(ApiError::new(502,"模型回复过长"))}sink.consume(&self.text)?;}
        if let Some(calls)=delta["tool_calls"].as_array(){sink.status("tools")?;for call in calls{
            let index=call["index"].as_u64().filter(|i|*i<8).ok_or_else(||ApiError::new(502,"模型工具序号无效"))? as usize;
            while self.calls.len()<=index{self.calls.push(json!({"id":"","type":"function","function":{"name":"","arguments":""}}));}
            for (path,piece,max) in [("id",call["id"].as_str(),256),("name",call["function"]["name"].as_str(),256),("arguments",call["function"]["arguments"].as_str(),32_000)]{
                if let Some(piece)=piece{let target=if path=="id"{&mut self.calls[index][path]}else{&mut self.calls[index]["function"][path]};let mut value=target.as_str().unwrap_or("").to_owned();value.push_str(piece);if value.len()>max{return Err(ApiError::new(502,"模型工具参数过长"))}*target=json!(value);}
            }
        }}
        if let Some(reason)=choice["finish_reason"].as_str(){self.finish=Some(reason.to_owned());}Ok(())
    }
    fn finish(self,enabled:&[String])->Result<ProviderReply,ApiError>{
        validate_tool_calls(&self.calls,enabled)?;
        if !matches!(self.finish.as_deref(),Some("stop"|"tool_calls"))||self.text.trim().is_empty()&&self.calls.is_empty(){return Err(ApiError::new(502,"模型流未返回完整回复，请重试"))}
        Ok(ProviderReply{text:self.text,tool_calls:self.calls,provider_model:self.model,response_id:self.id})
    }
}

pub(crate) async fn read_model_stream(response:reqwest::Response,enabled:&[String],sink:&mut ReplySink,session:Option<(&JavaApi,u64)>)->Result<ProviderReply,ApiError>{
    read_metered_stream(response, enabled, sink, session, &mut SupplierUsage::default()).await
}

async fn read_metered_stream(mut response: reqwest::Response, enabled: &[String], sink: &mut ReplySink,
                             session: Option<(&JavaApi,u64)>, usage: &mut SupplierUsage) -> Result<ProviderReply, ApiError> {
    sink.status("thinking")?;
    let streaming=response.headers().get("content-type").and_then(|v|v.to_str().ok()).is_some_and(|v|v.contains("text/event-stream"));
    let mut aggregate=StreamReply{text:String::new(),calls:Vec::new(),finish:None,model:None,id:None};
    let mut pending=Vec::new();let mut total=0;let mut done=false;
    while let Some(bytes)=response.chunk().await.map_err(|_|ApiError::new(502,"模型流连接中断，已收到内容尚未保存"))?{
        if let Some((api,generation))=session{if api.session_generation().await?!=generation{return Err(ApiError::new(401,"登录会话已切换"))}}
        total+=bytes.len();if total>MAX_REPLY_BYTES{return Err(ApiError::new(502,"模型流超出大小限制"))}pending.extend_from_slice(&bytes);
        if !streaming{continue}
        loop{
            let boundary=pending.windows(2).position(|v|v==b"\n\n").map(|i|(i,2)).or_else(||pending.windows(4).position(|v|v==b"\r\n\r\n").map(|i|(i,4)));
            let Some((end,separator))=boundary else{break};
            let event=std::str::from_utf8(&pending[..end]).map_err(|_|ApiError::new(502,"模型流编码无效"))?;
            let data=event.lines().filter_map(|line|line.strip_prefix("data:").map(str::trim_start)).collect::<Vec<_>>().join("\n");
            if data=="[DONE]"{done=true;break}
            if !data.is_empty(){let frame=serde_json::from_str(&data).map_err(|_|ApiError::new(502,"模型流数据无效"))?;usage.observe(&frame);aggregate.frame(&frame,sink)?;}
            pending.drain(..end+separator);
        }
        if done{break}
    }
    if !streaming{
        let value:Value=serde_json::from_slice(&pending).map_err(|_|ApiError::new(502,"供应商没有返回有效模型响应"))?;
        usage.observe(&value);
        let mut delta=value["choices"][0]["message"].clone();if let Some(calls)=delta["tool_calls"].as_array_mut(){for (index,call)in calls.iter_mut().enumerate(){call["index"]=json!(index);}}
        aggregate.frame(&json!({"id":value["id"],"model":value["model"],"choices":[{"delta":delta,"finish_reason":value["choices"][0]["finish_reason"]}]}),sink)?;done=true;
    }
    if !done{return Err(ApiError::new(502,"模型流提前结束，已收到内容尚未保存"))}aggregate.finish(enabled)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]fn streamed_tool_arguments_are_assembled_and_validated_only_when_complete(){
        let mut stream=StreamReply{text:String::new(),calls:Vec::new(),finish:None,model:None,id:None};let mut sink=ReplySink::new(None,true);
        stream.frame(&json!({"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-1","function":{"name":"contract_read_context","arguments":"{\"section\":"}}]}}]}),&mut sink).unwrap_or_else(|e|panic!("{}",e.message));
        assert!(serde_json::from_str::<Value>(stream.calls[0]["function"]["arguments"].as_str().unwrap()).is_err());assert!(stream.finish.is_none());
        stream.frame(&json!({"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"payments\"}"}}]},"finish_reason":"tool_calls"}]}),&mut sink).unwrap_or_else(|e|panic!("{}",e.message));
        let reply=stream.finish(&["contract_read_context".into()]).unwrap_or_else(|e|panic!("{}",e.message));assert_eq!(reply.tool_calls.len(),1);assert_eq!(serde_json::from_str::<Value>(reply.tool_calls[0]["function"]["arguments"].as_str().unwrap()).unwrap(),json!({"section":"payments"}));
    }
    #[test]
    fn only_declared_local_tools_with_valid_arguments_are_accepted() {
        let enabled = vec!["contract_read_context".to_owned()];
        let valid = json!({"id":"call-1","type":"function","function":{"name":"contract_read_context","arguments":"{\"section\":\"payments\"}"}});
        assert!(validate_tool_calls(&[valid.clone()], &enabled).is_ok());
        assert!(validate_tool_calls(&[valid.clone()], &[]).is_err());
        for value in [json!({"id":"call-2","type":"function","function":{"name":"register_contract","arguments":"{}"}}),
            json!({"id":"call-2","type":"function","function":{"name":"contract_read_context","arguments":"[]"}})] {
            assert!(validate_tool_calls(&[value], &enabled).is_err());
        }
        assert!(validate_tool_calls(&vec![valid; 9], &enabled).is_err());
    }
}
