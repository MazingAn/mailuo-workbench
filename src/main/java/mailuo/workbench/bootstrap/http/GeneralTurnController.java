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
  public record Input(String prompt, List<Ref> references, Integer protocol,
                      List<mailuo.workbench.ai.conversation.application.ContractCustomer.Mention> customerMentions) {}

  private final Identity identity;
  private final GeneralTurns turns;

  public GeneralTurnController(Identity identity, GeneralTurns turns) {
    this.identity = identity;
    this.turns = turns;
  }

  @PostMapping("/prepare")
  public GeneralTurns.Plan prepare(HttpServletRequest request, @PathVariable String conversationId, @RequestBody Input input) {
    return turns.prepare(actor(request), conversationId, input.prompt(), input.references(), input.protocol() == null ? 1 : input.protocol(), input.customerMentions());
  }

  public record Candidates(List<mailuo.workbench.ai.conversation.application.ContractCustomer.Suggestion> suggestions,
                           boolean available, boolean overflow) {}
  @PostMapping("/{turnId}/customer-candidates")
  public GeneralTurns.Plan matchCustomer(HttpServletRequest request, @PathVariable String conversationId,
      @PathVariable UUID turnId, @RequestBody Candidates body) {
    return turns.matchCustomer(actor(request), conversationId, turnId, body.suggestions(), body.available(), body.overflow());
  }

  public record Completion(List<mailuo.workbench.ai.conversation.application.WorkPublication.Input> steps,
                           List<mailuo.workbench.ai.conversation.application.DirectoryQuestion.EmployeeHint> employeeHints) {
    public Completion(List<mailuo.workbench.ai.conversation.application.WorkPublication.Input> steps) { this(steps, List.of()); }
  }
  @PostMapping("/{turnId}/finalize")
  public Turn publish(HttpServletRequest request, @PathVariable String conversationId, @PathVariable UUID turnId,
      @RequestBody(required=false) Completion completed) {
    return turns.publish(actor(request),conversationId,turnId,completed==null || completed.steps()==null ? List.of() : completed.steps(),
        completed==null || completed.employeeHints()==null ? List.of() : completed.employeeHints());
  }

  @ExceptionHandler(mailuo.workbench.ai.conversation.application.AgentConversations.Missing.class)
  @ResponseStatus(org.springframework.http.HttpStatus.NOT_FOUND)
  public java.util.Map<String, String> missing() {
    return java.util.Map.of("code", "CONVERSATION_NOT_FOUND", "message", "对话不存在");
  }

  @ExceptionHandler(mailuo.workbench.ai.conversation.application.TurnIntent.Unavailable.class)
  @ResponseStatus(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)
  public java.util.Map<String, String> interpreterUnavailable(mailuo.workbench.ai.conversation.application.TurnIntent.Unavailable error) {
    return java.util.Map.of("code","INTENT_" + error.reason().name(),"message",error.publicMessage());
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
}
