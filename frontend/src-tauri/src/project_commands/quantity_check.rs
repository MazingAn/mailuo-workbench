// Derive a receiving checklist only from the authorized original supplied by the caller.
// Unrecognized wording deliberately leaves the existing verbatim record in place.
pub(super) fn requested_count_list(request: &str, authorized_originals: &[&str]) -> Option<String> {
    let [original] = authorized_originals else {
        return None;
    };
    let asks = |s: &str| {
        [
            "应点的件数",
            "点件清单",
            "点数清单",
            "清点数量",
            "应点数量",
            "数量清单",
            "各要点多少",
        ]
        .iter()
        .any(|k| s.contains(k))
    };
    let clauses: Vec<_> = request
        .split(['。', '！', '？', '；', '，', ',', ';', '\n'])
        .collect();
    if !clauses.iter().any(|s| {
        asks(s)
            && !["已", "之前", "刚才", "收到过"]
                .iter()
                .any(|v| s.contains(v))
            && ([
                "请",
                "帮我",
                "给我",
                "列",
                "算",
                "留给",
                "各要点多少",
                "整理成",
            ]
            .iter()
            .any(|v| s.contains(v)))
    }) || clauses.iter().any(|s| {
        asks(s)
            && ["不", "别", "无需", "免列", "取消"]
                .iter()
                .any(|w| s.contains(w))
    }) {
        return None;
    }
    let clauses: Vec<String> = original
        .split(['。', '！', '？', '；', '，', ',', ';', '\n', '\r'])
        .map(|s| s.chars().filter(|c| !c.is_whitespace()).collect::<String>())
        .filter(|s| !s.is_empty())
        .collect();
    let mut batches = clauses
        .iter()
        .enumerate()
        .filter_map(|(i, line)| Some((i, batch(line)?)));
    let (index, base) = batches.next()?;
    if batches.next().is_some() {
        return None;
    }
    let spec = clauses
        .get(index + 1)?
        .strip_prefix('每')?
        .strip_prefix(base.unit)?;
    let spec = spec.strip_prefix(base.name).unwrap_or(spec);
    let spec = spec
        .strip_prefix("配有")
        .or_else(|| spec.strip_prefix("配"))?;
    let parts: Vec<_> = spec
        .split(['、', '和', '及'])
        .map(item)
        .collect::<Option<_>>()?;
    let mut names = std::collections::HashSet::new();
    names.insert(base.name);
    if parts.iter().any(|p| !names.insert(p.name)) {
        return None;
    }
    // A second quantity or changed specification can invalidate an otherwise exact pair.
    for (i, line) in clauses.iter().enumerate() {
        if [
            "取消",
            "改为",
            "改成",
            "调整",
            "变更",
            "另配",
            "追加",
            "不再",
            "替换为",
            "分批",
            "另批",
        ]
        .iter()
        .any(|s| line.contains(s))
            || line.contains('批') && !line.contains("批准")
        {
            return None;
        }
        if i == index || i == index + 1 {
            continue;
        }
        if line.starts_with("再抽") || line.starts_with("抽检") || line.starts_with("抽取") {
            if line.contains(['另', '换', '加', '配', '改', '或']) {
                return None;
            }
            continue;
        }
        if line.starts_with('每')
            || line.contains(['换', '替'])
                && !line.contains("能不能")
                && !line.contains("能否")
                && !line.contains("是否")
            || line
                .char_indices()
                .any(|(i, c)| numeral(c) && counted_prefix(&line[i..]).is_some())
        {
            return None;
        }
    }
    let mut lines = vec![format!(
        "按原件规格预计应点：{} {}{}。",
        base.name, base.count, base.unit
    )];
    for p in &parts {
        let total = base.count.checked_mul(p.count)?;
        lines.push(format!(
            "{} {}{}（{}{} × 每{}{}{}）。",
            p.name, total, p.unit, base.count, base.unit, base.unit, p.count, p.unit
        ));
    }
    if let Some(container) = base.name.strip_prefix("带盖") {
        if ["箱", "盒", "桶", "罐", "瓶"]
            .iter()
            .any(|end| container.ends_with(end))
            && !parts.iter().any(|p| p.name.contains('盖'))
        {
            lines.push(format!(
                "若每{}{}配一盖，预计应点盖 {} 个；收货时核对每件配盖数。",
                base.unit, container, base.count
            ));
        }
    }
    Some(lines.join("\n"))
}

struct Item<'a> {
    count: u32,
    unit: char,
    name: &'a str,
}
fn numeral(c: char) -> bool {
    c.is_ascii_digit() || "一二两三四五六七八九十".contains(c)
}
fn quantity(s: &str) -> Option<u32> {
    fn digit(s: &str) -> Option<u32> {
        match s {
            "一" => Some(1),
            "二" | "两" => Some(2),
            "三" => Some(3),
            "四" => Some(4),
            "五" => Some(5),
            "六" => Some(6),
            "七" => Some(7),
            "八" => Some(8),
            "九" => Some(9),
            _ => None,
        }
    }
    if s.bytes().all(|b| b.is_ascii_digit()) {
        return if s.starts_with('0') {
            None
        } else {
            s.parse().ok()
        };
    }
    if let Some((t, u)) = s.split_once('十') {
        let tens = if t.is_empty() { 1 } else { digit(t)? };
        let units = if u.is_empty() { 0 } else { digit(u)? };
        return Some(tens * 10 + units);
    }
    digit(s)
}
fn counted_prefix(s: &str) -> Option<(u32, char, &str)> {
    let n = s.find(|c| !numeral(c))?;
    let count = quantity(&s[..n])?;
    let mut rest = s[n..].chars();
    let unit = rest.next()?;
    "只个台件套把辆张支枚条根块片本副双对卷袋盒瓶"
        .contains(unit)
        .then_some((count, unit, rest.as_str()))
}
fn item(s: &str) -> Option<Item<'_>> {
    let (count, unit, name) = counted_prefix(s)?;
    if name.is_empty()
        || name.chars().count() > 12
        || !name.chars().all(|c| ('\u{4e00}'..='\u{9fff}').contains(&c))
        || name.chars().any(numeral)
        || ["左右", "上下", "起步", "起订", "起算", "最多", "最少"]
            .iter()
            .any(|w| name.contains(w))
        || name.contains([
            '或', '另', '等', '各', '多', '约', '配', '换', '改', '其', '加', '共', '减', '余',
            '以', '不', '含', '拟', '再', '至', '到',
        ])
    {
        return None;
    }
    Some(Item { count, unit, name })
}
fn batch(s: &str) -> Option<Item<'_>> {
    let n = s.find(numeral)?;
    let head = &s[..n];
    let allowed = ["订购", "采购", "申购", "订货", "需要", "要"];
    if !head.is_empty() && !allowed.iter().any(|v| head.ends_with(v)) {
        return None;
    }
    if head.contains([
        '不', '未', '概', '约', '或', '拟', '再', '另', '若', '暂', '负', '多', '少', '超', '原',
        '限', '前', '后', '想', '如', '改', '另', '可', '计', '-', '−',
    ]) {
        return None;
    }
    item(&s[n..])
}

#[cfg(test)]
mod tests {
    use super::*;
    const ASK: &str = "请把应点的件数和抽检办法留给接单人。";
    #[test]
    fn different_products_and_multiple_components() {
        let list =
            requested_count_list(ASK, &["车间订购十二台风机。每台配两条皮带和三枚垫圈。"]).unwrap();
        for s in ["风机 12台", "皮带 24条", "垫圈 36枚", "12台 × 每台3枚"] {
            assert!(list.contains(s));
        }
        assert!(!list.contains("配一盖"));
    }
    #[test]
    fn lid_is_only_conditional_and_pending_substitution_is_not_counted() {
        let list=requested_count_list("采购先不要让供货方发货。把应点的件数列出来。",&["库房要 8 只带盖收纳盒。每只配两条绑带，内宽至少 12 厘米。到货先清点，再抽一只量内宽。供货方说旧款可用，能不能换旧款，请等库房答复。"]).unwrap();
        assert!(list.contains("绑带 16条") && list.contains("若每只收纳盒配一盖，预计应点盖 8 个"));
    }
    #[test]
    fn declines_ambiguous_or_unrequested_counts() {
        let exact = "订购6台压机，每台配两枚螺帽。";
        for original in [
            "订购约6台压机，每台配两枚螺帽。",
            "订购6台压机，每台配两枚螺帽左右。",
            "订购-6台压机，每台配两枚螺帽。",
            "订购6台压机，每台配两枚螺帽或垫圈。",
            "订购6台压机，每辆配两枚螺帽。",
            "订购6台压机，每台配两枚螺帽。采购3台备用泵。",
            "订购6台压机，每台配两枚螺帽，改为分批交。",
            "订购6台压机，每台配两枚螺帽，另订1台。",
        ] {
            assert!(
                requested_count_list(ASK, &[original]).is_none(),
                "{original}"
            );
        }
        for ask in [
            "整理交接记录",
            "数量清单已收到",
            "刚才列过点件清单",
            "不用列点件清单",
            "不要列数量清单",
        ] {
            assert!(requested_count_list(ask, &[exact]).is_none());
        }
        assert!(
            requested_count_list(ASK, &[]).is_none()
                && requested_count_list(ASK, &[exact, exact]).is_none()
        );
    }
}
