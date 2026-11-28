//! 企业授权词包与个人学习；不执行合同、客户或员工写操作。
use crate::{
    contracts::Viewer,
    java_api::{ApiError, JavaApi},
};
use mailuo_speech_lexicon::{ContextPack, Feedback, LexiconStore, Query, SyncBatch, Term};
use sha2::{Digest, Sha256};
use std::sync::{Arc, Mutex};
use tauri::{AppHandle, Manager, State};

#[derive(Default)]
pub struct SpeechLexiconRuntime {
    active: tokio::sync::Mutex<Option<Cache>>,
}
struct Cache {
    generation: u64,
    store: Arc<Mutex<LexiconStore>>,
}
impl SpeechLexiconRuntime {
    // Keep the cold factory under one async lock: no second open may expire a fresh lease.
    async fn initialize_for_session<F, Fut>(
        &self,
        generation: u64,
        initialize: F,
    ) -> Result<Arc<Mutex<LexiconStore>>, ApiError>
    where
        F: FnOnce() -> Fut,
        Fut: std::future::Future<Output = Result<LexiconStore, ApiError>>,
    {
        let mut slot = self.active.lock().await;
        if let Some(cache) = slot.as_ref().filter(|cache| cache.generation == generation) {
            return Ok(cache.store.clone());
        }
        let store = Arc::new(Mutex::new(initialize().await?));
        *slot = Some(Cache {
            generation,
            store: store.clone(),
        });
        Ok(store)
    }
    pub async fn clear(&self) {
        *self.active.lock().await = None;
    }
    async fn clear_session(&self, generation: u64) {
        let mut slot = self.active.lock().await;
        if slot
            .as_ref()
            .is_some_and(|cache| cache.generation == generation)
        {
            *slot = None;
        }
    }
}
fn failure(message: impl Into<String>) -> ApiError {
    ApiError::new(409, message)
}
fn now() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as i64
}
async fn current(
    app: &AppHandle,
    api: &JavaApi,
    runtime: &SpeechLexiconRuntime,
) -> Result<(u64, Arc<Mutex<LexiconStore>>), ApiError> {
    let generation = match api.session_generation().await {
        Ok(value) => value,
        Err(error) => {
            runtime.clear().await;
            return Err(error);
        }
    };
    let store = runtime
        .initialize_for_session(generation, || async {
            let viewer: Viewer =
                JavaApi::json(api.get_for_session("/api/v1/me", generation).await?).await?;
            let owner = format!(
                "{:x}",
                Sha256::digest(format!("{}\0{}", api.server_address(), viewer.employee_id))
            );
            let root = app
                .path()
                .app_local_data_dir()
                .map_err(|_| failure("无法打开本地词库目录"))?
                .join("speech-lexicon")
                .join(&owner);
            tokio::fs::create_dir_all(&root)
                .await
                .map_err(|_| failure("无法创建本地词库目录"))?;
            let store = tokio::task::spawn_blocking(move || {
                let mut store = LexiconStore::open(&root.join("vocabulary.sqlite"), &owner)?;
                store.expire_enterprise_lease()?;
                Ok::<_, String>(store)
            })
            .await
            .map_err(|_| failure("本地词库线程中断"))?
            .map_err(failure)?;
            if api.session_generation().await? != generation {
                return Err(ApiError::new(401, "登录会话已切换"));
            }
            Ok(store)
        })
        .await?;
    Ok((generation, store))
}

async fn run<T: Send + 'static>(
    app: &AppHandle,
    api: &JavaApi,
    runtime: &SpeechLexiconRuntime,
    operation: impl FnOnce(&mut LexiconStore) -> Result<T, String> + Send + 'static,
) -> Result<T, ApiError> {
    let (generation, store) = current(app, api, runtime).await?;
    let result = tokio::task::spawn_blocking(move || {
        let mut locked = store.lock().map_err(|_| "本地词库繁忙".to_owned())?;
        operation(&mut locked)
    })
    .await
    .map_err(|_| failure("本地词库线程中断"))?
    .map_err(failure)?;
    if api.session_generation().await? != generation {
        runtime.clear_session(generation).await;
        return Err(ApiError::new(401, "登录会话已切换"));
    }
    Ok(result)
}
#[tauri::command]
pub async fn sync_speech_lexicon(
    app: AppHandle,
    api: State<'_, JavaApi>,
    runtime: State<'_, SpeechLexiconRuntime>,
) -> Result<serde_json::Value, ApiError> {
    let generation = api.session_generation().await?;
    let cursor = run(&app, &api, &runtime, |store| store.cursor()).await?;
    let batch: SyncBatch = JavaApi::json(
        api.post_long_for_session(
            "/api/v1/speech/lexicon/sync",
            &serde_json::json!({"cursor":cursor}),
            generation,
        )
        .await?,
    )
    .await?;
    if api.session_generation().await? != generation {
        return Err(ApiError::new(401, "登录会话已切换"));
    }
    let response = serde_json::json!({"cursor":batch.cursor,"reset":batch.reset,"upserts":batch.upserts.len(),"deletions":batch.deletions.len(),"leaseExpiresAt":batch.lease_expires_at});
    run(&app, &api, &runtime, move |store| {
        if store.cursor()? != cursor {
            return Err("已有较新的词库同步，请重试".into());
        }
        store.apply(batch, now())
    })
    .await?;
    Ok(response)
}
#[tauri::command]
pub async fn query_speech_lexicon(
    app: AppHandle,
    api: State<'_, JavaApi>,
    runtime: State<'_, SpeechLexiconRuntime>,
    input: Query,
) -> Result<ContextPack, ApiError> {
    run(&app, &api, &runtime, move |store| {
        store.query(&input, now())
    })
    .await
}

/// 对话复用同一份授权索引；租期失效时刷新，返回值仍只是候选，详情必须由Java重验。
pub(crate) const CONVERSATION_CANDIDATE_LIMIT: usize = 40;
pub(crate) async fn conversation_candidates(app:&AppHandle, api:&JavaApi, text:&str)->Result<ContextPack,ApiError>{
    let query=Query{text:text.chars().take(1400).collect(),related_term_ids:vec![],context_key:String::new(),include_hints:false,limit:CONVERSATION_CANDIDATE_LIMIT};
    let runtime=app.state::<SpeechLexiconRuntime>();
    let copy=query.clone();
    let mut pack=run(app,api,&runtime,move|store|store.query(&copy,now())).await?;
    if !pack.enterprise_lease_valid {
        sync_speech_lexicon(app.clone(),app.state::<JavaApi>(),app.state::<SpeechLexiconRuntime>()).await?;
        pack=run(app,api,&runtime,move|store|store.query(&query,now())).await?;
    }
    Ok(pack)
}
#[tauri::command]
pub async fn save_personal_speech_term(
    app: AppHandle,
    api: State<'_, JavaApi>,
    runtime: State<'_, SpeechLexiconRuntime>,
    term: Term,
) -> Result<(), ApiError> {
    run(&app, &api, &runtime, move |store| store.save_personal(term)).await
}
#[tauri::command]
pub async fn record_speech_lexicon_feedback(
    app: AppHandle,
    api: State<'_, JavaApi>,
    runtime: State<'_, SpeechLexiconRuntime>,
    input: Feedback,
) -> Result<bool, ApiError> {
    run(&app, &api, &runtime, move |store| {
        store.feedback(input, now())
    })
    .await
}
#[tauri::command]
pub async fn undo_speech_lexicon_feedback(
    app: AppHandle,
    api: State<'_, JavaApi>,
    runtime: State<'_, SpeechLexiconRuntime>,
    event_id: String,
) -> Result<bool, ApiError> {
    run(&app, &api, &runtime, move |store| store.undo(&event_id)).await
}
#[tauri::command]
pub async fn remove_personal_speech_term(
    app: AppHandle,
    api: State<'_, JavaApi>,
    runtime: State<'_, SpeechLexiconRuntime>,
    id: String,
) -> Result<bool, ApiError> {
    run(&app, &api, &runtime, move |store| {
        store.remove_personal(&id)
    })
    .await
}
#[tauri::command]
pub async fn reset_personal_speech_learning(
    app: AppHandle,
    api: State<'_, JavaApi>,
    runtime: State<'_, SpeechLexiconRuntime>,
) -> Result<(), ApiError> {
    run(&app, &api, &runtime, move |store| {
        store.reset_personal_learning()
    })
    .await
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};
    async fn open_counted(
        path: std::path::PathBuf,
        count: Arc<AtomicUsize>,
    ) -> Result<LexiconStore, ApiError> {
        count.fetch_add(1, Ordering::SeqCst);
        let mut store = LexiconStore::open(&path, "isolated-test").map_err(failure)?;
        store.expire_enterprise_lease().map_err(failure)?;
        tokio::time::sleep(std::time::Duration::from_millis(25)).await;
        Ok(store)
    }
    #[test]
    fn cold_sync_and_lookup_share_initialization_and_new_session_expires_old_lease() {
        let folder = tempfile::tempdir().unwrap();
        let path = folder.path().join("vocabulary.sqlite");
        let runtime = Arc::new(SpeechLexiconRuntime::default());
        let count = Arc::new(AtomicUsize::new(0));
        let executor = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap();
        executor.block_on(async {
            let runtime_a=runtime.clone();let path_a=path.clone();let count_a=count.clone();
            let first=tokio::spawn(async move{
                let store=runtime_a.initialize_for_session(1,||open_counted(path_a,count_a)).await.unwrap_or_else(|e|panic!("{}",e.message));
                let batch:SyncBatch=serde_json::from_value(serde_json::json!({"cursor":"first","reset":true,"authorizationVersion":"auth1","leaseExpiresAt":"1970-01-01T00:15:00Z","upserts":[{"id":"employee:qa","text":"王晨","aliases":[],"pronunciations":[],"kind":"EMPLOYEE","source":"directory","entityId":"qa","organizationId":"sales","version":1}],"deletions":[]})).unwrap();
                store.lock().unwrap().apply(batch,0).unwrap();store
            });
            let runtime_b=runtime.clone();let path_b=path.clone();let count_b=count.clone();
            let second=tokio::spawn(async move{runtime_b.initialize_for_session(1,||open_counted(path_b,count_b)).await.unwrap_or_else(|e|panic!("{}",e.message))});
            let first=first.await.unwrap();let second=second.await.unwrap();
            assert!(Arc::ptr_eq(&first,&second));assert_eq!(count.load(Ordering::SeqCst),1);
            let query=Query{text:"王辰".into(),related_term_ids:vec![],context_key:String::new(),include_hints:false,limit:12};
            assert_eq!(first.lock().unwrap().query(&query,1).unwrap().candidates.len(),1);
            runtime.clear().await;
            let reopened=runtime.initialize_for_session(2,||open_counted(path,count.clone())).await.unwrap_or_else(|e|panic!("{}",e.message));
            assert_eq!(count.load(Ordering::SeqCst),2);assert!(!Arc::ptr_eq(&first,&reopened));
            runtime.clear_session(1).await;
            assert_eq!(runtime.active.lock().await.as_ref().unwrap().generation,2,"旧会话迟到结果不能清空新会话缓存");
            assert!(reopened.lock().unwrap().query(&query,2).unwrap().candidates.is_empty());
            assert_eq!(reopened.lock().unwrap().cursor().unwrap().as_deref(),Some("first"));
        });
    }
}
