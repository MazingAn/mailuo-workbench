use super::{clean_clause, comparable, Basis, Origin, Passage};

type Row<'a> = (&'a Passage, String);

// Only compare a retelling with the particular original the operator names.
// Compare complete clauses in order. Fuzzy overlap would silently merge changed
// objects, counts or negative results into the original instructions.
fn reference_id(text: &str, label: &str) -> bool {
    let words = |c: char| !(c.is_ascii_alphanumeric() || c == '-');
    let title = label.trim_matches(['《', '》']);
    let text = text.trim().trim_matches(['《', '》']);
    text == title
        || text.split(words).any(|word| {
            word.len() >= 3
                && word.contains(|c: char| c.is_ascii_digit())
                && word.contains(|c: char| c.is_ascii_alphabetic())
                && title.split(words).any(|id| id == word)
                && text.split_once(word).is_some_and(|(before, after)| {
                    [before.trim(), after.trim()]
                        .iter()
                        .all(|part| title.contains(part))
                })
        })
}

fn reference_key(text: &str, addressee: &str) -> String {
    let text = comparable(text);
    let text = text.strip_prefix("这回").unwrap_or(&text);
    let text = text.strip_prefix("希望").unwrap_or(text);
    let text = match text.strip_prefix("请您") {
        Some(rest) if !addressee.is_empty() => format!("{addressee}{rest}"),
        _ => text.to_owned(),
    };
    text.replace("记下", "记录")
}

fn matches_clause(original: &str, retold: &str) -> bool {
    if original == retold {
        return true;
    }
    // The document remains the displayed wording, including its qualifications.
    if original.replacen("还在", "在", 1) == retold {
        return true;
    }
    if let Some((verb, object)) = retold.split_once('一') {
        if !verb.is_empty() && !object.is_empty() && original == format!("{verb}出一{object}") {
            return true;
        }
    }
    if let (Some(original), Some(action)) =
        (original.strip_prefix("再把"), retold.strip_prefix("再"))
    {
        if action.chars().count() >= 4
            && original.strip_suffix(action).is_some_and(|object| {
                !object.is_empty() && !object.contains(['不', '未', '没', '才', '仅', '只'])
            })
        {
            return true;
        }
    }
    // A location expressed as 在…上 can be abbreviated in an attributed recap.
    // Both the complete location and the complete action must still match.
    if let (Some((who, location)), Some((speaker, repeated))) =
        (original.split_once("能在"), retold.split_once("要在"))
    {
        return who == speaker
            && (location == repeated
                || location.match_indices('上').any(|(i, s)| {
                    i > 0 && repeated.strip_prefix(&location[..i]) == Some(&location[i + s.len()..])
                }));
    }
    false
}

fn clauses(text: &str) -> impl Iterator<Item = &str> {
    text.split(['，', ',', '、'])
        .map(clean_clause)
        .filter(|s| !s.is_empty())
}

fn covers(document: &[&Passage], retold: &str) -> bool {
    let addressee = document
        .iter()
        .find_map(|p| {
            let greeting = clauses(&p.text).next()?.strip_suffix('好')?;
            ((1..=10).contains(&greeting.chars().count())).then_some(greeting)
        })
        .unwrap_or("");
    let mut originals = Vec::new();
    for passage in document {
        let parts: Vec<_> = clauses(&passage.text).collect();
        for (i, part) in parts.iter().enumerate() {
            // A compound clause can be quoted without the original pause.
            originals.push((
                reference_key(part, addressee),
                parts
                    .get(i + 1)
                    .map(|next| reference_key(&format!("{part}{next}"), addressee)),
            ));
        }
    }
    let mut start = 0;
    for clause in clauses(retold) {
        let key = comparable(clause).replace("记下", "记录");
        let matched = originals[start..]
            .iter()
            .enumerate()
            .find_map(|(i, (one, two))| {
                if matches_clause(one, &key) {
                    Some(i + 1)
                } else if two.as_ref().is_some_and(|both| matches_clause(both, &key)) {
                    Some(i + 2)
                } else {
                    None
                }
            });
        let Some(advance) = matched else { return false };
        start += advance;
    }
    !retold.trim().is_empty()
}

fn background(p: &Passage) -> bool {
    let text = clean_clause(&p.text);
    // operator_statement may detach a trailing question, leaving only its purpose clause.
    (text.starts_with("为了")
        && text == p.text
        && !text.contains(['，', ','])
        && ["留给", "留下", "整理", "写出"]
            .iter()
            .any(|v| text.contains(v))
        && ["交接", "交接记录", "草稿", "办理记录"]
            .iter()
            .any(|noun| text.ends_with(noun))
        && !["已经", "已将", "已把", "完成了", "补交了"]
            .iter()
            .any(|v| text.contains(v)))
        || (["第一次接这", "初次接这"]
            .iter()
            .any(|prefix| text.starts_with(prefix))
            && text.chars().count() <= 12
            && ["工作", "项目", "任务", "策划", "业务"]
                .iter()
                .any(|noun| text.ends_with(noun)))
}

pub(super) fn fields(basis: &Basis) -> (Option<String>, Option<String>) {
    let evidence = basis.field(false);
    let mut notes = basis.field(true);
    let displayed = |p: &Passage| {
        evidence
            .iter()
            .chain(&notes)
            .any(|(q, _)| std::ptr::eq(p, *q))
    };
    let mut omit = Vec::new();
    let mut reference = None;
    let mut speaker = None;
    for p in basis
        .passages
        .iter()
        .filter(|p| matches!(p.origin, Origin::Operator(_)))
    {
        if speaker != Some(p.origin) {
            reference = None;
            speaker = Some(p.origin);
        }
        let mut body = p.text.as_str();
        if let Some((intro, tail)) = body.split_once("说").or_else(|| body.split_once("写明")) {
            let mut docs = basis.passages.iter().filter(|d| {
                matches!(d.origin, Origin::Document(_)) && reference_id(intro, &d.label)
            });
            reference = docs
                .next()
                .map(|d| d.origin)
                .filter(|origin| docs.all(|d| d.origin == *origin));
            body = tail;
        }
        if let Some(origin) = reference {
            let document = basis
                .passages
                .iter()
                .filter(|d| d.origin == origin && displayed(d))
                .collect::<Vec<_>>();
            if covers(&document, body) {
                omit.push(p);
                continue;
            }
            reference = None;
        }
        if background(p) {
            omit.push(p);
        }
    }
    // A candidate's measurements and provisional status belong together. Drop
    // the detached prefix only when its complete sentence actually fits the note.
    for (p, _) in &evidence {
        if notes.iter().any(|(n, _)| {
            n.origin == p.origin
                && n.text == p.sentence
                && n.text.len() > p.text.len()
                && n.text.starts_with(&p.text)
        }) {
            omit.push(*p);
        }
    }
    // Keep the speaker beside a quoted observation beginning with 他/她/对方.
    // The contact and observation must be consecutive sentences in the same report.
    let mut note_units = notes
        .iter()
        .map(|(_, line)| line.encode_utf16().count() + 1)
        .sum::<usize>()
        .saturating_sub(1);
    for (p, line) in &mut notes {
        if !matches!(p.origin, Origin::Operator(_))
            || !["他", "她", "对方"]
                .iter()
                .any(|word| p.text.starts_with(word))
        {
            continue;
        }
        let prior = basis
            .passages
            .iter()
            .take_while(|q| !std::ptr::eq(*q, *p))
            .filter(|q| q.origin == p.origin && q.sentence != p.sentence)
            .last();
        if let Some(prior) = prior.filter(|q| {
            ["我去问了", "我刚问了", "我问过了"].iter().any(|v| {
                clean_clause(&q.text).strip_prefix(v).is_some_and(|name| {
                    (1..=8).contains(&name.chars().count()) && name.chars().all(char::is_alphabetic)
                })
            }) && evidence.iter().any(|(r, _)| std::ptr::eq(*q, *r))
        }) {
            let extra = prior.text.encode_utf16().count();
            if note_units + extra <= 3000 {
                line.insert_str(line.len() - p.text.len(), &prior.text);
                note_units += extra;
                omit.push(prior);
            }
        }
    }
    let render = |rows: Vec<Row<'_>>| {
        let lines: Vec<_> = rows
            .into_iter()
            .filter(|(p, _)| !omit.iter().any(|q| std::ptr::eq(*p, *q)))
            .map(|(_, line)| line)
            .collect();
        (!lines.is_empty()).then(|| lines.join("\n"))
    };
    (render(evidence), render(notes))
}
