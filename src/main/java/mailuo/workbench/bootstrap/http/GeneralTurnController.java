package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.GeneralTurns;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/agent/conversations/{conversationId}/general-turn")
public final class GeneralTurnController {
  public record Input(String prompt, List<Ref> references) {}

  private final Identity identity;
  private final GeneralTurns turns;

  public GeneralTurnController(Identity identity, GeneralTurns turns) {
    this.identity = identity;
    this.turns = turns;
  }

  @PostMapping("/prepare")
  public GeneralTurns.Plan prepare(HttpServletRequest request, @PathVariable String conversationId, @RequestBody Input input) {
    return turns.prepare(actor(request), conversationId, input.prompt(), input.references());
  }

  @PostMapping("/{turnId}/finalize")
  public Turn publish(HttpServletRequest request, @PathVariable String conversationId, @PathVariable UUID turnId) {
    return turns.publish(actor(request), conversationId, turnId);
  }

  @ExceptionHandler(mailuo.workbench.ai.conversation.application.AgentConversations.Missing.class)
  @ResponseStatus(org.springframework.http.HttpStatus.NOT_FOUND)
  public java.util.Map<String, String> missing() {
    return java.util.Map.of("code", "CONVERSATION_NOT_FOUND", "message", "对话不存在");
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
}
