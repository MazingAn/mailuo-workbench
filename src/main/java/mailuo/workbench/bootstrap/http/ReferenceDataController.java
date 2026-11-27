package mailuo.workbench.bootstrap.http;

import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.directory.api.Classification;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.platform.directory.application.ReferenceData;
import mailuo.workbench.platform.directory.domain.*;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/reference")
public final class ReferenceDataController {
  private final ReferenceData references;
  private final CrmCustomers customers;
  private final SessionAuthenticator identity;
  private final WorkstationDirectoryWriter writer;

  public ReferenceDataController(
      ReferenceData references, CrmCustomers customers, SessionAuthenticator identity, WorkstationDirectoryWriter writer) {
    this.references = references;
    this.customers = customers;
    this.identity = identity;
    this.writer = writer;
  }

  private Actor actor(HttpServletRequest r) {
    return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));
  }

  @GetMapping("/customers")
  public List<CustomerCard> customers(HttpServletRequest r) {
    return customers.allReadable(actor(r));
  }

  @GetMapping("/classifications")
  public List<Classification> classifications(@RequestParam(required = false) Classification.Kind kind, HttpServletRequest r) {
    var items = references.classifications(actor(r));
    return kind == null ? items : items.stream().filter(item -> item.kind() == kind).toList();
  }

  @PostMapping("/customers")
  public void saveCustomer(HttpServletRequest r, @RequestBody CustomerCard card) {
    writer.run(() -> {
      var actor = actor(r);
      if (card.version() == 0) customers.create(actor, card);
      else customers.update(actor, card.id(), card);
    });
  }

  @PostMapping("/classifications")
  public void saveClassification(HttpServletRequest r, @RequestBody Classification card) {
    writer.run(() -> references.saveClassification(actor(r), card));
  }
}
