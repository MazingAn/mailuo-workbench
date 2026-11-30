package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting.*;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.business.contracts.application.*;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/contracts/model-calls/{scope}/{objectId}")
public final class ContractModelCallsController {
  private final Identity identity;
  private final ContractFollowUps followUps;
  private final ContractIntakeDrafts drafts;
  private final ContractIntakeAgent agent;
  private final ContractIntakeService intake;
  private final ModelGateway gateway;
  public ContractModelCallsController(Identity identity,ContractFollowUps followUps,ContractIntakeDrafts drafts,
      ContractIntakeAgent agent,ContractIntakeService intake,ModelGateway gateway) {
    this.identity = identity; this.followUps = followUps; this.drafts = drafts;
    this.agent = agent; this.intake = intake; this.gateway = gateway;
  }
  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
  @PostMapping("/reserve") public Reservation reserve(HttpServletRequest request,@PathVariable String scope,
      @PathVariable String objectId,@RequestBody DirectRequest input) {
    var actor = actor(request);
    switch (scope) {
      case "extraction" -> {
        var id = UUID.fromString(objectId);
        intake.requireIntakeSession(actor,agent.sessionCustomer(actor,id));
        agent.context(actor,id);
      }
      case "draft" -> {
        if (drafts.get(actor,UUID.fromString(objectId)).registered() != null)
          throw new IllegalStateException("合同已登记，请从台账跟进");
      }
      case "follow-up" -> followUps.plan(actor,objectId);
      default -> throw new IllegalArgumentException("不支持此合同模型调用场景");
    }
    return gateway.reserveDesktopContract(actor,scope + "/" + objectId,"extraction".equals(scope),input);
  }

  // 收据只能结算本员工在同一对象下的既有预留。业务对象在调用期间归档不会阻止已经发生的结算。
  @PutMapping("/{callId}/receipt") @ResponseStatus(HttpStatus.NO_CONTENT)
  public void receipt(HttpServletRequest request,@PathVariable String scope,@PathVariable String objectId,
      @PathVariable UUID callId,@RequestBody Receipt input) {
    gateway.acceptDesktopReceipt(actor(request),scope + "/" + objectId,callId,input);
  }
}
