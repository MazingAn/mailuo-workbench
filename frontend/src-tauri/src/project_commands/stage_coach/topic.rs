use super::{history_scope, read_context, stage_session, ApiError, JavaApi};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    collections::HashMap,
    io::Write,
    path::Path,
    sync::{Arc, LazyLock, Mutex, Weak},
};
use tauri::{AppHandle, Manager};
use tokio::sync::Mutex as AsyncMutex;

#[derive(Default, Deserialize, Serialize)]
struct Topic {
    scope: String,
    turns: Vec<Value>,
}

fn file_error() -> ApiError {
    ApiError::new(500, "无法读取或保存本机阶段对话")
}

fn read(path: &Path, scope: String) -> Result<Topic, ApiError> {
    match std::fs::File::open(path) {
        Ok(file) => {
            let stored: Topic = serde_json::from_reader(file).map_err(|_| file_error())?;
            if stored.scope == scope {
                return Ok(stored);
            }
        }
        Err(err) if err.kind() == std::io::ErrorKind::NotFound => {}
        Err(_) => return Err(file_error()),
    }
    Ok(Topic {
        scope,
        turns: vec![],
    })
}

fn save(path: &Path, topic: &Topic) -> Result<(), ApiError> {
    let dir = path.parent().ok_or_else(file_error)?;
    std::fs::create_dir_all(dir).map_err(|_| file_error())?;
    let mut file = tempfile::NamedTempFile::new_in(dir).map_err(|_| file_error())?;
    serde_json::to_writer(&mut file, topic).map_err(|_| file_error())?;
    file.flush().map_err(|_| file_error())?;
    file.as_file().sync_all().map_err(|_| file_error())?;
    file.persist(path).map_err(|_| file_error())?;
    Ok(())
}

fn topic_lock(id: &str) -> Result<Arc<AsyncMutex<()>>, ApiError> {
    static LOCKS: LazyLock<Mutex<HashMap<String, Weak<AsyncMutex<()>>>>> =
        LazyLock::new(Mutex::default);
    let mut locks = LOCKS.lock().map_err(|_| file_error())?;
    locks.retain(|_, value| value.strong_count() > 0);
    if let Some(lock) = locks.get(id).and_then(Weak::upgrade) {
        return Ok(lock);
    }
    let lock = Arc::new(AsyncMutex::new(()));
    locks.insert(id.to_owned(), Arc::downgrade(&lock));
    Ok(lock)
}

pub(in crate::project_commands) async fn handle(
    app: &AppHandle,
    api: &JavaApi,
    project: &str,
    stage: &str,
    operation: &str,
    input: Value,
) -> Result<Value, ApiError> {
    let generation = api.session_generation().await?;
    let endpoint = format!("/api/v1/projects/{project}/execution/stages/{stage}/coach-context");
    // Serialize desktop reloads and simultaneous first-turn requests for the same stage.
    let lock = topic_lock(&format!("{project}/{stage}"))?;
    let _guard = lock.lock().await;
    let context = read_context(api, &endpoint, generation).await?;
    let reader = context["readerId"]
        .as_str()
        .filter(|s| !s.is_empty())
        .ok_or_else(|| ApiError::new(502, "未取得阶段对话的当前员工"))?;
    let step = &context["facts"]["selectedStep"];
    if context["facts"]["projectId"] != project
        || step["id"] != stage
        || !context["sources"].is_array()
        || !context["materialsReadable"].is_boolean()
    {
        return Err(ApiError::new(502, "未取得阶段授权依据"));
    }
    let id = stage_session(api.server_address(), reader, project, stage);
    let path = app
        .path()
        .app_local_data_dir()
        .map_err(|_| file_error())?
        .join("harness")
        .join("stages")
        .join(format!("{id}.json"));
    // Re-evaluate the actual documents, their contents and the reader before exposing any previous text.
    let scope = history_scope(0, &context);
    let mut topic = read(&path, scope)?;
    let choices = context["sources"].as_array().into_iter().flatten().map(|doc| {
        let preview = doc["excerpt"].as_str().filter(|text| !text.trim().is_empty()).or_else(|| doc["summary"].as_str()).unwrap_or("");
        json!({"id":doc["id"],"version":doc["version"],"title":doc["title"],"preview":preview.chars().take(96).collect::<String>()})
    }).collect::<Vec<_>>();
    let snapshot = |topic: &Topic| {
        json!({"projectName":context["facts"]["projectName"],"title":step["title"],
        "version":context["facts"]["planVersion"],"sources":choices,"turns":topic.turns})
    };
    if operation == "stage-topic" {
        return Ok(snapshot(&topic));
    }
    let start = input["intent"] == "start";
    if start && !topic.turns.is_empty() {
        return Ok(snapshot(&topic));
    }
    let turn_id = input["id"]
        .as_str()
        .filter(|id| uuid::Uuid::parse_str(id).is_ok())
        .ok_or_else(|| ApiError::new(400, "阶段对话轮次无效"))?;
    let selected = input.get("selectedSources").cloned().unwrap_or_else(|| json!([]));
    if let Some(existing) = topic.turns.iter().find(|turn| turn["id"] == turn_id) {
        if existing["question"] == input["question"] && existing["intent"] == input["intent"]
            && existing.get("selectedSources").cloned().unwrap_or_else(|| json!([])) == selected {
            return Ok(snapshot(&topic));
        }
        return Err(ApiError::new(409, "阶段对话轮次已有其他内容"));
    }
    if &input["after"]
        != topic
            .turns
            .last()
            .map(|turn| &turn["id"])
            .unwrap_or(&Value::Null)
    {
        return Err(ApiError::new(409, "阶段对话已有更新，请重新载入"));
    }
    let history = topic.turns.iter().skip(topic.turns.len().saturating_sub(4)).map(|turn| {
        let reply = &turn["reply"];
        json!({"question":turn["question"],"contextKey":reply["contextKey"],"historyId":reply["historyId"],
            "answer":reply["answer"],"nextQuestion":reply["nextQuestion"]})
    }).collect::<Vec<_>>();
    let draft = json!({"title":step["title"],"state":step["state"],"plannedOn":step["plannedOn"],
        "completedOn":step["completedOn"],"evidence":step["evidence"],"note":step["note"]});
    let request = super::request(
        json!({"intent":input["intent"],"question":input["question"],"draft":draft,"history":history,"selectedSources":selected}),
    )?;
    let reply = super::answer(
        api, project, stage, request, generation, &endpoint, &context,
    )
    .await?;
    topic.turns.push(json!({"id":turn_id,"intent":input["intent"],"question":input["question"],"selectedSources":selected,"reply":reply,
        "version":context["facts"]["planVersion"],"base":{"evidence":step["evidence"],"note":step["note"]}}));
    save(&path, &topic)?;
    Ok(snapshot(&topic))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn reload_requires_same_authorized_scope_and_replaces_atomically() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("topic.json");
        let mut topic = read(&path, "a".into()).ok().unwrap();
        topic.turns.push(json!({"id":"first"}));
        save(&path, &topic).ok().unwrap();
        assert_eq!(read(&path, "a".into()).ok().unwrap().turns.len(), 1);
        assert!(read(&path, "b".into()).ok().unwrap().turns.is_empty());
        topic.turns.push(json!({"id":"next"}));
        save(&path, &topic).ok().unwrap();
        assert_eq!(read(&path, "a".into()).ok().unwrap().turns.len(), 2);
    }
    #[test]
    fn restoring_material_requires_current_reader_stage_and_unrevoked_source_text() {
        let dir = tempfile::tempdir().unwrap();
        let context = json!({"readerId":"employee-a","facts":{"projectId":"p","selectedStep":{"id":"s"}},
            "materialsReadable":true,"sources":[{"id":"doc","excerpt":"authorized passage"}]});
        let file = |station, reader, project, stage| {
            dir.path()
                .join(stage_session(station, reader, project, stage))
        };
        let path = file("station", "employee-a", "p", "s");
        let topic = Topic {
            scope: history_scope(0, &context),
            turns: vec![json!({"reply":"authorized passage"})],
        };
        save(&path, &topic).ok().unwrap();
        for (pointer, new_value) in [
            ("/readerId", json!("employee-b")),
            ("/facts/selectedStep/id", json!("other")),
            ("/materialsReadable", json!(false)),
            ("/sources", json!([])),
            ("/sources/0/excerpt", json!("replacement")),
        ] {
            let mut current = context.clone();
            *current.pointer_mut(pointer).unwrap() = new_value;
            assert!(read(&path, history_scope(0, &current))
                .ok()
                .unwrap()
                .turns
                .is_empty());
        }
        for other in [
            file("other-station", "employee-a", "p", "s"),
            file("station", "employee-b", "p", "s"),
            file("station", "employee-a", "other-project", "s"),
            file("station", "employee-a", "p", "other-stage"),
        ] {
            assert!(read(&other, history_scope(0, &context))
                .ok()
                .unwrap()
                .turns
                .is_empty());
        }
        assert_eq!(
            read(&path, history_scope(0, &context)).ok().unwrap().turns,
            topic.turns
        );
    }

    #[test]
    fn concurrent_reopens_share_the_same_stage_lock() {
        let a = topic_lock("p/s").ok().unwrap();
        assert!(Arc::ptr_eq(&a, &topic_lock("p/s").ok().unwrap()));
        assert!(!Arc::ptr_eq(&a, &topic_lock("p/other").ok().unwrap()));
    }
}
