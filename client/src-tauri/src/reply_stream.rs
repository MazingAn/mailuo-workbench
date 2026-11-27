use crate::java_api::ApiError;
use serde::Serialize;
use tauri::ipc::Channel;

#[derive(Clone,Serialize)]
pub(crate) struct ReplyEvent { sequence:u64, kind:&'static str, phase:&'static str, text:String }
pub(crate) struct ReplySink { channel:Option<Channel<ReplyEvent>>, sequence:u64, structured:bool, emitted:String, phase:&'static str }
impl ReplySink {
    pub(crate) fn new(channel:Option<Channel<ReplyEvent>>,structured:bool)->Self{Self{channel,sequence:0,structured,emitted:String::new(),phase:""}}
    pub(crate) fn enabled(&self)->bool{self.channel.is_some()}
    fn send(&mut self,kind:&'static str,phase:&'static str,text:String)->Result<(),ApiError>{
        if let Some(channel)=&self.channel {channel.send(ReplyEvent{sequence:self.sequence,kind,phase,text}).map_err(|_|ApiError::new(502,"对话显示通道已关闭"))?;self.sequence+=1;}Ok(())
    }
    pub(crate) fn status(&mut self,phase:&'static str)->Result<(),ApiError>{if self.phase!=phase{self.phase=phase;self.send("status",phase,String::new())?;}Ok(())}
    pub(crate) fn consume(&mut self,raw:&str)->Result<(),ApiError>{
        let text=if self.structured {let Some(text)=answer_prefix(raw)else{return Ok(())};text}else{raw.to_owned()};
        if text==self.emitted{return Ok(())}
        self.status("replying")?;
        if let Some(delta)=text.strip_prefix(&self.emitted){self.send("delta","replying",delta.to_owned())?;}
        else{self.send("reset","replying",text.clone())?;}
        self.emitted=text;Ok(())
    }
    pub(crate) fn next_step(&mut self)->Result<(),ApiError>{if !self.emitted.is_empty(){self.send("reset","tools",String::new())?;self.emitted.clear();}self.status("tools")}
    pub(crate) fn finish(&mut self)->Result<(),ApiError>{self.send("done","complete",String::new())}
}

// 合同只预览顶层answer字符串，不把changes、工具JSON或未完成转义暴露到正文/语音。
fn json_string(raw:&str,start:usize)->Option<(String,usize,bool)>{
    let b=raw.as_bytes();if b.get(start)!=Some(&b'"'){return None}let mut i=start+1;let mut out=String::new();
    while i<b.len(){
        if b[i]==b'"'{return Some((out,i+1,true))}
        if b[i]!=b'\\'{let c=raw[i..].chars().next()?;if c<' '{return None}out.push(c);i+=c.len_utf8();continue}
        if i+1>=b.len(){break}
        let c=match b[i+1]{b'"'=>'"',b'\\'=>'\\',b'/'=>'/',b'b'=>'\u{8}',b'f'=>'\u{c}',b'n'=>'\n',b'r'=>'\r',b't'=>'\t',b'u'=>{
            if i+6>b.len(){break}if !b[i+2..i+6].iter().all(u8::is_ascii_hexdigit){return None}let first=u16::from_str_radix(&raw[i+2..i+6],16).ok()?;i+=6;
            let value=if (0xd800..=0xdbff).contains(&first){if i+6>b.len(){break}if &b[i..i+2]!=b"\\u"||!b[i+2..i+6].iter().all(u8::is_ascii_hexdigit){return None}let second=u16::from_str_radix(&raw[i+2..i+6],16).ok()?;if !(0xdc00..=0xdfff).contains(&second){return None}i+=6;0x10000+((first as u32-0xd800)<<10)+(second as u32-0xdc00)}else{first as u32};out.push(char::from_u32(value)?);continue
        },_=>return None};out.push(c);i+=2;
    }Some((out,i,false))
}
pub(crate) fn answer_prefix(raw:&str)->Option<String>{
    let raw=raw.trim_start();let raw=if let Some(fenced)=raw.strip_prefix("```"){fenced.strip_prefix("json").or_else(||fenced.strip_prefix("JSON")).unwrap_or(fenced).trim_start()}else{raw};
    if !raw.starts_with('{'){return None}let b=raw.as_bytes();let mut depth=0i32;let mut key=true;let mut i=0;
    while i<b.len(){match b[i]{
        b'{'=>{depth+=1;i+=1},b'['=>{depth+=1;i+=1},b'}'|b']'=>{depth-=1;i+=1},b','=>{if depth==1{key=true}i+=1},
        b'"'=>{let (name,end,complete)=json_string(raw,i)?;if !complete{return None}i=end;
            if depth==1&&key {key=false;while b.get(i).is_some_and(u8::is_ascii_whitespace){i+=1}if b.get(i)!=Some(&b':'){return None}i+=1;while b.get(i).is_some_and(u8::is_ascii_whitespace){i+=1}
                if name=="answer"{return json_string(raw,i).map(|(text,_,_)|text)}
            }
        },_=>i+=1}}
    None
}

#[cfg(test)] mod tests{
    use super::*;
    #[test]fn contract_preview_excludes_changes_and_handles_partial_unicode(){
        assert_eq!(answer_prefix("{\"answer\":\"你好，正在回"),Some("你好，正在回".into()));
        assert_eq!(answer_prefix(r#"{"section":null,"changes":[{"answer":"不能泄露"}],"answer":"正常\n回复\uD83D"#),Some("正常\n回复".into()));
        assert_eq!(answer_prefix(r#"{"answer":"正常\uD83D\uDE00"#),Some("正常😀".into()));
        assert_eq!(answer_prefix("```json\n{\"answer\":\"内容"),Some("内容".into()));
        assert_eq!(answer_prefix("工具执行中的普通片段"),None);
    }
}
