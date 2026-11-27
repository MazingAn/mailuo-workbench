package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.business.contracts.api.ContractFollowUp.Actual;
import mailuo.workbench.business.contracts.api.ContractFollowUp.Plan;
import mailuo.workbench.business.contracts.api.ContractFollowUp.Planned;
import mailuo.workbench.business.contracts.api.ContractIntake.FollowUpAnswer;
import mailuo.workbench.business.contracts.api.ContractIntake.FollowUpQuestion;
import mailuo.workbench.business.contracts.api.ContractIntake.FollowUpMessage;
import mailuo.workbench.business.contracts.application.ContractFollowUps;
import mailuo.workbench.business.contracts.application.ContractIntakeAgent;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/contracts")
public final class ContractFollowUpController {
  private final ContractFollowUps followUp;
  private final Identity identity;
  private final ContractIntakeAgent agent;

  public ContractFollowUpController(ContractFollowUps followUp, Identity identity, ContractIntakeAgent agent) {
    this.followUp = followUp;
    this.identity = identity;
    this.agent = agent;
  }

  @GetMapping("/{id}/follow-up")
  public Plan read(@PathVariable String id, HttpServletRequest request) {
    return followUp.plan(actor(request), id);
  }

  @PostMapping("/{id}/follow-up/harness/connection")
  public org.springframework.http.ResponseEntity<mailuo.workbench.business.contracts.port.out.ContractModel.DesktopConnection> connection(
      @PathVariable String id, HttpServletRequest request) {
    var actor = actor(request);
    followUp.plan(actor, id);
    return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
        .body(agent.directConversation(actor));
  }

  @GetMapping("/follow-up/by-task/{id}")
  public Plan byTask(@PathVariable String id, HttpServletRequest request) {
    return followUp.forTask(actor(request), id);
  }

  @PutMapping("/{id}/follow-up/{node}/actual")
  public Plan actual(@PathVariable String id, @PathVariable String node, @RequestBody Actual input,
      HttpServletRequest request) {
    return followUp.recordActual(actor(request), id, node, input);
  }

  @PutMapping("/{id}/follow-up/{node}/plan")
  public Plan plan(@PathVariable String id, @PathVariable String node, @RequestBody Planned input,
      HttpServletRequest request) {
    return followUp.recordPlan(actor(request), id, node, input);
  }

  @PostMapping("/{id}/follow-up/questions")
  public FollowUpAnswer ask(@PathVariable String id, @RequestBody FollowUpQuestion input, HttpServletRequest request) {
    var actor = actor(request);
    var plan = followUp.plan(actor, id);
    return agent.answer(actor, followUp.customerForPlan(actor, id), input.question(), plan);
  }

  @GetMapping("/{id}/follow-up/questions")
  public java.util.List<FollowUpMessage> questions(@PathVariable String id, HttpServletRequest request) {
    var actor = actor(request);
    var plan = followUp.plan(actor, id);
    return agent.followUpHistory(actor, id, plan.canEditPlans());
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
}
