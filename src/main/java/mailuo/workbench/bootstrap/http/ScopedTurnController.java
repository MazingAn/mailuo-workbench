package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion.EmployeeHint;
import mailuo.workbench.ai.conversation.application.ScopedTurns;
import mailuo.workbench.ai.conversation.application.DesktopIntents;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import tools.jackson.databind.JsonNode;
import mailuo.workbench.business.contracts.application.ContractIntakeDrafts;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/agent/scoped-turn")
public final class ScopedTurnController {
  public record Input(String prompt, List<Ref> references, List<Ref> previousReferences,
                      ScopedTurns.EmployeeContinuation employeeContinuation, ScopedTurns.Selection selection, Integer protocol,
                      ScopedTurns.ContextReceipt contextReceipt) {}
  private final Identity identity;
  private final ContractIntakeDrafts drafts;
  private final ContractManagement contracts;
  private final ScopedTurns turns;
  private final IntentCompletionGateway gateway;

  public ScopedTurnController(Identity identity, ContractIntakeDrafts drafts, ContractManagement contracts,
                              ScopedTurns turns, ModelGateway models) {
    this.identity = identity;
    this.drafts = drafts;
    this.contracts = contracts;
    this.turns = turns;
    this.gateway = new IntentCompletionGateway(models, mailuo.workbench.ai.modelgateway.api.ModelAccounting.PersonalWork.CONTRACT);
  }

  @PostMapping("/{scene}/{id}")
  public ScopedTurns.Result plan(HttpServletRequest request, @PathVariable String scene, @PathVariable String id,
                                 @RequestBody Input input) {
    var scope = scope(request, scene, id);
    if (input.protocol() != null && input.protocol() >= 6)
      return turns.prepareDesktop(scope,input.prompt(),input.references(),input.previousReferences(),input.employeeContinuation(),input.selection(),input.contextReceipt());
    return turns.plan(scope, input.prompt(), input.references(), input.previousReferences(), input.employeeContinuation(), input.selection());
  }

  @PostMapping("/{scene}/{id}/turn/{turnId}/inference/completions")
  public JsonNode complete(HttpServletRequest request, @PathVariable String scene, @PathVariable String id,
      @PathVariable UUID turnId, @RequestParam int attempt, @RequestBody JsonNode body) {
    var scope = scope(request,scene,id);
    return gateway.complete(scope.actor(),body,(challenge,call) -> turns.complete(scope,turnId,attempt,challenge,call));
  }

  @PostMapping("/{scene}/{id}/turn/{turnId}/inference")
  public ScopedTurns.Result resume(HttpServletRequest request, @PathVariable String scene, @PathVariable String id,
      @PathVariable UUID turnId, @RequestBody DesktopIntents.Submission body) {
    return turns.resume(scope(request,scene,id),turnId,body);
  }

  public record EmployeeCandidates(String literal, List<EmployeeHint> hints) {}
  public record PendingInput(mailuo.workbench.ai.conversation.application.GeneralTurns.PendingInput pending) {}
  @PostMapping("/{scene}/{id}/employee-pending")
  public PendingInput pending(HttpServletRequest request, @PathVariable String scene, @PathVariable String id,
                              @RequestBody ScopedTurns.EmployeeContinuation receipt) {
    return new PendingInput(turns.pendingInput(scope(request, scene, id), receipt));
  }
  @PostMapping("/{scene}/{id}/employee-candidates")
  public ScopedTurns.Result employee(HttpServletRequest request, @PathVariable String scene, @PathVariable String id,
                                     @RequestBody EmployeeCandidates input) {
    return turns.employee(scope(request, scene, id), input.literal(), input.hints());
  }

  private ScopedTurns.Scope scope(HttpServletRequest request, String scene, String id) {
    var actor = identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
    boolean full = switch (scene) {
      case "CONTRACT_INTAKE" -> {
        if (drafts.get(actor, UUID.fromString(id)).registered() != null)
          throw new IllegalStateException("合同已登记，请从台账跟进");
        yield true;
      }
      case "CONTRACT_FOLLOW_UP" -> contracts.followUp(actor, id).allNodes();
      default -> throw new IllegalArgumentException("不支持该专用对话场景");
    };
    return new ScopedTurns.Scope(actor, scene, id, full);
  }

}
