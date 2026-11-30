package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.business.crm.application.CustomerImports;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/crm/customers")
public final class CrmCustomerController {
  private final CrmCustomers customers;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  private final CustomerImports imports;

  public CrmCustomerController(CrmCustomers customers, Identity identity, WorkstationDirectoryWriter writer, CustomerImports imports) {
    this.customers = customers;
    this.identity = identity;
    this.writer = writer;
    this.imports = imports;
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @GetMapping
  public CrmCustomers.Page list(@RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "50") int limit,
      @RequestParam(required = false) CustomerCard.Type type,
      @RequestParam(required = false) String organizationId, @RequestParam(required = false) String companyId,
      @RequestParam(defaultValue = "false") boolean enabledOnly,
      HttpServletRequest request) {
    return customers.search(actor(request), q, offset, limit, type, organizationId, companyId, enabledOnly);
  }

  @GetMapping("/{id}")
  public CustomerCard get(@PathVariable String id, HttpServletRequest request) {
    return customers.requireReadable(actor(request), id);
  }

  @GetMapping("/lookup/companies")
  public List<CrmCustomers.CompanyMatch> matchCompanies(@RequestParam String q, HttpServletRequest request) {
    return customers.matchCompanies(actor(request), q, 25);
  }

  @PostMapping("/import/preview")
  public List<CustomerImports.Result> previewImport(@RequestBody CustomerImports.Batch batch, HttpServletRequest request) {
    return imports.handle(actor(request), batch, false);
  }

  @PostMapping("/import")
  public List<CustomerImports.Result> importBatch(@RequestBody CustomerImports.Batch batch, HttpServletRequest request) {
    return writer.call(() -> imports.handle(actor(request), batch, true));
  }

  @PostMapping
  public CustomerCard create(@RequestBody CustomerCard card, HttpServletRequest request) {
    return writer.call(() -> customers.create(actor(request), card));
  }

  @PutMapping("/{id}")
  public CustomerCard update(@PathVariable String id, @RequestBody CustomerCard card, HttpServletRequest request) {
    return writer.call(() -> customers.update(actor(request), id, card));
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable String id, @RequestParam long version, HttpServletRequest request) {
    writer.run(() -> customers.delete(actor(request), id, version));
  }
}
