package mailuo.workbench.bootstrap.http;
import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import java.util.concurrent.atomic.*;
import mailuo.workbench.ai.transcription.api.SpeechProcessing;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
class SpeechControllerTests {
  @Test void taskIdsAreScopedToOwnerSoAnotherEmployeeCannotCancelThem()throws Exception{
    var owner=new java.util.concurrent.atomic.AtomicReference<>("alice");var seen=new java.util.ArrayList<SpeechProcessing.Request>();
    var controller=new SpeechController(token->new Actor(owner.get()),input->{seen.add(input);return Map.of();});String id=java.util.UUID.randomUUID().toString();
    controller.process(request(),new SpeechProcessing.Request("synthesize",null,"测试",id)).getCallable().call();
    owner.set("bob");controller.process(request(),new SpeechProcessing.Request("cancel",null,id)).getCallable().call();
    assertNotEquals(id,seen.get(0).requestId());assertNotEquals(seen.get(0).requestId(),seen.get(1).text());
    owner.set("alice");controller.process(request(),new SpeechProcessing.Request("cancel",null,id)).getCallable().call();assertEquals(seen.get(0).requestId(),seen.get(2).text());
  }
  MockHttpServletRequest request(){var request=new MockHttpServletRequest();request.addHeader("Authorization","Bearer fixture");return request;}
  @Test void ordinaryEmployeeNeedsNoContractButInvalidSessionsCannotStartInference()throws Exception{
    var called=new AtomicBoolean();var denied=new SpeechController(token->{throw new InvalidSessionException();},input->{called.set(true);return Map.of();});
    assertThrows(InvalidSessionException.class,()->denied.process(request(),new SpeechProcessing.Request("health",null,null)));assertFalse(called.get());
    var allowed=new SpeechController(token->new Actor("alice"),input->Map.of("device","cpu"));var task=allowed.process(request(),new SpeechProcessing.Request("health",null,null));var response=(org.springframework.http.ResponseEntity<?>)task.getCallable().call();assertEquals("cpu",((Map<?,?>)response.getBody()).get("device"));
  }
  @Test void longInferenceRechecksSessionBeforeDelivery(){
    var checks=new AtomicInteger();var controller=new SpeechController(token->new Actor(checks.getAndIncrement()==0?"alice":"bob"),input->Map.of("text","不得交付给另一会话"));
    var task=controller.process(request(),new SpeechProcessing.Request("health",null,null));assertThrows(InvalidSessionException.class,()->task.getCallable().call());assertEquals(2,checks.get());
  }
  @Test void audioAndOutputBoundsAreValidatedWithoutLoggingContent(){
    assertThrows(IllegalArgumentException.class,()->new SpeechController(token->new Actor("alice"),input->Map.of()).process(request(),new SpeechProcessing.Request("synthesize-stream",null,"不得走单帧接口",java.util.UUID.randomUUID().toString())));
    assertThrows(IllegalArgumentException.class,()->new SpeechProcessing.Request("synthesize-stream",null,"a".repeat(5001),java.util.UUID.randomUUID().toString()));
    assertThrows(IllegalArgumentException.class,()->new SpeechProcessing.Request("recognize","a".repeat(2_000_001),null));
    assertThrows(IllegalArgumentException.class,()->new SpeechProcessing.Request("synthesize",null,"a".repeat(501)));
    assertEquals("SpeechRequest[operation=recognize]",new SpeechProcessing.Request("recognize","private-audio",null).toString());
  }
}
