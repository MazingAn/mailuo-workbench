package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion.EmployeeHint;
import mailuo.workbench.ai.conversation.application.TurnPlanner;
import mailuo.workbench.business.contracts.application.ContractIntakeDrafts;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.api.Actor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/agent/scoped-turn")
public final class ScopedTurnController {
  public record Input(String prompt, List<Ref> references, List<Ref> previousReferences) {}
  private final Identity identity;
  private final ContractIntakeDrafts drafts;
  private final ContractManagement contracts;
  private final TurnPlanner planner;

  public ScopedTurnController(Identity identity, ContractIntakeDrafts drafts, ContractManagement contracts,
                              TurnPlanner planner) {
    this.identity = identity;
    this.drafts = drafts;
    this.contracts = contracts;
    this.planner = planner;
  }

  @PostMapping("/{scene}/{id}")
  public TurnPlanner.Scoped plan(HttpServletRequest request, @PathVariable String scene, @PathVariable String id,
                                 @RequestBody Input input) {
    var actor = sceneActor(request, scene, id);
    return planner.planScoped(actor, input.prompt(), input.references(), scene,
        input.previousReferences() == null ? List.of() : input.previousReferences());
  }

  public record EmployeeCandidates(String literal, List<EmployeeHint> hints) {}
  @PostMapping("/{scene}/{id}/employee-candidates")
  public TurnPlanner.Scoped employee(HttpServletRequest request, @PathVariable String scene, @PathVariable String id,
                                     @RequestBody EmployeeCandidates input) {
    return planner.scopedEmployee(sceneActor(request, scene, id), input.literal(), input.hints());
  }

  private Actor sceneActor(HttpServletRequest request, String scene, String id) {
    var actor = identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
    switch (scene) {
      case "CONTRACT_INTAKE" -> {
        if (drafts.get(actor, UUID.fromString(id)).registered() != null)
          throw new IllegalStateException("合同已登记，请从台账跟进");
      }
      case "CONTRACT_FOLLOW_UP" -> contracts.followUp(actor, id);
      default -> throw new IllegalArgumentException("不支持该专用对话场景");
    }
    return actor;
  }

  @ExceptionHandler(TurnIntent.Unavailable.class)
  @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
  public Map<String, String> unavailable(TurnIntent.Unavailable failure) {
    return Map.of("code", "INTENT_" + failure.reason().name(), "message", failure.publicMessage());
  }
}
