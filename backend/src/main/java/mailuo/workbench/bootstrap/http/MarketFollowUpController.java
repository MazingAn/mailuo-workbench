package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Input;
import mailuo.workbench.business.workforce.api.MarketFollowUp.CustomerPage;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Item;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Page;
import mailuo.workbench.business.workforce.api.MarketFollowUp.StrictInput;
import mailuo.workbench.business.workforce.application.MarketFollowUps;
import mailuo.workbench.business.workforce.application.CustomerFollowUpHistory;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/crm")
public final class MarketFollowUpController {
  public record Form(String requestId, String subject, String outcome, String nextStep, String taskId) implements StrictInput {}
  public record Interview(String requestId,String subject,String outcome,String nextStep) implements StrictInput {}
  private final MarketFollowUps followUps;
  private final CustomerFollowUpHistory customerHistory;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;

  public MarketFollowUpController(MarketFollowUps followUps, CustomerFollowUpHistory customerHistory,
      Identity identity, WorkstationDirectoryWriter writer) {
    this.followUps = followUps;
    this.customerHistory = customerHistory;
    this.identity = identity;
    this.writer = writer;
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @PostMapping("/me/market-customers/{customerId}/follow-ups")
  public Item record(HttpServletRequest request, @PathVariable String customerId, @RequestBody Form form) {
    return writer.call(() -> followUps.record(actor(request),
        new Input(customerId, form.requestId(), form.subject(), form.outcome(), form.nextStep(), form.taskId())));
  }

  @GetMapping("/me/market-customers/{customerId}/follow-ups")
  public Page history(HttpServletRequest request, @PathVariable String customerId,
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
    return writer.call(() -> followUps.history(actor(request), customerId, page, size));
  }

  @GetMapping("/customers/{customerId}/follow-ups")
  public CustomerPage customerHistory(HttpServletRequest request, @PathVariable String customerId,
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
    return writer.call(() -> customerHistory.read(actor(request), customerId, page, size));
  }
  @GetMapping("/customers/{customerId}/follow-ups/{id}")
  public mailuo.workbench.business.workforce.api.MarketFollowUp.CustomerItem detail(HttpServletRequest request,
      @PathVariable String customerId, @PathVariable String id) {
    return writer.call(() -> customerHistory.detail(actor(request), customerId, id));
  }

  @PostMapping("/customers/{customerId}/follow-ups")
  public mailuo.workbench.business.workforce.api.MarketFollowUp.CustomerItem interview(HttpServletRequest request,
      @PathVariable String customerId,@RequestBody Interview form){
    return writer.call(()->customerHistory.record(actor(request),new Input(customerId,form.requestId(),form.subject(),form.outcome(),form.nextStep(),null)));
  }
}
