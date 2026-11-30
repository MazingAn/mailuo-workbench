use crate::contracts::{
    AppointmentInput, DirectorySnapshot, IssuedSession, Login, OrganizationInput,
    OrganizationTemplate, Viewer,
};
use reqwest::{Client, RequestBuilder, Response, Url};
use serde::{de::DeserializeOwned, Deserialize, Serialize};
use std::{io::Cursor, net::IpAddr, time::Duration};
use tokio::io::AsyncReadExt;
use tokio::sync::Mutex;
use tokio_util::io::ReaderStream;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ApiError {
    #[serde(skip_serializing_if = "hide_ui_problem_code")]
    pub(crate) code: Option<String>,
    pub status: u16,
    pub message: String,
    pub request_id: Option<String>,
}

fn hide_ui_problem_code(code: &Option<String>) -> bool {
    code.as_deref() != Some("INTENT_NOT_AUTHORIZED")
}

impl ApiError {
    pub(crate) fn new(status: u16, message: impl Into<String>) -> Self {
        Self {
            code: None,
            status,
            message: message.into(),
            request_id: None,
        }
    }

    fn unauthorized() -> Self {
        Self::new(401, "请登录公司工作站")
    }
}

#[derive(Deserialize)]
struct Problem {
    code: Option<String>,
    message: Option<String>,
}

#[derive(Default)]
struct Session {
    token: Option<String>,
    generation: u64,
}

pub struct JavaApi {
    base: Url,
    client: Client,
    upload_client: Client,
    session: Mutex<Session>,
}

fn public_service_error(code: Option<&str>) -> bool {
    matches!(code, Some("INTENT_DAILY_QUOTA" | "INTENT_NOT_AUTHORIZED" | "INTENT_NO_DEFAULT"
        | "INTENT_TIMEOUT" | "INTENT_INTERRUPTED" | "INTENT_UNAVAILABLE"
        | "INTENT_INVALID_PLAN" | "INTENT_INVALID_CONTEXT" | "MEETING_MODEL_UNAVAILABLE"))
}

impl JavaApi {
    pub fn from_env() -> Result<Self, Box<dyn std::error::Error>> {
        let address = std::env::var("MAILUO_SERVER_URL")
            .unwrap_or_else(|_| "http://127.0.0.1:8080".to_owned());
        let base = Url::parse(&address).map_err(|_| "公司工作站地址格式有误")?;
        let loopback = base.host_str().is_some_and(|host| {
            host == "localhost"
                || host
                    .trim_matches(['[', ']'])
                    .parse::<IpAddr>()
                    .is_ok_and(|ip| ip.is_loopback())
        });
        if !(base.scheme() == "https" || base.scheme() == "http" && loopback)
            || base.host().is_none()
            || !base.username().is_empty()
            || base.password().is_some()
            || base.path() != "/"
            || base.query().is_some()
            || base.fragment().is_some()
        {
            return Err("请配置公司 HTTPS 根地址，本机开发地址可用 http://127.0.0.1:8080".into());
        }
        let client = Client::builder()
            .timeout(Duration::from_secs(15))
            .redirect(reqwest::redirect::Policy::none())
            .build()?;
        let upload_client = Client::builder()
            .connect_timeout(Duration::from_secs(15))
            // 预读需要等待所有 OCR 批次，由工作站按批处理超时和失败页。
            .redirect(reqwest::redirect::Policy::none())
            .build()?;
        Ok(Self {
            base,
            client,
            upload_client,
            session: Mutex::new(Session::default()),
        })
    }

    fn endpoint(&self, path: &str) -> Url {
        let mut url = self.base.clone();
        url.set_path(path);
        url
    }

    async fn send(request: RequestBuilder) -> Result<Response, ApiError> {
        Self::send_accepting(request,"application/json").await
    }

    async fn send_accepting(request: RequestBuilder, accept: &str) -> Result<Response, ApiError> {
        let response = request
            .header("Accept", accept)
            .send()
            .await
            .map_err(|_| ApiError::new(503, "无法连接公司工作站，请稍后重试"))?;
        let status = response.status().as_u16();
        if response.status().is_success() {
            return Ok(response);
        }
        let request_id = response
            .headers()
            .get("x-request-id")
            .and_then(|header| header.to_str().ok())
            .map(str::to_owned);
        let problem = if (400..500).contains(&status) || status == 503 {
            response
                .json::<Problem>()
                .await
                .ok()
                .filter(|problem| status != 503 || public_service_error(problem.code.as_deref()))
        } else {
            None
        };
        let code = problem.as_ref().and_then(|p|p.code.clone());
        let message = problem.and_then(|p|p.message).filter(|s| !s.trim().is_empty()).unwrap_or_else(|| match status {
            401 => "请登录公司工作站".into(),
            403 => "当前账号没有操作权限".into(),
            _ => format!("工作站请求失败（{status}）"),
        });
        Err(ApiError {
            code,
            status,
            message,
            request_id,
        })
    }

    pub(crate) async fn json<T: DeserializeOwned>(response: Response) -> Result<T, ApiError> {
        response
            .json()
            .await
            .map_err(|_| ApiError::new(502, "工作站返回的数据格式无效"))
    }

    async fn authenticated(&self, request: RequestBuilder) -> Result<Response, ApiError> {
        self.authenticated_for(request, None).await
    }

    pub(crate) async fn session_generation(&self) -> Result<u64, ApiError> {
        let session = self.session.lock().await;
        session.token.as_ref().ok_or_else(ApiError::unauthorized)?;
        Ok(session.generation)
    }

    async fn authenticated_for(&self, request: RequestBuilder, expected: Option<u64>) -> Result<Response, ApiError> {
        self.authenticated_accepting(request,expected,"application/json").await
    }

    async fn authenticated_accepting(&self, request: RequestBuilder, expected: Option<u64>, accept:&str) -> Result<Response, ApiError> {
        let (token, generation) = {
            let session = self.session.lock().await;
            if expected.is_some_and(|generation| generation != session.generation) {
                return Err(ApiError::unauthorized());
            }
            (
                session.token.clone().ok_or_else(ApiError::unauthorized)?,
                session.generation,
            )
        };
        let result = Self::send_accepting(request.bearer_auth(token),accept).await;
        let mut session = self.session.lock().await;
        if generation != session.generation {
            return Err(ApiError::unauthorized());
        }
        if result
            .as_ref()
            .err()
            .is_some_and(|error| error.status == 401)
        {
            session.token = None;
            session.generation += 1;
        }
        result
    }

    pub async fn sign_in(&self, login: Login) -> Result<Viewer, ApiError> {
        let generation = {
            let mut session = self.session.lock().await;
            session.generation += 1;
            session.token = None;
            session.generation
        };
        let issued: IssuedSession = Self::json(
            Self::send(
                self.client
                    .post(self.endpoint("/api/v1/auth/login"))
                    .json(&login),
            )
            .await?,
        )
        .await?;
        let viewer = Self::json(
            Self::send(
                self.client
                    .get(self.endpoint("/api/v1/me"))
                    .bearer_auth(&issued.access_token),
            )
            .await?,
        )
        .await?;
        let mut session = self.session.lock().await;
        if generation != session.generation {
            return Err(ApiError::unauthorized());
        }
        session.token = Some(issued.access_token);
        Ok(viewer)
    }

    pub async fn viewer(&self) -> Result<Viewer, ApiError> {
        Self::json(
            self.authenticated(self.client.get(self.endpoint("/api/v1/me")))
                .await?,
        )
        .await
    }

    pub async fn sign_out(&self) -> Result<(), ApiError> {
        let token = {
            let mut session = self.session.lock().await;
            session.generation += 1;
            session.token.take()
        };
        if let Some(token) = token {
            Self::send(
                self.client
                    .post(self.endpoint("/api/v1/auth/logout"))
                    .bearer_auth(token),
            )
            .await?;
        }
        Ok(())
    }

    pub async fn directory(&self) -> Result<DirectorySnapshot, ApiError> {
        Self::json(
            self.authenticated(self.client.get(self.endpoint("/api/v1/admin/directory")))
                .await?,
        )
        .await
    }

    pub(crate) async fn post(
        &self,
        path: &str,
        body: &impl Serialize,
    ) -> Result<Response, ApiError> {
        self.authenticated(self.client.post(self.endpoint(path)).json(body))
            .await
    }

    pub(crate) async fn post_contract_file(
        &self, path: &str, metadata: &impl Serialize, attachment: crate::contract_attachment::Attachment,
    ) -> Result<Response, ApiError> {
        let data = serde_json::to_vec(metadata).map_err(|_| ApiError::new(400, "合同上传元数据无效"))?;
        if data.len() > 1024 * 1024 {
            return Err(ApiError::new(400, "合同上传元数据长度无效"));
        }
        let mut prefix = (data.len() as u32).to_be_bytes().to_vec();
        prefix.extend(data);
        let size = attachment.file.metadata().await.map_err(|_| ApiError::new(500, "无法读取合同附件"))?.len();
        let length = prefix.len() as u64 + size;
        let input = Cursor::new(prefix).chain(attachment.file);
        let request = self.upload_client.post(self.endpoint(path))
            .header(reqwest::header::CONTENT_TYPE, "application/octet-stream")
            .header(reqwest::header::CONTENT_LENGTH, length)
            .body(reqwest::Body::wrap_stream(ReaderStream::with_capacity(input, 64 * 1024)));
        self.authenticated_for(request, Some(attachment.generation)).await
    }

    pub(crate) async fn post_long(&self, path: &str, body: &impl Serialize) -> Result<Response, ApiError> {
        self.authenticated(self.upload_client.post(self.endpoint(path)).json(body)).await
    }

    pub(crate) async fn post_completion_for_attempt(&self, path: &str, attempt: u64, body: &impl Serialize, generation: u64) -> Result<Response, ApiError> {
        self.authenticated_for(self.upload_client.post(self.endpoint(path)).query(&[("attempt", attempt)]).json(body), Some(generation)).await
    }

    pub(crate) async fn post_long_for_session(
        &self, path: &str, body: &impl Serialize, generation: u64,
    ) -> Result<Response, ApiError> {
        self.authenticated_for(self.upload_client.post(self.endpoint(path)).json(body), Some(generation)).await
    }

    pub(crate) async fn post_stream_for_session(&self,path:&str,body:&impl Serialize,generation:u64)->Result<Response,ApiError>{
        self.authenticated_accepting(self.upload_client.post(self.endpoint(path)).json(body),Some(generation),"application/x-ndjson").await
    }
    pub(crate) async fn post_events_for_session(&self,path:&str,body:&impl Serialize,generation:u64)->Result<Response,ApiError>{
        self.authenticated_accepting(self.upload_client.post(self.endpoint(path)).json(body),Some(generation),"text/event-stream").await
    }

    pub(crate) async fn get_for_session(&self, path: &str, generation: u64) -> Result<Response, ApiError> {
        self.get_with_query_for_session(path, &[], generation).await
    }
    pub(crate) async fn put_for_session(&self, path: &str, body: &impl Serialize, generation: u64) -> Result<Response, ApiError> {
        self.authenticated_for(self.client.put(self.endpoint(path)).json(body), Some(generation)).await
    }

    pub(crate) async fn get_with_query_for_session(
        &self, path: &str, query: &[(&str, &str)], generation: u64,
    ) -> Result<Response, ApiError> {
        self.authenticated_for(self.client.get(self.endpoint(path)).query(query), Some(generation)).await
    }

    pub(crate) fn server_address(&self) -> &str {
        self.base.as_str()
    }

    pub(crate) async fn delete(&self, path: &str) -> Result<Response, ApiError> {
        self.authenticated(self.client.delete(self.endpoint(path))).await
    }

    pub(crate) async fn delete_query(&self, path: &str, query: &impl Serialize) -> Result<Response, ApiError> {
        self.authenticated(self.client.delete(self.endpoint(path)).query(query)).await
    }

    pub(crate) async fn get_by_id(&self, path: &str, id: &str) -> Result<Response, ApiError> {
        let url = self.endpoint_with_segment(path, id)?;
        self.authenticated(self.client.get(url)).await
    }

    pub(crate) async fn get(&self, path: &str) -> Result<Response, ApiError> {
        self.authenticated(self.client.get(self.endpoint(path)))
            .await
    }

    pub(crate) async fn get_contract_original(
        &self, path: &str, revision: Option<u64>, generation: u64,
    ) -> Result<Response, ApiError> {
        let mut request = self.upload_client.get(self.endpoint(path));
        if let Some(revision) = revision {
            request = request.query(&[("revision", revision)]);
        }
        self.authenticated_for(request, Some(generation)).await
    }

    pub(crate) async fn put(&self, path: &str, body: &impl Serialize) -> Result<Response, ApiError> {
        self.put_at(self.endpoint(path), body).await
    }

    pub(crate) async fn put_at(&self, endpoint: Url, body: &impl Serialize) -> Result<Response, ApiError> {
        self.authenticated(self.client.put(endpoint).json(body))
            .await
    }

    pub(crate) fn endpoint_with_segment(&self, path: &str, id: &str) -> Result<Url, ApiError> {
        if id.is_empty() || id == "." || id == ".." || id.chars().any(char::is_control) {
            return Err(ApiError::new(400, "记录标识无效"));
        }
        let mut endpoint = self.endpoint(path);
        endpoint.path_segments_mut().map_err(|_| ApiError::new(500, "工作站地址无效"))?.push(id);
        Ok(endpoint)
    }

    pub(crate) async fn get_query(
        &self,
        path: &str,
        query: &impl Serialize,
    ) -> Result<Response, ApiError> {
        self.authenticated(self.client.get(self.endpoint(path)).query(query))
            .await
    }

    pub(crate) async fn put_query(
        &self,
        path: &'static str,
        query: &impl Serialize,
        body: &impl Serialize,
    ) -> Result<Response, ApiError> {
        self.authenticated(self.client.put(self.endpoint(path)).query(query).json(body))
            .await
    }

    pub async fn appoint(&self, input: AppointmentInput) -> Result<(), ApiError> {
        self.authenticated(
            self.client
                .post(self.endpoint("/api/v1/admin/appointments"))
                .json(&input),
        )
        .await?;
        Ok(())
    }

    pub async fn organization_templates(&self) -> Result<Vec<OrganizationTemplate>, ApiError> {
        let endpoint = self.endpoint("/api/v1/templates/organizations");
        Self::json(self.authenticated(self.client.get(endpoint)).await?).await
    }

    pub async fn create_organization(&self, input: OrganizationInput) -> Result<(), ApiError> {
        let endpoint = self.endpoint("/api/v1/admin/organizations");
        self.authenticated(self.client.post(endpoint).json(&input))
            .await?;
        Ok(())
    }

    pub async fn update_organization(&self, input: OrganizationInput) -> Result<(), ApiError> {
        let endpoint = self.endpoint("/api/v1/admin/organizations/update");
        self.authenticated(self.client.post(endpoint).json(&input))
            .await?;
        Ok(())
    }
}

#[cfg(test)]
mod transport_tests {
    #[test]
    fn only_model_access_denial_exposes_a_problem_code_to_the_ui() {
        for code in [Some("INTENT_NOT_AUTHORIZED"), Some("FORBIDDEN"), Some("CONFLICT"), Some("INTENT_DAILY_QUOTA"), None] {
            let mut error = super::ApiError::new(403, "request refused");
            error.code = code.map(str::to_owned);
            let payload = serde_json::to_value(error).unwrap();
            assert_eq!(payload.get("code").and_then(|v| v.as_str()), code.filter(|c| *c == "INTENT_NOT_AUTHORIZED"));
        }
    }

    #[test]
    fn quota_and_timeout_explain_distinct_failures_without_exposing_upstream_messages() {
        assert!(super::public_service_error(Some("INTENT_DAILY_QUOTA")));
        assert!(super::public_service_error(Some("INTENT_TIMEOUT")));
        assert!(!super::public_service_error(Some("INTENT_PROVIDER_INTERNAL")));
        assert!(!super::public_service_error(None));
    }

    use super::*;
    #[test]
    fn streaming_request_accepts_ndjson_while_regular_requests_keep_json(){
        use std::io::{Read,Write};
        let listener=std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address=listener.local_addr().unwrap();
        let server=std::thread::spawn(move||{
            let mut accepted=Vec::new();
            for expected in ["application/x-ndjson","application/json"] {
                let (mut socket,_)=listener.accept().unwrap();socket.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
                let mut request=Vec::new();let mut byte=[0u8;1];
                while !request.ends_with(b"\r\n\r\n"){socket.read_exact(&mut byte).unwrap();request.push(byte[0]);}
                let headers=String::from_utf8(request).unwrap().to_ascii_lowercase();
                let length=headers.lines().find_map(|l|l.strip_prefix("content-length: ")).unwrap().parse::<usize>().unwrap();
                socket.read_exact(&mut vec![0;length]).unwrap();
                let accept=headers.lines().find_map(|l|l.strip_prefix("accept: ")).unwrap().to_owned();
                assert!(headers.contains("authorization: bearer fixture-session"));
                let status=if accept==expected {"200 OK"}else{"406 Not Acceptable"};
                let body="{\"done\":true}\n";
                write!(socket,"HTTP/1.1 {status}\r\nContent-Type: {expected}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",body.len()).unwrap();
                accepted.push(accept);
            }
            accepted
        });
        tauri::async_runtime::block_on(async{
            let api=JavaApi{base:Url::parse(&format!("http://{address}")).unwrap(),client:Client::new(),upload_client:Client::new(),session:Mutex::new(Session{token:Some("fixture-session".into()),generation:7})};
            let body=serde_json::json!({"operation":"synthesize-stream"});
            let streamed=api.post_stream_for_session("/api/v1/speech/stream",&body,7).await.unwrap_or_else(|e|panic!("stream HTTP {}",e.status));
            assert_eq!(streamed.headers()["content-type"],"application/x-ndjson");
            assert_eq!(streamed.text().await.unwrap(),"{\"done\":true}\n");
            let regular=api.post_long_for_session("/api/v1/speech",&serde_json::json!({"operation":"status"}),7).await.unwrap_or_else(|e|panic!("regular HTTP {}",e.status));
            assert_eq!(regular.status(),200);
        });
        assert_eq!(server.join().unwrap(),vec!["application/x-ndjson","application/json"]);
    }
}
