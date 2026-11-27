package mailuo.workbench.ai.modelgateway.adapter.out.http;
import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ChatEventStreamTests {
  final JsonMapper json=JsonMapper.builder().build();
  @Test void firstDeltaIsDeliveredBeforeGenerationEndsAndFinalUsageIsPreserved()throws Exception{
    var pipe=new PipedInputStream();var producer=new PipedOutputStream(pipe);var first=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
    try(var tasks=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
      var writing=tasks.submit(()->{try(producer){producer.write(event("你😀").getBytes(StandardCharsets.UTF_8));producer.flush();release.await();producer.write((event("好")+"data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: {\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":5}}\n\ndata: [DONE]\n\n").getBytes(StandardCharsets.UTF_8));}return null;});
      var reading=tasks.submit(()->ChatEventStream.read(pipe,json,frame->first.countDown()));
      assertTrue(first.await(2,java.util.concurrent.TimeUnit.SECONDS));assertFalse(reading.isDone());release.countDown();
      var result=reading.get(3,java.util.concurrent.TimeUnit.SECONDS);assertEquals("你😀好",result.at("/choices/0/message/content").asText());assertEquals(5,result.at("/usage/completion_tokens").asInt());writing.get();
    }
  }
  String event(String text){return "data: {\"choices\":[{\"delta\":{\"content\":\""+text+"\"}}]}\r\n\r\n";}
  @Test void brokenStreamsCannotBeMistakenForCompletedReplies(){
    for(String value:List.of(event("半句"),event("半句")+"data: [DONE]\n\n",event("半句")+"data: {\"choices\":[{\"finish_reason\":\"length\",\"delta\":{}}]}\n\ndata: [DONE]\n\n","data: {\"choices\":[{\"delta\":{\"tool_calls\":[]}}]}\n\n"))
      assertThrows(IOException.class,()->ChatEventStream.read(new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)),json,frame->{}));
  }
}
