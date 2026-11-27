package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Update;
import mailuo.workbench.business.contracts.api.ContractLifecycle.View;
import mailuo.workbench.business.contracts.application.ContractFulfillment;
import mailuo.workbench.business.contracts.application.ContractFollowUps;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/contracts/{id}/fulfillment")
public final class ContractFulfillmentController {
  private final ContractFulfillment fulfillment;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  private final ContractFollowUps followUps;

  public ContractFulfillmentController(ContractFulfillment fulfillment, Identity identity, WorkstationDirectoryWriter writer,
      ContractFollowUps followUps) {
    this.fulfillment = fulfillment;
    this.identity = identity;
    this.writer = writer;
    this.followUps = followUps;
  }

  @GetMapping
  public View read(@PathVariable String id, HttpServletRequest request) {
    return fulfillment.read(actor(request), id);
  }

  @PutMapping
  public View update(@PathVariable String id, @RequestBody Update input, HttpServletRequest request) {
    var updated = writer.call(() -> fulfillment.update(actor(request), id, input));
    followUps.fulfillmentChanged(id, updated.state().status());
    return updated;
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
}
