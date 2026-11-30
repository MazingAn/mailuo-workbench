package mailuo.workbench.ai.modelgateway.application;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import mailuo.workbench.ai.modelgateway.domain.*;
import mailuo.workbench.ai.modelgateway.port.out.*;
import mailuo.workbench.platform.identity.api.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ModelStreamingTests {
  final JsonMapper json=JsonMapper.builder().build();
  final ModelRoute route=new ModelRoute("stream-test","测试","http://127.0.0.1:1/v1","upstream-model","never-expose-key",true,0,BigDecimal.ZERO,BigDecimal.ZERO,"CNY",1024);
  final Store store=new Store();
  final List<JsonNode> frames=new ArrayList<>();
  class Store implements ModelStore {
    boolean deny,started,reported;String state;long output;
    public List<ModelRoute> routes(){return List.of(route);}public void save(ModelRoute route){}public List<Allowance> allowances(String id){return List.of();}public void allow(Allowance a){}
    public UUID reserve(String id,ModelRoute r,long tokens,boolean admin){if(deny)throw new IllegalStateException("denied");started=true;return UUID.randomUUID();}
    public void finish(UUID call,long input,long output,boolean reported,String state,String error,ModelRoute route){this.output=output;this.reported=reported;this.state=state;}
    public List<Map<String,Object>> usage(String p,int d){return List.of();}
  }
  ModelGateway gateway(boolean fail){return new ModelGateway(store,null,null,null,new ModelCatalog(List.of()),new ModelProvider(){
    public List<Model> list(ModelCatalog.Provider p,String key){return List.of();}
    public JsonNode complete(ModelRoute route,JsonNode payload){throw new AssertionError("不可退回等待全文");}
    public JsonNode stream(ModelRoute route,JsonNode payload,java.util.function.Consumer<JsonNode> deliver){
      assertTrue(store.started);assertTrue(payload.path("stream").asBoolean());assertTrue(payload.at("/stream_options/include_usage").asBoolean());
      deliver.accept(json.readTree("{\"choices\":[{\"delta\":{\"reasoning_content\":\"private reasoning\"}}]}"));
      deliver.accept(json.readTree("{\"choices\":[{\"delta\":{\"content\":\"正文\"}}]}"));
      if(fail)throw new IllegalStateException("upstream failed");
      return json.readTree("{\"choices\":[{\"message\":{\"content\":\"正文\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":5}}");
    }
  });}
  JsonNode request(){return json.readTree("{\"model\":\"stream-test\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"测试\"}]}");}
  @Test void streamingRetainsReservationAndMeteringWhileOnlyPublishingContentAndThinkingState(){
    var result=gateway(false).stream(new Actor("admin",true),request(),frames::add);
    assertEquals(2,frames.size());assertTrue(frames.get(0).at("/choices/0/delta/reasoning").asBoolean());assertFalse(frames.toString().contains("private reasoning"));assertFalse(frames.toString().contains("never-expose-key"));assertEquals("正文",result.at("/choices/0/message/content").asText());assertEquals("SUCCEEDED",store.state);assertTrue(store.reported);assertEquals(5,store.output);
  }
  @Test void rejectedReservationsDoNotStartAndBrokenStreamsRetainUnknownUsage(){
    store.deny=true;assertThrows(IllegalStateException.class,()->gateway(false).stream(new Actor("employee"),request(),frames::add));assertTrue(frames.isEmpty());
    store.deny=false;assertThrows(IllegalStateException.class,()->gateway(true).stream(new Actor("admin",true),request(),frames::add));assertEquals("UNKNOWN",store.state);assertFalse(store.reported);
  }
}
