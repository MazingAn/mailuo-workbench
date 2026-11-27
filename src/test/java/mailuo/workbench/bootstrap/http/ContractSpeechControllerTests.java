package mailuo.workbench.bootstrap.http;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import mailuo.workbench.ai.transcription.api.SpeechProcessing;
import mailuo.workbench.platform.identity.api.InvalidSessionException;

class ContractSpeechControllerTests {
  @Test void invalidSessionCannotStartInference() {
    var called = new AtomicBoolean();
    var controller = new ContractSpeechController(token -> { throw new InvalidSessionException(); }, null,
        input -> { called.set(true); return java.util.Map.of(); });
    var request = new MockHttpServletRequest();
    request.addHeader("Authorization", "Bearer invalid");
    assertThrows(InvalidSessionException.class, () -> controller.process(UUID.randomUUID(), new SpeechProcessing.Request("health", null, null), request));
    assertFalse(called.get());
  }
}
