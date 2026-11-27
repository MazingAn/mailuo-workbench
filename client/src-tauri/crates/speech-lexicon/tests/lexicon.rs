use chrono::{TimeZone, Utc};
use mailuo_speech_lexicon::*;
fn term(id: &str, name: &str) -> Term {
    Term {
        id: id.into(),
        text: name.into(),
        aliases: vec![],
        pronunciations: vec![],
        kind: "EMPLOYEE".into(),
        source: "directory".into(),
        entity_id: Some(id.into()),
        organization_id: Some("sales".into()),
        version: 1,
    }
}
fn batch(terms: Vec<Term>, reset: bool) -> SyncBatch {
    SyncBatch {
        cursor: "a".into(),
        reset,
        authorization_version: "auth1".into(),
        lease_expires_at: Utc.timestamp_millis_opt(900_000).unwrap(),
        upserts: terms,
        deletions: vec![],
    }
}
fn query(text: &str) -> Query {
    Query {
        text: text.into(),
        related_term_ids: vec![],
        context_key: String::new(),
        include_hints: false,
        limit: 12,
    }
}
fn opened() -> (tempfile::TempDir, LexiconStore) {
    let folder = tempfile::tempdir().unwrap();
    let store =
        LexiconStore::open(&folder.path().join("lexicon.sqlite"), "company/account").unwrap();
    (folder, store)
}
#[test]
fn real_sqlite_persists_and_keeps_accounts_separate() {
    let (folder, mut store) = opened();
    store
        .apply(batch(vec![term("employee:1", "王晨")], true), 0)
        .unwrap();
    drop(store);
    let store =
        LexiconStore::open(&folder.path().join("lexicon.sqlite"), "company/account").unwrap();
    assert_eq!(
        store.query(&query("王辰"), 1).unwrap().candidates[0]
            .term
            .text,
        "王晨"
    );
    assert!(LexiconStore::open(&folder.path().join("lexicon.sqlite"), "another/account").is_err());
}
#[test]
fn homophones_remain_candidates_and_task_scope_breaks_ties() {
    let (_folder, mut store) = opened();
    store
        .apply(
            batch(
                vec![term("employee:1", "王晨"), term("employee:2", "王宸")],
                true,
            ),
            0,
        )
        .unwrap();
    let mut q = query("请找王辰跟进");
    q.related_term_ids = vec!["employee:2".into()];
    let pack = store.query(&q, 1).unwrap();
    assert_eq!(pack.candidates[0].term.id, "employee:2");
    assert!(pack.candidates.iter().all(|c| c.requires_confirmation));
}
#[test]
fn aliases_and_explicit_polyphonic_readings_are_resolved() {
    let (_folder, mut store) = opened();
    let mut company = term("customer:1", "西安示例学院");
    company.aliases = vec!["西飞院".into()];
    let mut person = term("employee:2", "单宁");
    person.pronunciations = vec!["shan ning".into()];
    store.apply(batch(vec![company, person], true), 0).unwrap();
    assert_eq!(
        store.query(&query("联系西飞院"), 1).unwrap().candidates[0].match_kind,
        "ALIAS"
    );
    assert_eq!(
        store.query(&query("找山宁"), 1).unwrap().candidates[0]
            .term
            .text,
        "单宁"
    );
}
#[test]
fn deletions_revocation_and_expired_lease_remove_enterprise_candidates() {
    let (_folder, mut store) = opened();
    store
        .apply(batch(vec![term("employee:1", "王晨")], true), 0)
        .unwrap();
    assert!(store
        .query(&query("王晨"), 900_000)
        .unwrap()
        .candidates
        .is_empty());
    let mut remove = batch(vec![], false);
    remove.deletions = vec!["employee:1".into()];
    store.apply(remove, 1).unwrap();
    assert!(store
        .query(&query("王晨"), 2)
        .unwrap()
        .candidates
        .is_empty());
    store
        .apply(batch(vec![term("employee:1", "王晨")], true), 3)
        .unwrap();
    let mut reset = batch(vec![], true);
    reset.authorization_version = "auth2".into();
    store.apply(reset, 4).unwrap();
    assert!(store
        .query(&query("王晨"), 5)
        .unwrap()
        .candidates
        .is_empty());
}
#[test]
fn failed_package_never_replaces_valid_sqlite_or_index() {
    let (_folder, mut store) = opened();
    store
        .apply(batch(vec![term("employee:1", "王晨")], true), 0)
        .unwrap();
    let mut invalid = batch(vec![term("employee:2", "")], true);
    invalid.cursor = "bad".into();
    assert!(store.apply(invalid, 1).is_err());
    assert_eq!(store.cursor().unwrap().unwrap(), "a");
    assert_eq!(
        store.query(&query("王晨"), 2).unwrap().candidates[0]
            .term
            .text,
        "王晨"
    );
    let mut delta = batch(vec![], false);
    delta.authorization_version = "auth2".into();
    assert!(store.apply(delta, 3).is_err());
}
#[test]
fn personal_feedback_is_idempotent_undoable_and_only_affects_ranking() {
    let (_folder, mut store) = opened();
    store
        .apply(
            batch(
                vec![term("employee:1", "王晨"), term("employee:2", "王宸")],
                true,
            ),
            0,
        )
        .unwrap();
    let event = Feedback {
        event_id: "event-1".into(),
        term_id: "employee:2".into(),
        before: "王辰".into(),
        after: "王宸".into(),
        action: "CORRECTED".into(),
        context_key: "project:1".into(),
    };
    assert!(store.feedback(event.clone(), 1).unwrap());
    let score = store.query(&query("王辰"), 2).unwrap().candidates[0].score;
    assert!(!store.feedback(event, 1).unwrap());
    assert_eq!(
        store.query(&query("王辰"), 2).unwrap().candidates[0].score,
        score
    );
    assert!(store
        .query(&query(""), 2)
        .unwrap()
        .words
        .contains(&"王宸".into()));
    assert!(store.undo("event-1").unwrap());
    assert!(store.query(&query(""), 3).unwrap().words.is_empty());
}
#[test]
fn personal_words_survive_enterprise_reset_and_numbers_are_not_learned() {
    let (_folder, mut store) = opened();
    let mut personal = term("personal:x", "航电联调");
    personal.kind = "PERSONAL".into();
    personal.source = "personal".into();
    personal.entity_id = None;
    personal.organization_id = None;
    store.save_personal(personal).unwrap();
    store.apply(batch(vec![], true), 0).unwrap();
    assert_eq!(
        store.query(&query("航电连调"), 900_001).unwrap().candidates[0]
            .term
            .text,
        "航电联调"
    );
    let mut date = term("personal:y", "六年");
    date.kind = "PERSONAL".into();
    date.source = "personal".into();
    date.entity_id = None;
    date.organization_id = None;
    store.save_personal(date).unwrap();
    assert!(store
        .feedback(
            Feedback {
                event_id: "e".into(),
                term_id: "personal:y".into(),
                before: "一年".into(),
                after: "六年".into(),
                action: "CORRECTED".into(),
                context_key: String::new()
            },
            1
        )
        .is_err());
}
#[test]
fn old_response_cannot_roll_back_newer_projection() {
    let (_folder, mut store) = opened();
    let mut newer = batch(vec![term("employee:1", "王晨")], true);
    newer.lease_expires_at = Utc.timestamp_millis_opt(950_000).unwrap();
    store.apply(newer, 0).unwrap();
    assert!(store.apply(batch(vec![], true), 1).is_err());
}
#[test]
fn feedback_reuse_with_different_payload_is_rejected_and_reset_preserves_enterprise() {
    let (_folder, mut store) = opened();
    store
        .apply(
            batch(
                vec![term("employee:1", "王晨"), term("employee:2", "王宸")],
                true,
            ),
            0,
        )
        .unwrap();
    let event = Feedback {
        event_id: "event-1".into(),
        term_id: "employee:1".into(),
        before: "王辰".into(),
        after: "王晨".into(),
        action: "CORRECTED".into(),
        context_key: String::new(),
    };
    store.feedback(event.clone(), 1).unwrap();
    let mut forged = event;
    forged.term_id = "employee:2".into();
    forged.after = "王宸".into();
    assert!(store.feedback(forged, 2).is_err());
    store.reset_personal_learning().unwrap();
    assert!(store.query(&query(""), 3).unwrap().words.is_empty());
    assert_eq!(
        store.query(&query("王晨"), 4).unwrap().candidates[0]
            .term
            .text,
        "王晨"
    );
    assert!(store.remove_personal("employee:1").is_err());
}
#[test]
fn synced_terms_cannot_impersonate_personal_terms_to_bypass_expiry() {
    let (_folder, mut store) = opened();
    let mut forged = term("employee:1", "王晨");
    forged.source = "personal".into();
    assert!(store.apply(batch(vec![forged], true), 0).is_err());
}
#[test]
fn learned_name_alias_is_context_scoped_and_undo_removes_it() {
    let (_folder, mut store) = opened();
    store
        .apply(batch(vec![term("employee:1", "王晨")], true), 0)
        .unwrap();
    store
        .feedback(
            Feedback {
                event_id: "alias".into(),
                term_id: "employee:1".into(),
                before: "小王".into(),
                after: "王晨".into(),
                action: "CORRECTED".into(),
                context_key: "project:a".into(),
            },
            1,
        )
        .unwrap();
    let mut q = query("让小王处理");
    q.context_key = "project:a".into();
    let result = store.query(&q, 2).unwrap();
    assert_eq!(result.candidates[0].match_kind, "LEARNED");
    assert!(result.candidates[0].requires_confirmation);
    q.context_key = "project:b".into();
    assert!(store.query(&q, 2).unwrap().candidates.is_empty());
    store.undo("alias").unwrap();
    q.context_key = "project:a".into();
    assert!(store.query(&q, 3).unwrap().candidates.is_empty());
}
#[test]
fn exact_name_does_not_bypass_entity_confirmation() {
    let (_folder, mut store) = opened();
    store
        .apply(
            batch(
                vec![term("employee:1", "王晨"), term("employee:2", "王晨")],
                true,
            ),
            0,
        )
        .unwrap();
    let result = store.query(&query("王晨"), 1).unwrap();
    assert_eq!(result.candidates.len(), 2);
    assert!(result.candidates.iter().all(|v| v.requires_confirmation));
}
#[test]
fn new_login_requires_fresh_enterprise_sync_without_losing_personal_data() {
    let (_folder, mut store) = opened();
    store
        .apply(batch(vec![term("employee:1", "王晨")], true), 0)
        .unwrap();
    store.expire_enterprise_lease().unwrap();
    assert!(store
        .query(&query("王晨"), 1)
        .unwrap()
        .candidates
        .is_empty());
    assert_eq!(store.cursor().unwrap().unwrap(), "a");
    store.apply(batch(vec![], false), 2).unwrap();
    assert_eq!(
        store.query(&query("王晨"), 3).unwrap().candidates[0]
            .term
            .text,
        "王晨"
    );
}
#[test]
fn retrieval_measurement_10k_terms() {
    let (_folder, mut store) = opened();
    let mut terms: Vec<_> = (0..10_000)
        .map(|i| term(&format!("employee:{i}"), &format!("示例员工{i}")))
        .collect();
    terms.push(term("employee:target", "王晨"));
    let started = std::time::Instant::now();
    store.apply(batch(terms, true), 0).unwrap();
    let build = started.elapsed();
    let mut elapsed = vec![];
    for _ in 0..100 {
        let start = std::time::Instant::now();
        let result = store.query(&query("让王辰核对质保金"), 1).unwrap();
        assert!(result
            .candidates
            .iter()
            .any(|v| v.term.id == "employee:target"));
        elapsed.push(start.elapsed().as_micros());
    }
    elapsed.sort();
    println!(
        "10k词SQLite安装与建索引={build:?}; 热态检索P50={}us P95={}us",
        elapsed[50], elapsed[95]
    );
}

#[test]
fn preparation_adds_authorized_identity_hints_without_fabricating_post_matches() {
    let (_folder, mut store)=opened();
    let mut customer=term("customer:1","吝科"); customer.kind="CUSTOMER_PERSON".into();customer.source="crm".into();
    store.apply(batch(vec![term("employee:1","王臣"),customer],true),0).unwrap();
    let mut before=query("");before.include_hints=true;before.related_term_ids=vec!["employee:1".into()];
    let pack=store.query(&before,1).unwrap();assert!(pack.words.contains(&"王臣".into()));assert!(pack.words.contains(&"吝科".into()));
    let unrelated=store.query(&query("明天上午开会"),1).unwrap();assert!(unrelated.candidates.is_empty());
    store.expire_enterprise_lease().unwrap();assert!(store.query(&before,1).unwrap().words.is_empty());
}

#[test]
fn employee_homophone_and_customer_regional_sound_are_distinct_candidates() {
    let (_folder, mut store)=opened();let mut customer=term("customer:1","吝科");customer.kind="CUSTOMER_PERSON".into();customer.source="crm".into();
    store.apply(batch(vec![term("employee:1","王臣"),customer],true),0).unwrap();
    let staff=store.query(&query("王晨是我们公司的员工吗"),1).unwrap();assert_eq!(staff.candidates[0].term.text,"王臣");assert_eq!(staff.candidates[0].match_kind,"HOMOPHONE");
    let customer=store.query(&query("客户宁科是谁"),1).unwrap();assert_eq!(customer.candidates[0].term.text,"吝科");assert_eq!(customer.candidates[0].match_kind,"NEAR_PHONETIC");assert!(customer.candidates[0].requires_confirmation);
}
