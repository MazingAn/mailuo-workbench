use crate::{
    contract_harness::readonly_reply,
    java_api::{ApiError, JavaApi},
    reply_stream::ReplySink,
};
use serde_json::{json, Value};

fn has(s: &str, words: &[&str]) -> bool {
    words.iter().any(|word| s.contains(word))
}

fn business_context(s: &str) -> bool {
    has(
        s,
        &[
            "访谈",
            "联系人",
            "拜访",
            "跟进记录",
            "待办",
            "阶段",
            "备注",
            "交班",
            "办理记录",
        ],
    )
}
fn write_request(s: &str) -> bool {
    has(
        s,
        &[
            "保存",
            "写入",
            "办理",
            "登记",
            "记录",
            "整理",
            "追加",
            "记下",
            "记到",
            "记入",
            "补充",
            "新增",
            "增加",
            "添加",
            "建档",
            "新建",
            "生成",
            "拟",
            "更新",
            "帮我记",
            "加到",
            "列出来",
            "准备",
            "录入",
            "加入",
            "记一下",
            "跟进一下",
        ],
    )
}
pub(crate) fn guard_readonly(prompt: &str, prior: Option<&Value>) -> bool {
    let ongoing = prior.is_some_and(|t| {
        !t["actionDraft"].is_null() || business_context(t["prompt"].as_str().unwrap_or(""))
    });
    (business_context(prompt) || ongoing)
        && (write_request(prompt)
            || has(
                prompt,
                &["确认", "同意", "照办", "办了", "办好", "搞定", "行了"],
            ))
}
fn is_receipt(s: &str) -> bool {
    let s = s.replace([' ', '*', '✅'], "");
    has(
        &s,
        &[
            "已保存",
            "已成功",
            "已实际",
            "已完成",
            "已执行",
            "已更新",
            "已写",
            "已入库",
            "已提交",
            "已登记",
            "已添加",
            "已新增",
            "已新建",
            "已创建",
            "已建档",
            "已追加",
            "已录入",
            "已记入",
            "已记录",
            "已同步",
            "已加入",
            "已安排",
            "操作成功",
            "办理成功",
            "保存成功",
            "办完",
            "执行成功",
            "操作回执",
        ],
    )
}
pub(crate) fn checked_readonly(text: String) -> String {
    if is_receipt(&text) {
        "本轮没有执行写入。要办理客户访谈或追加项目阶段备注，请说明要登记的内容，核对办理卡后确认。"
            .into()
    } else {
        text
    }
}
fn field<'a>(v: &'a Value, key: &str) -> &'a str {
    v[key].as_str().unwrap_or("").trim()
}
fn reply(text: &str, model: &str, refs: Vec<Value>, draft: Option<Value>) -> Value {
    json!({"response":text,"modelId":model,"references":refs,"actionDraft":draft})
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn explicit_spoken_deadline_wins_over_model_guess() {
        assert_eq!(
            deadline("11月30日15时前", "2027-12-01T12:00:00+08:00", "2026-11-28").as_deref(),
            Some("2026-11-30T15:00:00+08:00")
        );
        assert_eq!(
            deadline(
                "2028年2月29号下午三点",
                "2028-02-29T15:00:00+08:00",
                "2026-11-28"
            )
            .as_deref(),
            Some("2028-02-29T15:00:00+08:00")
        );
        assert_eq!(
            deadline("11月30日下午3点半", "", "2026-11-28").as_deref(),
            Some("2026-11-30T15:30:00+08:00")
        );
        assert!(deadline("11月31日15时前", "", "2026-11-28").is_none());
        assert!(deadline("下周有时间再说", "2026-11-30T15:00:00+08:00", "2026-11-28").is_none());
    }

    #[test]
    fn explicitly_selected_person_disambiguates_other_visible_namesakes() {
        let a = json!({"kind":"CUSTOMER","id":"a"});
        let b = json!({"kind":"CUSTOMER","id":"b"});
        let label = |r: &Value| json!({"label":{"reference":r,"tags":["PERSON"],"title":"周岚"}});
        let ctx = json!({"resources":[label(&a),label(&b)]});
        assert_eq!(
            selected_customer(&ctx, std::slice::from_ref(&b), "PERSON", "周岚").unwrap()
                ["reference"],
            b
        );
        assert!(selected_customer(&ctx, &[a, b], "PERSON", "周岚").is_none());
    }

    #[test]
    fn note_is_bound_to_the_requested_append_not_the_project_title() {
        assert_eq!(
            quoted_note("在“巡检”里追加“等客户回签”"),
            Some("等客户回签")
        );
        assert!(quoted_note("看看“巡检”的阶段备注").is_none());
    }
}

pub(crate) fn parse_object(s: &str) -> Option<Value> {
    let clean = s
        .trim()
        .strip_prefix("```json")
        .or_else(|| s.trim().strip_prefix("```"))
        .unwrap_or(s)
        .trim();
    serde_json::from_str(clean.trim_end_matches("```").trim()).ok()
}
pub(crate) async fn extract(
    api: &JavaApi,
    model: &str,
    prompt: &str,
    context: &Value,
    instruction: &str,
    generation: u64,
) -> Result<Value, ApiError> {
    let (raw, _) = readonly_reply(
        api,
        "action-draft",
        model,
        prompt,
        &[],
        generation,
        context,
        Some(instruction),
        "/api/v1/model/action-draft/completions",
        &mut ReplySink::new(None, false),
    )
    .await?;
    parse_object(&raw)
        .ok_or_else(|| ApiError::new(422, "助手未能整理出可核对的办理字段，请重新发送原话"))
}
fn selected_customer<'a>(
    context: &'a Value,
    selected: &[Value],
    typ: &str,
    name: &str,
) -> Option<&'a Value> {
    let mut rows = context["resources"]
        .as_array()?
        .iter()
        .map(|r| &r["label"])
        .filter(|l| {
            l["reference"]["kind"] == "CUSTOMER"
                && selected.contains(&l["reference"])
                && l["tags"]
                    .as_array()
                    .is_some_and(|tags| tags.iter().any(|t| t == typ))
                && (name.is_empty() || field(l, "title") == name)
        });
    let first = rows.next()?;
    rows.next().is_none().then_some(first)
}
// Only exact, authorized CRM matches become business identifiers, even when the model proposes a name.
async fn customer(
    api: &JavaApi,
    context: &Value,
    selected: &[Value],
    typ: &str,
    name: &str,
    generation: u64,
) -> Result<Option<(Value, String)>, ApiError> {
    if let Some(label) = selected_customer(context, selected, typ, name) {
        return Ok(Some((
            label["reference"].clone(),
            field(label, "title").into(),
        )));
    }
    if name.is_empty() || name.chars().count() > 120 {
        return Ok(None);
    }
    let page: Value = JavaApi::json(
        api.get_with_query_for_session(
            "/api/v1/crm/customers",
            &[("type", typ), ("q", name), ("offset", "0"), ("limit", "30")],
            generation,
        )
        .await?,
    )
    .await?;
    if api.session_generation().await? != generation {
        return Err(ApiError::new(401, "登录会话已切换"));
    }
    let mut hits = page["items"]
        .as_array()
        .into_iter()
        .flatten()
        .filter(|r| r["name"] == name && r["enabled"] == true);
    let found = hits.next();
    if hits.next().is_some() || page["hasMore"] == true {
        return Ok(None);
    }
    Ok(found.map(|r| (json!({"kind":"CUSTOMER","id":r["id"]}), name.to_string())))
}
fn verbatim<'a>(data: &'a Value, key: &str, prompt: &str) -> &'a str {
    let text = field(data, key);
    if prompt.contains(text) {
        text
    } else {
        ""
    }
}
// If the speaker supplied an absolute numeric deadline, use those components directly.
fn deadline(quote: &str, model_value: &str, today: &str) -> Option<String> {
    use chrono::{Datelike, NaiveDate};
    use std::sync::LazyLock;
    static ABSOLUTE: LazyLock<regex::Regex> = LazyLock::new(|| {
        regex::Regex::new(
        r"(?:(\d{4})年)?(\d{1,2})月(\d{1,2})[日号]\s*(上午|下午|晚上|凌晨|中午)?\s*(\d{1,2})[时点:：](?:(\d{1,2})分?|半)?"
    ).unwrap()
    });
    if let Some(c) = ABSOLUTE.captures(quote) {
        let year = if let Some(y) = c.get(1) {
            y.as_str().parse().ok()?
        } else {
            NaiveDate::parse_from_str(today, "%Y-%m-%d").ok()?.year()
        };
        let mut hour: u32 = c[5].parse().ok()?;
        let period = c.get(4).map(|v| v.as_str());
        if matches!(period, Some("下午" | "晚上" | "中午")) && hour < 12 {
            hour += 12
        }
        if period == Some("凌晨") && hour == 12 {
            hour = 0
        }
        let minute = if c[0].ends_with('半') {
            30
        } else {
            c.get(6).map_or(Some(0), |v| v.as_str().parse().ok())?
        };
        let day = NaiveDate::from_ymd_opt(year, c[2].parse().ok()?, c[3].parse().ok()?)?;
        return Some(format!(
            "{}+08:00",
            day.and_hms_opt(hour, minute, 0)?
                .format("%Y-%m-%dT%H:%M:%S")
        ));
    }
    static CLOCK: LazyLock<regex::Regex> = LazyLock::new(|| {
        regex::Regex::new(r"[零〇一二两三四五六七八九十\d]+\s*[点时:：]").unwrap()
    });
    let has_time = CLOCK.is_match(quote);
    (has_time
        && model_value.ends_with("+08:00")
        && chrono::DateTime::parse_from_rfc3339(model_value).is_ok())
    .then(|| model_value.to_owned())
}
async fn interview(
    api: &JavaApi,
    model: &str,
    prompt: &str,
    ctx: &Value,
    selected: &[Value],
    today: &str,
    generation: u64,
) -> Result<Value, ApiError> {
    let labels: Vec<_> = ctx["resources"]
        .as_array()
        .into_iter()
        .flatten()
        .map(|r| &r["label"])
        .collect();
    let data=extract(api,model,prompt,&json!({"todayShanghai":today,"customers":labels}),
        "只从经办人本轮原话提取办理草稿。只输出一个 JSON 对象，所有值是字符串：customerName(访谈对象姓名)、companyName(新联系人归口单位全称)、contactName(新联系人姓名)、contactNotes(原话里其部门或职务)、contactPhone(原话里新联系人的电话)、contactEmail(原话里新联系人的邮箱)、subject(访谈主题)、outcome(谈妥的事实)、taskTitle(经办人承诺的具体动作和交付对象)、deadlineQuote(从原话逐字复制截止日期和时间)、dueAt(按北京时间转换为 YYYY-MM-DDTHH:mm:00+08:00，用 todayShanghai 确定省略的年)。未提到的留空，不增加任务、不补猜时间。",generation).await?;
    let contact = field(&data, "contactName");
    let quote = field(&data, "deadlineQuote");
    let due = deadline(quote, field(&data, "dueAt"), today);
    let required = ["subject", "outcome", "taskTitle"]
        .iter()
        .all(|k| !field(&data, k).is_empty());
    if !required
        || contact.is_empty()
        || !prompt.contains(contact)
        || quote.is_empty()
        || !prompt.contains(quote)
        || due.is_none()
    {
        return Ok(reply("访谈暂未登记。请把访谈对象、单位、新联系人、下一步以及明确的截止日期和时间说在一起，我会列出三项供核对。",model,vec![],None));
    }
    let (Some((person, pname)), Some((company, cname))) = (
        customer(
            api,
            ctx,
            selected,
            "PERSON",
            field(&data, "customerName"),
            generation,
        )
        .await?,
        customer(
            api,
            ctx,
            selected,
            "COMPANY",
            field(&data, "companyName"),
            generation,
        )
        .await?,
    ) else {
        return Ok(reply("未能唯一定位访谈对象和新联系人的归口单位。请引用对应的自然人客户和单位，再发送办理内容。",model,vec![],None));
    };
    let refs = vec![person.clone(), company.clone()];
    let fields = json!({"customerId":person["id"],"customerName":pname,"companyId":company["id"],"companyName":cname,
        "contactName":contact,"contactNotes":field(&data,"contactNotes"),
        "contactPhone":verbatim(&data,"contactPhone",prompt),"contactEmail":verbatim(&data,"contactEmail",prompt),"subject":field(&data,"subject"),
        "outcome":field(&data,"outcome"),"taskTitle":field(&data,"taskTitle"),"dueAt":due});
    Ok(reply(
        "请核对访谈记录、联系人和待办截止时间，再确认办理。",
        model,
        refs,
        Some(json!({"kind":"CRM_INTERVIEW","fields":fields})),
    ))
}
fn quoted_note(prompt: &str) -> Option<&str> {
    let prompt = ["追加", "加上", "写下", "写入", "记下", "记录为", "改为"]
        .iter()
        .filter_map(|verb| {
            prompt
                .split_once(verb)
                .map(|(_, tail)| tail.trim_start_matches([' ', '：', ':']))
        })
        .find(|s| s.starts_with(['“', '「', '『', '"']))?;
    for (open, close) in [('“', '”'), ('「', '」'), ('『', '』'), ('"', '"')] {
        if let Some((_, tail)) = prompt.split_once(open) {
            if let Some((note, after)) = tail.split_once(close) {
                if !note.trim().is_empty() && !after.contains(open) {
                    return Some(note.trim());
                }
            }
        }
    }
    None
}

pub(crate) async fn prepare(
    api: &JavaApi,
    model: &str,
    prompt: &str,
    ctx: &Value,
    selected: &[Value],
    stage: Option<&str>,
    today: &str,
    generation: u64,
    capability: Option<&str>,
) -> Result<Option<Value>, ApiError> {
    let request = prompt.split("\n<对话附件").next().unwrap_or(prompt);
    if request.trim_start_matches(['我', '已']).starts_with("确认")
        && has(request, &["保存", "写入", "回执", "登记", "执行"])
    {
        return Ok(Some(reply(
            "请回到待确认的办理卡核对内容。当前消息没有触发业务保存。",
            model,
            vec![],
            None,
        )));
    }
    if (capability.is_none() && !write_request(request))
        || has(
            request,
            &[
                "只查",
                "不要保存",
                "不要写入",
                "无需保存",
                "别保存",
                "不需要保存",
                "仅查询",
                "怎么保存",
                "如何保存",
            ],
        )
    {
        return Ok(None);
    }
    if capability == Some("action.customer_interview") || (capability.is_none() && has(
        request,
        &["访谈", "拜访", "跟进记录", "聊完", "聊了", "沟通了", "见了"],
    ) && has(request, &["联系人", "联络人", "对接人"])
        && has(request, &["待办", "提醒", "任务", "之前", "前发"]))
    {
        return interview(api, model, request, ctx, selected, today, generation)
            .await
            .map(Some);
    }
    if capability == Some("action.project_note") && has(request, &["状态", "阶段", "工序", "进度"])
        && has(request, &["改成", "改为", "设为", "变更为", "标为"]) && !has(request, &["备注里", "备注中", "只做备注"]) {
        return Ok(Some(reply("变更阶段状态需在项目执行页办理。当前没有写入记录。", model, vec![], None)));
    }
    if capability != Some("action.project_note") && !has(request, &["备注", "阶段说明", "阶段办理记录", "阶段记录"]) {
        return Ok(None);
    }
    let project_labels: Vec<_> = ctx["resources"]
        .as_array()
        .into_iter()
        .flatten()
        .map(|r| &r["label"])
        .filter(|l| l["reference"]["kind"] == "PROJECT" && selected.contains(&l["reference"]))
        .collect();
    let [project] = project_labels.as_slice() else {
        return Ok(Some(reply(
            "请在输入框引用要追加备注的一个项目，再发送备注内容。",
            model,
            vec![],
            None,
        )));
    };
    let reference = &project["reference"];
    let id = field(reference, "id");
    if !(1..=128).contains(&id.len())
        || !id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"_-".contains(&b))
    {
        return Err(ApiError::new(400, "项目编号无效"));
    }
    let plan: Value = JavaApi::json(
        api.get_for_session(&format!("/api/v1/projects/{id}/execution"), generation)
            .await?,
    )
    .await?;
    let refs = vec![reference.clone()];
    if plan["canManage"] != true {
        return Ok(Some(reply(
            "当前账号可查看项目，但没有办理阶段备注的权限。",
            model,
            refs,
            None,
        )));
    }
    let steps = plan["plan"]["steps"]
        .as_array()
        .ok_or_else(|| ApiError::new(502, "项目缺少阶段清单"))?;
    let named: Vec<_> = steps
        .iter()
        .filter(|s| !field(s, "title").is_empty() && request.contains(field(s, "title")))
        .collect();
    let step = match named.as_slice() {
        [row] => Some(*row),
        [] => steps
            .iter()
            .find(|s| s["id"] == stage.unwrap_or(field(&plan, "nextStepId"))),
        _ => None,
    };
    let Some(step) = step else {
        return Ok(Some(reply(
            "请说明要办理的阶段全名，再发送备注。",
            model,
            refs,
            None,
        )));
    };
    let note = if let Some(n) = quoted_note(request) {
        n.to_owned()
    } else {
        let data=extract(api,model,request,&json!({"stageTitle":step["title"]}),"仅输出 JSON 对象 {\"note\":\"...\"}。从原话逐字截取要写入的备注正文，去掉办理指令。仅询问概要或没有新内容时返回空字符串。",generation).await?;
        field(&data, "note").to_string()
    };
    if note.is_empty() || !request.contains(&note) || note.chars().count() > 3000 {
        return Ok(Some(reply(
            "请告诉我要追加到这个阶段的具体备注，可用引号标出原文。",
            model,
            refs,
            None,
        )));
    }
    let version = plan["plan"]["version"]
        .as_u64()
        .ok_or_else(|| ApiError::new(502, "工作站没有返回阶段版本"))?;
    let fields = json!({"projectId":id,"projectName":project["title"],"stepId":step["id"],"stageTitle":step["title"],"version":version.to_string(),"note":note});
    Ok(Some(reply(
        "请核对要追加的阶段和备注，确认后保存。",
        model,
        refs,
        Some(json!({"kind":"PROJECT_NOTE","fields":fields})),
    )))
}
