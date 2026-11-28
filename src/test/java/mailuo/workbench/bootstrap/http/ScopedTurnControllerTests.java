package mailuo.workbench.bootstrap.http;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.InvalidSessionException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ScopedTurnControllerTests {
  private final ScopedTurnController.Input question = new ScopedTurnController.Input("公司有多少人？", List.of(), null);

  @Test void missingOrRevokedBearerStopsTheRequestBeforeAnyScopeOrBusinessQuery() {
    var controller = new ScopedTurnController(token -> { throw new InvalidSessionException(); }, null, null, null);
    var request = new MockHttpServletRequest();
    assertThrows(InvalidSessionException.class, () -> controller.plan(request,"CONTRACT_FOLLOW_UP","sample",question));
    request.addHeader("Authorization","Bearer revoked");
    assertThrows(InvalidSessionException.class, () -> controller.plan(request,"CONTRACT_INTAKE","sample",question));
  }

  @Test void anUnknownSceneCannotSelectAGenericUnscopedRead() {
    var controller = new ScopedTurnController(token -> {
      assertEquals("fixture", token);
      return new Actor("reader");
    }, null, null, null);
    var request = new MockHttpServletRequest();
    request.addHeader("Authorization","Bearer fixture");
    assertThrows(IllegalArgumentException.class, () -> controller.plan(request,"GENERAL","sample",question));
  }
}
