package mailuo.workbench.bootstrap.http;

import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.atomic.AtomicInteger;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class SpeechProofreadControllerTests {
  private MockHttpServletRequest request() {
    var request = new MockHttpServletRequest(); request.addHeader("Authorization", "Bearer fixture"); return request;
  }
  private ModelExecution models(AtomicInteger calls) {
    return (ModelExecution) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ModelExecution.class}, (proxy, method, args) -> {
      calls.incrementAndGet();
      if (method.getName().equals("defaultModel")) return new ModelExecution.DefaultModel("allowed", "授权模型");
      if (method.getName().equals("extract")) return "{\"text\":\"检查项目。\"}";
      throw new AssertionError("不应读取业务或使用其他模型操作");
    });
  }
  @Test void invalidSessionNeverInvokesModelAndInputNeverAppearsInToString() {
    var calls = new AtomicInteger();
    var controller = new SpeechProofreadController(token -> { throw new InvalidSessionException(); }, models(calls));
    assertThrows(InvalidSessionException.class, () -> controller.proofread(request(), new SpeechProofreadController.Input("私人语音")));
    assertEquals(0, calls.get()); assertFalse(new SpeechProofreadController.Input("私人语音").toString().contains("私人语音"));
  }
  @Test void deliversCheckedTextWithoutContractAndRechecksIdentityAfterInference() throws Exception {
    var calls = new AtomicInteger();
    var controller = new SpeechProofreadController(token -> new Actor("alice"), models(calls));
    var response = (org.springframework.http.ResponseEntity<?>) controller.proofread(request(), new SpeechProofreadController.Input("检查项目")).getCallable().call();
    assertEquals("检查项目。", ((mailuo.workbench.ai.transcription.application.SpeechProofreading.Result) response.getBody()).text()); assertEquals("no-store", response.getHeaders().getFirst("Cache-Control")); assertEquals(2, calls.get());
    var checks = new AtomicInteger();
    controller = new SpeechProofreadController(token -> new Actor(checks.incrementAndGet() < 3 ? "alice" : "bob"), models(calls));
    var task = controller.proofread(request(), new SpeechProofreadController.Input("检查项目"));
    assertThrows(InvalidSessionException.class, () -> task.getCallable().call());
  }
}
