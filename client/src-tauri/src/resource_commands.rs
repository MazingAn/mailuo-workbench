use crate::java_api::{ApiError,JavaApi};
use serde::Deserialize;
use serde_json::{json,Value};
use std::collections::BTreeSet;
use tauri::{State,AppHandle};
use mailuo_speech_lexicon::ContextPack;

#[derive(Deserialize)]
#[serde(rename_all="camelCase")]
pub struct ResourceRequest { operation:String,query:Option<String>,kind:Option<String>,references:Option<Vec<Value>>,project_id:Option<String>,input:Option<Value> }
#[tauri::command]
pub async fn resource_request(api:State<'_,JavaApi>,request:ResourceRequest)->Result<Value,ApiError>{
    let generation=api.session_generation().await?;
    let base="/api/v1/agent/resources";
    let response=match request.operation.as_str(){
        "search"=>api.get_query(base,&[("q",request.query.as_deref().unwrap_or("")),("kind",request.kind.as_deref().unwrap_or("")),("limit","30")]).await?,
        "resolve"=>return resolve(&api,request.references.unwrap_or_default(),generation).await,
        "labels"=>api.post_long_for_session(&format!("{base}/labels"),&json!({"references":request.references.unwrap_or_default()}),generation).await?,
        "share"|"discussion"=>{
            let id=request.project_id.as_deref().filter(|id|id.len()==36&&id.bytes().all(|b|b.is_ascii_hexdigit()||b==b'-')).ok_or_else(||ApiError::new(400,"项目标识无效"))?;
            let path=format!("{base}/projects/{id}/discussion");
            if request.operation=="share"{api.post_long_for_session(&path,&request.input.unwrap_or(json!({})),generation).await?}else{api.get_for_session(&path,generation).await?}
        },
        _=>return Err(ApiError::new(400,"资源引用操作无效")),
    };
    JavaApi::json(response).await
}
pub(crate) fn references(context:&Value)->Vec<Value>{context["resources"].as_array().into_iter().flatten().filter_map(|item|item["label"].get("reference").cloned()).collect()}
fn key(reference:&Value)->String{format!("{}:{}",reference["kind"].as_str().unwrap_or(""),reference["id"].as_str().unwrap_or(""))}
pub(crate) fn merge_sources(values:impl IntoIterator<Item=Value>)->Result<Vec<Value>,ApiError>{let refs:std::collections::BTreeMap<String,Value>=values.into_iter().map(|r|(key(&r),r)).collect();if refs.len()>50{return Err(ApiError::new(409,"本轮涉及的历史来源过多，请新建对话并重新选择所需资源"));}Ok(refs.into_values().collect())}
fn message_sources(message:&Value)->Vec<Value>{let input:Value=serde_json::from_str(message["content"].as_str().unwrap_or("")).unwrap_or(Value::Null);let field=if message["role"]=="assistant"{"_mailuoReferences"}else{"references"};input[field].as_array().cloned().unwrap_or_default()}
pub(crate) fn conversation_sources(messages:&[Value])->Result<Vec<Value>,ApiError>{merge_sources(messages.iter().flat_map(message_sources))}
pub(crate) fn stamp_reply(text:&str,refs:&[Value])->String{
    let trimmed=text.trim();let candidate=trimmed.strip_prefix("```").and_then(|v|v.strip_suffix("```")).map(|v|{let v=v.trim();if v.get(..4).is_some_and(|tag|tag.eq_ignore_ascii_case("json")){v[4..].trim()}else{v}}).unwrap_or(trimmed);
    let parsed=serde_json::from_str::<Value>(candidate).ok().filter(Value::is_object);
    let structured=trimmed.starts_with(['{','['])||trimmed.starts_with("```");
    let mut data=parsed.unwrap_or_else(||json!({"answer":text,"section":null,"changes":[],"_mailuoInvalidReply":structured}));
    data["_mailuoReferences"]=json!(refs);data.to_string()
}
pub(crate) async fn resolve(api:&JavaApi,refs:Vec<Value>,generation:u64)->Result<Value,ApiError>{
    if refs.is_empty(){return Ok(json!({"resources":[],"unavailable":[],"projectDiscussions":{}}));}
    if refs.len()>8{return Err(ApiError::new(400,"一次最多主动引用8项资源"));}
    let result:Value=JavaApi::json(api.post_long_for_session("/api/v1/agent/resources/resolve",&json!({"references":refs}),generation).await?).await?;
    if result["unavailable"].as_array().is_some_and(|items|!items.is_empty()){return Err(ApiError::new(409,"引用资料已删除或权限已变化，请移除不可用引用后重新发送"));}
    Ok(result)
}

/// Read the attested primary object, never its customer -> sibling-project graph.
pub(crate) async fn resolve_planned(api: &JavaApi, root: &Value, proof: &[Value], generation: u64) -> Result<Value, ApiError> {
    let invalid = || ApiError::new(502, "工作站返回的档案依据与本轮对象不一致");
    let [stamp] = proof else { return Err(invalid()); };
    let kind = root["kind"].as_str().ok_or_else(invalid)?;
    let id = root["id"].as_str().ok_or_else(invalid)?;
    let prefix = format!("p/{kind}/{id}#");
    if stamp["kind"] != "BUSINESS_EVIDENCE" || !stamp["id"].as_str().is_some_and(|key| key.starts_with(&prefix)) {
        return Err(invalid());
    }
    let mut bundle = resolve(api, vec![stamp.clone()], generation).await?;
    let data = bundle.as_object_mut().ok_or_else(invalid)?;
    data.remove("projectDiscussions");
    data.insert("plannedRead".into(), json!(true));
    let values = data.get_mut("resources").and_then(Value::as_array_mut).ok_or_else(invalid)?;
    let [primary] = values.as_mut_slice() else { return Err(invalid()); };
    if primary["label"]["reference"] != *stamp { return Err(invalid()); }
    primary["label"]["reference"] = root.clone();
    Ok(bundle)
}

pub(crate) fn people_matches(question:&str,pack:&ContextPack)->Vec<Value>{
    if !pack.enterprise_lease_valid{return vec![];}
    let employee=["员工","同事","本公司","我们公司"].iter().any(|word|question.contains(word));
    let customer=question.contains("客户");
    pack.candidates.iter().filter(|row|{
        let is_employee=row.term.kind=="EMPLOYEE";
        let is_customer=matches!(row.term.kind.as_str(),"CUSTOMER_PERSON"|"CUSTOMER_COMPANY");
        (is_employee||is_customer)&&row.term.entity_id.is_some()
        &&(!(employee&&!customer)||is_employee)&&(!(customer&&!employee)||is_customer)
        &&(matches!(row.match_kind.as_str(),"EXACT"|"ALIAS"|"HOMOPHONE")&&row.score>=80.0
           || row.match_kind=="NEAR_PHONETIC"&&row.score>=70.0&&(employee||customer))
    }).take(6).map(|row|json!({
        "reference":{"kind":if row.term.kind=="EMPLOYEE"{"EMPLOYEE"}else{"CUSTOMER"},"id":row.term.entity_id},
        "canonicalName":row.term.text,"matchKind":row.match_kind,
        "requiresDisambiguation":row.match_kind=="NEAR_PHONETIC",
        "note":"读取候选资料不代表已修改原话或已确认业务关联"
    })).collect()
}

/// 普通、项目、合同对话共用：本地找人→Java重验详情→把来源及匹配依据交给模型。
pub(crate) async fn resolve_question(app:&AppHandle,api:&JavaApi,question:&str,refs:Vec<Value>,generation:u64)->Result<Value,ApiError>{
    let mut context=resolve(api,refs,generation).await?;
    let pack=match crate::speech_lexicon_commands::conversation_candidates(app,api,question).await{
        Ok(pack)=>pack,
        Err(error) if matches!(error.status,401|403)=>return Err(error),
        Err(_)=>{context["peopleLookup"]=json!({"status":"unavailable","note":"人员检索暂不可用，不能据此认定系统没有该人"});return Ok(context);}
    };
    resolve_people_context(api,question,context,&pack,generation).await
}
pub(crate) async fn resolve_people_context(api:&JavaApi,question:&str,mut context:Value,pack:&ContextPack,generation:u64)->Result<Value,ApiError>{
    let mut matches=people_matches(question,pack);
    let existing:BTreeSet<String>=references(&context).iter().map(key).collect();
    let additional=merge_sources(matches.iter().map(|m|m["reference"].clone()).filter(|r|!existing.contains(&key(r))))?;
    if !additional.is_empty(){
        let current:Value=JavaApi::json(api.post_long_for_session("/api/v1/agent/resources/resolve",&json!({"references":additional}),generation).await?).await?;
        if let Some(rows)=current["resources"].as_array(){
            context["resources"].as_array_mut().ok_or_else(||ApiError::new(502,"工作站未返回资源列表"))?.extend(rows.iter().cloned());
        }
    }
    let available:BTreeSet<String>=references(&context).iter().map(key).collect();
    matches.retain(|row|available.contains(&key(&row["reference"])));
    context["peopleLookup"]=json!({"status":"complete","matches":matches,"policy":"EXACT/ALIAS采用标准姓名；唯一HOMOPHONE结合员工或客户语境说明匹配到的标准姓名；同名/同音多人应列部门或单位询问；NEAR_PHONETIC仅是近音候选，先简短核对身份，不能断言同一人。工作通讯录不含个人档案。任何业务写入、关联及分配仍须按实体ID经用户确认。"});
    Ok(context)
}
async fn authorized(api:&JavaApi,refs:&[Value],generation:u64)->Result<BTreeSet<String>,ApiError>{
    let unique:std::collections::BTreeMap<String,Value>=refs.iter().map(|r|(key(r),r.clone())).collect();let values:Vec<Value>=unique.into_values().collect();
    let mut available=BTreeSet::new();
    for batch in values.chunks(250){let result:Vec<Value>=JavaApi::json(api.post_long_for_session("/api/v1/agent/resources/authorize",&json!({"references":batch}),generation).await?).await?;available.extend(result.iter().map(key));}
    Ok(available)
}
pub(crate) async fn require_available(api:&JavaApi,refs:&[Value],generation:u64)->Result<(),ApiError>{let available=authorized(api,refs,generation).await?;if refs.iter().any(|r|!available.contains(&key(r))){return Err(ApiError::new(409,"引用资料的权限已变化，本轮结果未交付，请重新核对引用"));}Ok(())}
pub(crate) async fn filter_turns(api:&JavaApi,turns:&[Value],generation:u64)->Result<Vec<Value>,ApiError>{
    let all:Vec<Value>=turns.iter().flat_map(|turn|turn["references"].as_array().cloned().unwrap_or_default()).collect();let allowed=authorized(api,&all,generation).await?;
    Ok(turns.iter().filter(|turn|turn["references"].as_array().is_none_or(|refs|refs.iter().all(|r|allowed.contains(&key(r))))).cloned().collect())
}
pub(crate) async fn filter_messages(api:&JavaApi,messages:Vec<Value>,generation:u64)->Result<Vec<Value>,ApiError>{
    let mut setup=Vec::new();let mut groups:Vec<(Vec<Value>,Vec<Value>)>=Vec::new();
    for message in messages{if matches!(message["role"].as_str(),Some("system"|"developer")){setup.push(message);continue;}
        if message["role"]=="user"{let input:Value=serde_json::from_str(message["content"].as_str().unwrap_or("")).unwrap_or(Value::Null);groups.push((Vec::new(),input["references"].as_array().cloned().unwrap_or_default()));}
        if let Some((group,refs))=groups.last_mut(){if message["role"]=="assistant"{refs.extend(message_sources(&message));}group.push(message);}
    }
    let all:Vec<Value>=groups.iter().flat_map(|(_,refs)|refs.clone()).collect();let allowed=authorized(api,&all,generation).await?;
    if groups.last().is_some_and(|(_,refs)|refs.iter().any(|r|!allowed.contains(&key(r)))){return Err(ApiError::new(409,"本轮引用已不可用，请重新核对"));}
    for (group,refs) in groups{if refs.iter().all(|r|allowed.contains(&key(r))){setup.extend(group);}}
    Ok(setup)
}
#[cfg(test)]
mod tests{
    use super::*;
    #[test]fn person_resolution_separates_employee_customer_and_expired_cache(){
        let candidate=|id:&str,name:&str,kind:&str,matched:&str,score:f64|mailuo_speech_lexicon::Candidate{
            term:mailuo_speech_lexicon::Term{id:id.into(),text:name.into(),aliases:vec![],pronunciations:vec![],kind:kind.into(),source:"directory".into(),entity_id:Some(id.into()),organization_id:None,version:1},match_kind:matched.into(),score,requires_confirmation:true};
        let mut pack=ContextPack{cursor:None,enterprise_lease_valid:true,words:vec![],candidates:vec![candidate("e","王臣","EMPLOYEE","HOMOPHONE",80.0),candidate("c","王晨","CUSTOMER_PERSON","EXACT",120.0)]};
        let staff=people_matches("我们公司的员工王晨是谁",&pack);assert_eq!(staff.len(),1);assert_eq!(staff[0]["canonicalName"],"王臣");assert_eq!(staff[0]["reference"]["kind"],"EMPLOYEE");
        let customer=people_matches("客户王晨是谁",&pack);assert_eq!(customer.len(),1);assert_eq!(customer[0]["reference"]["kind"],"CUSTOMER");
        pack.candidates=vec![candidate("c","吝科","CUSTOMER_PERSON","NEAR_PHONETIC",70.0)];assert!(people_matches("宁科是谁",&pack).is_empty());let matched=people_matches("客户宁科是谁",&pack);assert_eq!(matched[0]["requiresDisambiguation"],true);
        pack.enterprise_lease_valid=false;assert!(people_matches("客户宁科是谁",&pack).is_empty());
    }
    #[test]fn source_metadata_preserves_fenced_edits_and_plain_legacy_answers(){
        let refs=vec![json!({"kind":"PROJECT","id":"p"})];
        let data:Value=serde_json::from_str(&stamp_reply("```JSON\n{\"answer\":\"修改建议\",\"section\":null,\"changes\":[{\"field\":\"title\",\"value\":\"新标题\"}]}\n```",&refs)).unwrap();
        assert_eq!(data["changes"][0]["value"],"新标题");assert_eq!(data["_mailuoReferences"],json!(refs));
        let invalid:Value=serde_json::from_str(&stamp_reply("{坏JSON",&refs)).unwrap();assert_eq!(invalid["_mailuoInvalidReply"],true);
        let plain:Value=serde_json::from_str(&stamp_reply("历史普通答复",&refs)).unwrap();assert_eq!(plain["answer"],"历史普通答复");assert_eq!(plain["_mailuoInvalidReply"],false);
    }
    #[test]fn inherited_sources_are_deduplicated_and_bounded(){
        let reference=json!({"kind":"PROJECT","id":"p"});assert_eq!(merge_sources(vec![reference.clone(),reference.clone()]).ok().unwrap().len(),1);
        let messages=vec![json!({"role":"user","content":json!({"references":[reference]}).to_string()}),json!({"role":"assistant","content":json!({"_mailuoReferences":[{"kind":"CONTRACT","id":"c"}]}).to_string()})];
        assert_eq!(conversation_sources(&messages).ok().unwrap().len(),2);
        assert!(merge_sources((0..51).map(|i|json!({"kind":"PROJECT","id":i.to_string()}))).is_err());
    }
}
