package mailuo.workbench.bootstrap.http;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.api.InvalidSessionException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import tools.jackson.databind.json.JsonMapper;

class ScopedTurnControllerTests {
  private final ScopedTurnController.Input question = new ScopedTurnController.Input("公司有多少人？", List.of(), null, null, null, null,null);

  @Test void missingOrRevokedBearerStopsTheRequestBeforeAnyScopeOrBusinessQuery() {
    var controller = new ScopedTurnController(token -> { throw new InvalidSessionException(); }, null, null, null, null);
    var request = new MockHttpServletRequest();
    assertThrows(InvalidSessionException.class, () -> controller.plan(request,"CONTRACT_FOLLOW_UP","sample",question));
    request.addHeader("Authorization","Bearer revoked");
    assertThrows(InvalidSessionException.class, () -> controller.plan(request,"CONTRACT_INTAKE","sample",question));
  }

  @Test void anUnknownSceneCannotSelectAGenericUnscopedRead() {
    var controller = new ScopedTurnController(token -> {
      assertEquals("fixture", token);
      return new Actor("reader");
    }, null, null, null, null);
    var request = new MockHttpServletRequest();
    request.addHeader("Authorization","Bearer fixture");
    assertThrows(IllegalArgumentException.class, () -> controller.plan(request,"GENERAL","sample",question));
  }

  @Test void bothChatControllersKeepModelFailuresDistinctFromBusinessAccessDenials() throws Exception {
    record Case(RuntimeException failure, int status, String code) {}
    var json = JsonMapper.builder().build();
    for (var example : List.of(
        new Case(new TurnIntent.Unavailable(TurnIntent.Failure.NOT_AUTHORIZED), 403, "INTENT_NOT_AUTHORIZED"),
        new Case(new TurnIntent.Unavailable(TurnIntent.Failure.DAILY_QUOTA), 429, "INTENT_DAILY_QUOTA"),
        new Case(new TurnIntent.Unavailable(TurnIntent.Failure.NO_DEFAULT), 503, "INTENT_NO_DEFAULT"),
        new Case(new TurnIntent.Unavailable(), 503, "INTENT_UNAVAILABLE"),
        new Case(new AccessDenied(), 403, "FORBIDDEN"))) {
      Identity fail = token -> { throw example.failure(); };
      var mvc = MockMvcBuilders.standaloneSetup(new GeneralTurnController(fail, null),
          new ScopedTurnController(fail, null, null, null, null)).setControllerAdvice(new WorkstationErrors()).build();
      for (var path : List.of("/api/v1/agent/conversations/sample/general-turn/prepare",
          "/api/v1/agent/scoped-turn/CONTRACT_FOLLOW_UP/sample")) {
        var response = mvc.perform(post(path).header("Authorization", "Bearer fixture")
            .contentType("application/json").content("{}"))
            .andReturn().getResponse();
        assertEquals(example.status(), response.getStatus(), path);
        assertEquals(example.code(), json.readTree(response.getContentAsByteArray()).path("code").asString(), path);
      }
    }
  }
}
