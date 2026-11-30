package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.GeneralTurns;
import mailuo.workbench.ai.conversation.application.DesktopIntents;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/agent/conversations/{conversationId}")
public final class GeneralTurnController {
  public record Input(String prompt, List<Ref> references, Integer protocol,
                      List<mailuo.workbench.ai.conversation.application.ContractCustomer.Mention> customerMentions,
                      String expectedPreviousTurnId, String selectedValue, GeneralTurns.PendingAction pendingAction) {
    public Input(String prompt, List<Ref> references, Integer protocol,
                 List<mailuo.workbench.ai.conversation.application.ContractCustomer.Mention> mentions) {
      this(prompt, references, protocol, mentions, null, null, null);
    }
    public Input(String prompt, List<Ref> references, Integer protocol,
                 List<mailuo.workbench.ai.conversation.application.ContractCustomer.Mention> mentions, String previous) {
      this(prompt, references, protocol, mentions, previous, null, null);
    }
  }

  private final Identity identity;
  private final GeneralTurns turns;
  private final IntentCompletionGateway gateway;

  public GeneralTurnController(Identity identity, GeneralTurns turns) {
    this(identity, turns, null);
  }
  @org.springframework.beans.factory.annotation.Autowired
  public GeneralTurnController(Identity identity, GeneralTurns turns, ModelGateway models) {
    this.identity = identity;
    this.turns = turns;
    this.gateway = new IntentCompletionGateway(models);
  }

  @GetMapping("/pending-input")
  public ResponseEntity<GeneralTurns.PendingInput> pendingInput(HttpServletRequest request, @PathVariable String conversationId) {
    return turns.pendingInput(actor(request), conversationId).map(input -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(input))
        .orElseGet(() -> ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build());
  }

  @PostMapping("/general-turn/prepare")
  public GeneralTurns.Plan prepare(HttpServletRequest request, @PathVariable String conversationId, @RequestBody Input input) {
    return turns.prepare(actor(request), conversationId, input.prompt(), input.references(), input.protocol() == null ? 1 : input.protocol(),
        input.customerMentions(), input.expectedPreviousTurnId(), input.selectedValue(), input.pendingAction());
  }

  @PostMapping("/general-turn/{turnId}/inference")
  public GeneralTurns.Plan resumeInference(HttpServletRequest request, @PathVariable String conversationId, @PathVariable UUID turnId,
                                           @RequestBody DesktopIntents.Submission submission) {
    return turns.resumeInference(actor(request), conversationId, turnId, submission);
  }

  @PostMapping("/general-turn/{turnId}/inference/completions")
  public JsonNode completeInference(HttpServletRequest request, @PathVariable String conversationId, @PathVariable UUID turnId,
                                    @RequestParam int attempt, @RequestBody JsonNode body) {
    var actor = actor(request);
    return gateway.complete(actor, body, (challenge, call) -> turns.completeInference(actor, conversationId, turnId, attempt, challenge, call));
  }

  public record Candidates(List<mailuo.workbench.ai.conversation.application.ContractCustomer.Suggestion> suggestions,
                           boolean available, boolean overflow) {}
  @PostMapping("/general-turn/{turnId}/customer-candidates")
  public GeneralTurns.Plan matchCustomer(HttpServletRequest request, @PathVariable String conversationId,
      @PathVariable UUID turnId, @RequestBody Candidates body) {
    return turns.matchCustomer(actor(request), conversationId, turnId, body.suggestions(), body.available(), body.overflow());
  }

  public record Completion(List<mailuo.workbench.ai.conversation.application.WorkPublication.Input> steps,
                           List<mailuo.workbench.ai.conversation.application.DirectoryQuestion.EmployeeHint> employeeHints) {
    public Completion(List<mailuo.workbench.ai.conversation.application.WorkPublication.Input> steps) { this(steps, List.of()); }
  }
  @PostMapping("/general-turn/{turnId}/finalize")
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

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
}
