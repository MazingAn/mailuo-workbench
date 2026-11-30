use crate::{index::Index, types::*};
use rusqlite::{params, Connection, OptionalExtension};
use std::{
    collections::{HashMap, HashSet},
    path::Path,
};

pub struct LexiconStore {
    db: Connection,
    index: Index,
}
fn error(e: impl std::fmt::Display) -> String {
    format!("本地词库操作失败：{e}")
}
impl LexiconStore {
    pub fn open(path: &Path, owner: &str) -> Result<Self, String> {
        let db = Connection::open(path).map_err(error)?;
        db.busy_timeout(std::time::Duration::from_secs(3))
            .map_err(error)?;
        db.execute_batch("PRAGMA journal_mode=WAL; CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY,value TEXT NOT NULL); CREATE TABLE IF NOT EXISTS terms(id TEXT PRIMARY KEY,content TEXT NOT NULL); CREATE TABLE IF NOT EXISTS personal_terms(id TEXT PRIMARY KEY,content TEXT NOT NULL); CREATE TABLE IF NOT EXISTS feedback(event_id TEXT PRIMARY KEY,term_id TEXT NOT NULL,before_text TEXT NOT NULL,after_text TEXT NOT NULL,action TEXT NOT NULL,context_key TEXT NOT NULL,happened_at INTEGER NOT NULL,undone INTEGER NOT NULL DEFAULT 0);").map_err(error)?;
        let existing: Option<String> = db
            .query_row("SELECT value FROM meta WHERE key='owner'", [], |r| r.get(0))
            .optional()
            .map_err(error)?;
        if existing.as_deref().is_some_and(|v| v != owner) {
            return Err("词库账号或服务器不匹配".into());
        }
        db.execute(
            "INSERT OR IGNORE INTO meta(key,value) VALUES('owner',?1)",
            [owner],
        )
        .map_err(error)?;
        let mut store = Self {
            db,
            index: Index::default(),
        };
        store.reload()?;
        Ok(store)
    }
    pub fn cursor(&self) -> Result<Option<String>, String> {
        self.meta("cursor")
    }
    pub fn expire_enterprise_lease(&mut self) -> Result<(), String> {
        self.db.execute("INSERT INTO meta(key,value) VALUES('lease','0') ON CONFLICT(key) DO UPDATE SET value='0'",[]).map_err(error)?;
        Ok(())
    }
    fn meta(&self, key: &str) -> Result<Option<String>, String> {
        self.db
            .query_row("SELECT value FROM meta WHERE key=?1", [key], |r| r.get(0))
            .optional()
            .map_err(error)
    }
    fn valid(&self, now: i64) -> bool {
        self.meta("lease")
            .ok()
            .flatten()
            .and_then(|v| v.parse::<i64>().ok())
            .is_some_and(|lease| now < lease)
    }
    fn load_terms(db: &Connection) -> Result<Vec<Term>, String> {
        let mut q = db
            .prepare("SELECT content FROM terms UNION ALL SELECT content FROM personal_terms")
            .map_err(error)?;
        let mut terms = Vec::new();
        for row in q.query_map([], |r| r.get::<_, String>(0)).map_err(error)? {
            terms.push(serde_json::from_str(&row.map_err(error)?).map_err(error)?);
        }
        Ok(terms)
    }
    fn usage(db: &Connection) -> Result<HashMap<String, Usage>, String> {
        let mut usage = HashMap::<String, Usage>::new();
        let mut q=db.prepare("SELECT term_id,action,context_key,happened_at,before_text FROM feedback WHERE undone=0").map_err(error)?;
        let mut rows = q.query([]).map_err(error)?;
        while let Some(row) = rows.next().map_err(error)? {
            let u = usage.entry(row.get(0).map_err(error)?).or_default();
            u.uses += 1;
            let context = row.get::<_, String>(2).map_err(error)?;
            if row.get::<_, String>(1).map_err(error)? == "CORRECTED" {
                u.corrections += 1;
                if !context.is_empty() {
                    u.examples
                        .push((row.get(4).map_err(error)?, context.clone()));
                }
            }
            u.last_at = u.last_at.max(row.get(3).map_err(error)?);
            u.contexts.insert(context);
        }
        Ok(usage)
    }
    fn reload(&mut self) -> Result<(), String> {
        self.index = Index::build(Self::load_terms(&self.db)?, Self::usage(&self.db)?);
        Ok(())
    }
    pub fn apply(&mut self, batch: SyncBatch, now: i64) -> Result<(), String> {
        if batch.cursor.is_empty()
            || batch.cursor.len() > 200
            || batch.authorization_version.is_empty()
            || batch.upserts.len() > 50_000
            || batch.deletions.len() > 50_000
            || batch.lease_expires_at.timestamp_millis() <= now
            || batch.lease_expires_at.timestamp_millis() > now + 3_600_000
        {
            return Err("词包版本或有效期无效".into());
        }
        if !batch.reset
            && self.meta("authorization")?.as_deref() != Some(&batch.authorization_version)
        {
            return Err("授权版本变化，须完整同步".into());
        }
        if self
            .meta("lease")?
            .and_then(|v| v.parse::<i64>().ok())
            .is_some_and(|old| batch.lease_expires_at.timestamp_millis() < old)
        {
            return Err("过期词包不能覆盖较新的同步结果".into());
        }
        let mut seen = HashSet::new();
        for term in &batch.upserts {
            term.validate(false)?;
            if !seen.insert(term.id.clone()) {
                return Err("词包包含重复编号".into());
            }
        }
        if batch
            .deletions
            .iter()
            .any(|id| id.starts_with("personal:") || seen.contains(id))
        {
            return Err("词包删除项无效".into());
        }
        let mut next: HashMap<String, Term> = if batch.reset {
            HashMap::new()
        } else {
            self.index
                .terms
                .iter()
                .filter(|(_, t)| t.source != "personal")
                .map(|(id, t)| (id.clone(), t.clone()))
                .collect()
        };
        for id in &batch.deletions {
            next.remove(id);
        }
        for term in &batch.upserts {
            next.insert(term.id.clone(), term.clone());
        }
        if next.len() > 50_000 {
            return Err("词库超出容量，未安装不完整词包".into());
        }
        let mut all: Vec<Term> = next.values().cloned().collect();
        all.extend(
            self.index
                .terms
                .values()
                .filter(|t| t.source == "personal")
                .cloned(),
        );
        let index = Index::build(all, Self::usage(&self.db)?);
        let tx = self.db.transaction().map_err(error)?;
        if batch.reset {
            tx.execute("DELETE FROM terms", []).map_err(error)?;
        }
        for id in &batch.deletions {
            tx.execute("DELETE FROM terms WHERE id=?1", [id])
                .map_err(error)?;
        }
        for term in &batch.upserts {
            tx.execute("INSERT INTO terms(id,content) VALUES(?1,?2) ON CONFLICT(id) DO UPDATE SET content=excluded.content",params![term.id,serde_json::to_string(term).map_err(error)?]).map_err(error)?;
        }
        for (key, value) in [
            ("cursor", batch.cursor),
            ("authorization", batch.authorization_version),
            (
                "lease",
                batch.lease_expires_at.timestamp_millis().to_string(),
            ),
        ] {
            tx.execute("INSERT INTO meta(key,value) VALUES(?1,?2) ON CONFLICT(key) DO UPDATE SET value=excluded.value",params![key,value]).map_err(error)?;
        }
        tx.commit().map_err(error)?;
        self.index = index;
        Ok(())
    }
    pub fn query(&self, query: &Query, now: i64) -> Result<ContextPack, String> {
        let valid = self.valid(now);
        let candidates = self.index.query(query, valid, now)?;
        let mut words = Vec::new();
        let mut chars = 0;
        for row in &candidates {
            if row.score < 55.0 && row.match_kind != "RECENT" {
                continue;
            }
            for text in std::iter::once(&row.term.text).chain(row.term.aliases.iter().take(2)) {
                if chars + text.chars().count() > 600 || words.contains(text) {
                    continue;
                }
                chars += text.chars().count();
                words.push(text.clone());
            }
        }
        if query.include_hints {
            let mut common: Vec<_> = self.index.terms.values()
                .filter(|term| (term.source == "personal" || valid) && term.kind != "INDUSTRY")
                .collect();
            common.sort_by_key(|term| (
                if query.text.contains("客户") { if term.kind.starts_with("CUSTOMER") {0} else {1} }
                else if term.kind == "EMPLOYEE" {0} else {1},
                std::cmp::Reverse(self.index.usage.get(&term.id).map(|u|u.last_at).unwrap_or(0)),
                &term.id));
            let mut kinds=HashMap::<String,usize>::new();
            for term in common {
                if words.len()>=query.limit { break; }
                let count=kinds.entry(term.kind.clone()).or_default();
                if *count>=4 || words.contains(&term.text) || chars+term.text.chars().count()>600 {continue;}
                chars+=term.text.chars().count(); words.push(term.text.clone()); *count+=1;
            }
        }
        Ok(ContextPack {
            cursor: self.cursor()?,
            enterprise_lease_valid: valid,
            words,
            candidates,
        })
    }
    pub fn save_personal(&mut self, term: Term) -> Result<(), String> {
        term.validate(true)?;
        self.db.execute("INSERT INTO personal_terms(id,content) VALUES(?1,?2) ON CONFLICT(id) DO UPDATE SET content=excluded.content",params![term.id,serde_json::to_string(&term).map_err(error)?]).map_err(error)?;
        self.reload()
    }
    pub fn feedback(&mut self, input: Feedback, now: i64) -> Result<bool, String> {
        let term = self
            .index
            .terms
            .get(&input.term_id)
            .ok_or("请选择当前有权访问的词条")?;
        if term.source != "personal" && !self.valid(now) {
            return Err("企业词包已过期，请先同步".into());
        }
        if input.event_id.len() > 100
            || input.event_id.is_empty()
            || input.before.chars().count() > 200
            || input.context_key.len() > 200
            || !matches!(input.action.as_str(), "CONFIRMED" | "CORRECTED")
            || (input.after != term.text && !term.aliases.contains(&input.after))
        {
            return Err("人工确认记录无效".into());
        }
        if input.action == "CORRECTED" && term.kind != "EMPLOYEE" && term.kind != "CUSTOMER_PERSON"
        {
            let protected = |v: &str| {
                v.chars()
                    .filter(|c| {
                        c.is_ascii_digit()
                            || "零〇一二三四五六七八九十百千万亿两不没未无勿别".contains(*c)
                    })
                    .collect::<String>()
            };
            if protected(&input.before) != protected(&input.after) {
                return Err("数字、日期和否定表达不学习为自动纠错规则".into());
            }
        }
        let changed=self.db.execute("INSERT OR IGNORE INTO feedback(event_id,term_id,before_text,after_text,action,context_key,happened_at) VALUES(?1,?2,?3,?4,?5,?6,?7)",params![input.event_id,input.term_id,input.before,input.after,input.action,input.context_key,now]).map_err(error)?;
        if changed == 0 {
            let stored=self.db.query_row("SELECT term_id,before_text,after_text,action,context_key FROM feedback WHERE event_id=?1",[&input.event_id],|r|Ok((r.get::<_,String>(0)?,r.get::<_,String>(1)?,r.get::<_,String>(2)?,r.get::<_,String>(3)?,r.get::<_,String>(4)?))).map_err(error)?;
            if stored
                != (
                    input.term_id,
                    input.before,
                    input.after,
                    input.action,
                    input.context_key,
                )
            {
                return Err("同一反馈编号已用于不同内容".into());
            }
        }
        self.index.usage = Self::usage(&self.db)?;
        Ok(changed == 1)
    }
    pub fn undo(&mut self, event_id: &str) -> Result<bool, String> {
        let changed = self
            .db
            .execute(
                "UPDATE feedback SET undone=1 WHERE event_id=?1 AND undone=0",
                [event_id],
            )
            .map_err(error)?;
        self.index.usage = Self::usage(&self.db)?;
        Ok(changed == 1)
    }
    pub fn remove_personal(&mut self, id: &str) -> Result<bool, String> {
        if !id.starts_with("personal:") {
            return Err("只能删除本人个人词条".into());
        }
        let tx = self.db.transaction().map_err(error)?;
        let changed = tx
            .execute("DELETE FROM personal_terms WHERE id=?1", [id])
            .map_err(error)?;
        tx.execute("DELETE FROM feedback WHERE term_id=?1", [id])
            .map_err(error)?;
        tx.commit().map_err(error)?;
        self.reload()?;
        Ok(changed > 0)
    }
    pub fn reset_personal_learning(&mut self) -> Result<(), String> {
        let tx = self.db.transaction().map_err(error)?;
        tx.execute("DELETE FROM personal_terms", [])
            .map_err(error)?;
        tx.execute("DELETE FROM feedback", []).map_err(error)?;
        tx.commit().map_err(error)?;
        self.reload()
    }
}
