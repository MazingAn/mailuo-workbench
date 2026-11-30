package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.invoices.api.FinanceLedger.*;
import mailuo.workbench.business.invoices.application.CashReconciliation;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/finance")
public final class CashReconciliationController {
  private final CashReconciliation finance;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  public CashReconciliationController(CashReconciliation finance, Identity identity, WorkstationDirectoryWriter writer) {
    this.finance = finance;
    this.identity = identity;
    this.writer = writer;
  }
  private Actor actor(HttpServletRequest request) { return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization"))); }
  @GetMapping("/context")
  public Context context(HttpServletRequest req) { return finance.context(actor(req)); }
  @GetMapping("/flows")
  public Page<Flow> flows(HttpServletRequest req, @RequestParam String organizationId,
      @RequestParam(defaultValue="0") int offset, @RequestParam(defaultValue="20") int limit) {
    return finance.flows(actor(req),organizationId,offset,limit);
  }
  @GetMapping("/flows/{id}")
  public FlowDetail flow(HttpServletRequest req, @PathVariable String id) { return finance.flowDetail(actor(req),id); }
  @PutMapping("/flows/{id}")
  public FlowDetail register(HttpServletRequest req, @PathVariable String id, @RequestBody Registration entry) {
    return writer.call(() -> finance.register(actor(req),id,entry));
  }
  @GetMapping("/invoices")
  public Page<InvoiceBalance> invoices(HttpServletRequest req, @RequestParam String organizationId,
      @RequestParam(required=false) String flowId, @RequestParam(defaultValue="") String q,
      @RequestParam(defaultValue="0") int offset, @RequestParam(defaultValue="20") int limit) {
    return finance.invoices(actor(req),organizationId,flowId,q,offset,limit);
  }
  @GetMapping("/invoices/{id}")
  public InvoiceDetail invoice(HttpServletRequest req, @PathVariable String id) { return finance.invoiceDetail(actor(req),id); }
  @PutMapping("/flows/{id}/allocations/{requestId}")
  public FlowDetail allocate(HttpServletRequest req, @PathVariable String id, @PathVariable String requestId, @RequestBody Allocate input) {
    return writer.call(() -> finance.allocate(actor(req),id,requestId,input));
  }
  @PutMapping("/flows/{id}/allocations/{allocationId}/reversals/{requestId}")
  public FlowDetail reverse(HttpServletRequest req,@PathVariable String id,@PathVariable String allocationId,
      @PathVariable String requestId,@RequestBody Reverse input) {
    return writer.call(() -> finance.reverse(actor(req),id,allocationId,requestId,input));
  }
}
