use crate::types::*;
use pinyin::ToPinyin;
use std::collections::{BTreeSet, HashMap};
use unicode_normalization::UnicodeNormalization;

pub fn normalized(text: &str) -> String {
    text.nfkc()
        .flat_map(char::to_lowercase)
        .filter(|c| !c.is_whitespace())
        .collect()
}
pub fn phonetic(text: &str) -> String {
    text.nfkc()
        .flat_map(|c| match c.to_pinyin() {
            Some(p) => p.plain().chars().collect::<Vec<_>>(),
            None => c.to_lowercase().collect(),
        })
        .filter(|c| c.is_alphanumeric())
        .map(|c| if c == 'ü' || c == 'Ü' { 'v' } else { c })
        .collect()
}
fn fuzzy(text: &str) -> String {
    text.replace("zh", "z")
        .replace("ch", "c")
        .replace("sh", "s")
        .replace("ng", "n")
        .replace('l', "n")
}

impl Candidate {
    /// The normal index also finds names embedded in a sentence. A CRM lookup compares the entire supplied name.
    pub fn whole_name_match(&self, literal: &str) -> Option<&'static str> {
        if !matches!(self.match_kind.as_str(), "EXACT" | "ALIAS" | "HOMOPHONE" | "NEAR_PHONETIC") {
            return None;
        }
        let text = normalized(literal);
        if text.is_empty() { return None; }
        if normalized(&self.term.text) == text { return Some("EXACT"); }
        if self.term.aliases.iter().any(|alias| normalized(alias) == text) { return Some("ALIAS"); }
        let sound = phonetic(&text);
        if sound.is_empty() { return None; }
        let sounds = std::iter::once(&self.term.text).chain(&self.term.aliases)
            .chain(&self.term.pronunciations).map(|name| phonetic(name));
        if sounds.clone().any(|other| other == sound) { return Some("HOMOPHONE"); }
        let near = fuzzy(&sound);
        sounds.into_iter().any(|other| fuzzy(&other) == near).then_some("NEAR_PHONETIC")
    }
}

#[derive(Default)]
pub struct Index {
    pub terms: HashMap<String, Term>,
    grams: HashMap<String, BTreeSet<String>>,
    sounds: HashMap<String, BTreeSet<String>>,
    near_sounds: HashMap<String, BTreeSet<String>>,
    pub usage: HashMap<String, Usage>,
}
impl Index {
    pub fn build(terms: Vec<Term>, usage: HashMap<String, Usage>) -> Self {
        let mut index = Self {
            usage,
            ..Self::default()
        };
        for term in terms {
            for text in std::iter::once(&term.text).chain(term.aliases.iter()) {
                let chars: Vec<char> = normalized(text).chars().collect();
                for pair in chars.windows(2) {
                    index
                        .grams
                        .entry(pair.iter().collect())
                        .or_default()
                        .insert(term.id.clone());
                }
                let sound = phonetic(text);
                index
                    .sounds
                    .entry(sound.clone())
                    .or_default()
                    .insert(term.id.clone());
                index
                    .near_sounds
                    .entry(fuzzy(&sound))
                    .or_default()
                    .insert(term.id.clone());
            }
            for sound in &term.pronunciations {
                let sound = phonetic(sound);
                index
                    .sounds
                    .entry(sound.clone())
                    .or_default()
                    .insert(term.id.clone());
                index
                    .near_sounds
                    .entry(fuzzy(&sound))
                    .or_default()
                    .insert(term.id.clone());
            }
            index.terms.insert(term.id.clone(), term);
        }
        index
    }
    pub fn query(
        &self,
        query: &Query,
        enterprise_valid: bool,
        now: i64,
    ) -> Result<Vec<Candidate>, String> {
        if query.text.chars().count() > 1500
            || query.related_term_ids.len() > 100
            || query.limit > 40
            || query.limit == 0
            || query.context_key.len() > 200
        {
            return Err("词汇查询范围无效".into());
        }
        let text = normalized(&query.text);
        let chars: Vec<char> = text.chars().collect();
        let syllables: Vec<String> = chars.iter().map(|c| phonetic(&c.to_string())).collect();
        let mut matches: HashMap<String, (&str, f64)> = HashMap::new();
        let mut hit = |ids: Option<&BTreeSet<String>>, kind: &'static str, score: f64| {
            if let Some(ids) = ids {
                for id in ids.iter().take(512) {
                    matches
                        .entry(id.clone())
                        .and_modify(|v| {
                            if score > v.1 {
                                *v = (kind, score)
                            }
                        })
                        .or_insert((kind, score));
                }
            }
        };
        hit(self.sounds.get(&phonetic(&text)), "HOMOPHONE", 80.0);
        for length in 2..=16.min(chars.len()) {
            for start in 0..=chars.len() - length {
                let sound = syllables[start..start + length].concat();
                hit(self.sounds.get(&sound), "HOMOPHONE", 80.0);
                hit(self.near_sounds.get(&fuzzy(&sound)), "NEAR_PHONETIC", 70.0);
            }
        }
        for pair in chars.windows(2) {
            hit(
                self.grams.get(&pair.iter().collect::<String>()),
                "PARTIAL",
                15.0,
            );
        }
        for id in &query.related_term_ids {
            if self.terms.contains_key(id) {
                matches.entry(id.clone()).or_insert(("CONTEXT", 40.0));
            }
        }
        if !query.context_key.is_empty() && !text.is_empty() {
            for (id, usage) in &self.usage {
                if self.terms.contains_key(id)
                    && usage.examples.iter().any(|(before, context)| {
                        context == &query.context_key
                            && !before.is_empty()
                            && text.contains(&normalized(before))
                    })
                {
                    matches
                        .entry(id.clone())
                        .and_modify(|v| {
                            if v.1 < 85.0 {
                                *v = ("LEARNED", 85.0)
                            }
                        })
                        .or_insert(("LEARNED", 85.0));
                }
            }
        }
        if text.is_empty() {
            let mut recent: Vec<_> = self
                .usage
                .iter()
                .filter(|(_, u)| u.corrections > 0 || u.uses >= 2)
                .collect();
            recent.sort_by(|a, b| b.1.last_at.cmp(&a.1.last_at));
            for (id, _) in recent.into_iter().take(30) {
                if self.terms.contains_key(id) {
                    matches.entry(id.clone()).or_insert(("RECENT", 30.0));
                }
            }
        }
        let mut result = Vec::new();
        for (id, (kind, mut score)) in matches {
            let term = &self.terms[&id];
            if term.source != "personal" && !enterprise_valid {
                continue;
            }
            let mut match_kind = kind;
            if text.contains(&normalized(&term.text)) {
                score = 120.0;
                match_kind = "EXACT";
            } else if term
                .aliases
                .iter()
                .any(|alias| text.contains(&normalized(alias)))
            {
                score = 110.0;
                match_kind = "ALIAS";
            }
            if query.related_term_ids.contains(&id) {
                score += 30.0;
            }
            if let Some(usage) = self.usage.get(&id) {
                let days = (now - usage.last_at).max(0) as f64 / 86_400_000.0;
                score += ((usage.uses as f64).sqrt() + f64::from(usage.corrections) * 2.0)
                    .min(20.0)
                    / (1.0 + days / 7.0);
                if !query.context_key.is_empty() && usage.contexts.contains(&query.context_key) {
                    score += 12.0;
                }
            }
            result.push(Candidate {
                term: term.clone(),
                match_kind: match_kind.into(),
                score,
                requires_confirmation: term.entity_id.is_some()
                    || !matches!(match_kind, "EXACT" | "ALIAS"),
            });
        }
        result.sort_by(|a, b| {
            b.score
                .total_cmp(&a.score)
                .then_with(|| a.term.id.cmp(&b.term.id))
        });
        result.truncate(query.limit);
        Ok(result)
    }
}
