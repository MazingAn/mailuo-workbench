//! 验收用真实 SQLite/内存索引探针：授权快照只经 stdin，不记录完整企业词包。
use mailuo_speech_lexicon::{LexiconStore, Query, SyncBatch};
use std::io::{self, BufRead, Write};
fn main() {
    let folder = tempfile::tempdir().unwrap();
    let mut store = LexiconStore::open(&folder.path().join("probe.sqlite"), "isolated-pipeline-probe").unwrap();
    let mut lines = io::stdin().lock().lines();
    let batch: SyncBatch = serde_json::from_str(&lines.next().unwrap().unwrap()).unwrap();
    let count = batch.upserts.len();
    let now = || std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_millis() as i64;
    let started = std::time::Instant::now();
    store.apply(batch, now()).unwrap();
    println!("{}", serde_json::json!({"ready":true,"terms":count,"installMs":started.elapsed().as_secs_f64()*1000.0}));
    io::stdout().flush().unwrap();
    for line in lines {
        let query: Query = serde_json::from_str(&line.unwrap()).unwrap();
        let started = std::time::Instant::now();
        let pack = store.query(&query, now()).unwrap();
        println!("{}", serde_json::json!({"pack":pack,"lookupMs":started.elapsed().as_secs_f64()*1000.0}));
        io::stdout().flush().unwrap();
    }
}
