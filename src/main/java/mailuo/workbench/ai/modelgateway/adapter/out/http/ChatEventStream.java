package mailuo.workbench.ai.modelgateway.adapter.out.http;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 有界SSE解析；首个正文片段立即交付，完成与计量仍由网关裁决。 */
final class ChatEventStream {
  static JsonNode read(InputStream stream,JsonMapper json,Consumer<JsonNode> frames)throws IOException{
    var reader=new InputStreamReader(stream,StandardCharsets.UTF_8);
    var line=new StringBuilder();var data=new StringBuilder();var text=new StringBuilder();
    JsonNode usage=null;String finish=null;int bytes=0;boolean done=false;
    while(true){
      int c=reader.read();if(c==-1)break;
      if(++bytes>2_097_152)throw new IOException("模型流超出大小限制");
      if(c!='\n'){if(c!='\r')line.append((char)c);continue;}
      if(!line.isEmpty()){
        if(line.indexOf("data:")==0){if(!data.isEmpty())data.append('\n');data.append(line.substring(5).stripLeading());}
        line.setLength(0);continue;
      }
      if(data.isEmpty())continue;
      String value=data.toString();data.setLength(0);
      if(value.equals("[DONE]")){done=true;break;}
      var frame=json.readTree(value);
      if(frame.hasNonNull("error"))throw new IOException("供应商中断模型流");
      if(frame.hasNonNull("usage"))usage=frame.get("usage");
      var choice=frame.path("choices").path(0);var delta=choice.path("delta");
      if(delta.hasNonNull("tool_calls")||delta.hasNonNull("function_call"))throw new IOException("当前入口没有开放工具");
      if(delta.path("content").isTextual())text.append(delta.path("content").asText());
      if(text.length()>100_000)throw new IOException("模型正文超出大小限制");
      if(choice.hasNonNull("finish_reason"))finish=choice.path("finish_reason").asText();
      frames.accept(frame);
    }
    if(!done||finish==null||!finish.equals("stop")||text.toString().isBlank())throw new IOException("模型流未完整结束");
    var result=json.createObjectNode();var choice=result.putArray("choices").addObject();choice.put("index",0);choice.put("finish_reason",finish);choice.putObject("message").put("role","assistant").put("content",text.toString());
    if(usage!=null)result.set("usage",usage);
    return result;
  }
}
