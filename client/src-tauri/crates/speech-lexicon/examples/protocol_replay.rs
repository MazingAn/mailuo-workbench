use mailuo_speech_lexicon::*;
use std::path::PathBuf;
fn main() {
    let args: Vec<_> = std::env::args().collect();
    assert_eq!(args.len(), 3, "需要Java协议样本目录及临时SQLite路径");
    let fixtures = PathBuf::from(&args[1]);
    let mut store = LexiconStore::open(&PathBuf::from(&args[2]), "isolated-qa/account").unwrap();
    let load = |name: &str| {
        serde_json::from_slice::<SyncBatch>(&std::fs::read(fixtures.join(name)).unwrap()).unwrap()
    };
    let full = load("full.json");
    let now = full.lease_expires_at.timestamp_millis() - 30_000;
    store.apply(full, now).unwrap();
    let query = |text: &str| Query {
        include_hints: false,
        text: text.into(),
        related_term_ids: vec![],
        context_key: String::new(),
        limit: 12,
    };
    assert_eq!(
        store
            .query(&query("联系西飞院的王辰"), now)
            .unwrap()
            .candidates
            .len(),
        2
    );
    store.apply(load("delta.json"), now + 1).unwrap();
    assert_eq!(
        store.query(&query("找王辰"), now + 1).unwrap().candidates[0]
            .term
            .text,
        "王宸"
    );
    assert!(store
        .query(&query("西飞院"), now + 1)
        .unwrap()
        .candidates
        .is_empty());
    store.apply(load("revoked.json"), now + 2).unwrap();
    assert!(store
        .query(&query("王辰质保金"), now + 2)
        .unwrap()
        .candidates
        .is_empty());
    println!("真实Java/PostgreSQL词包→Rust/SQLite→拼音候选→改名删除→撤权清理：协议联通通过");
}
