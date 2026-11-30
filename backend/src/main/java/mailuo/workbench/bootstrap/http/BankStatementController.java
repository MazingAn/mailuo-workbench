package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.invoices.api.BankStatement.*;
import mailuo.workbench.business.invoices.application.BankStatementImports;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/finance/imports/{batchId}")
public final class BankStatementController {
  private final BankStatementImports imports;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  public BankStatementController(BankStatementImports imports,Identity identity,WorkstationDirectoryWriter writer) {
    this.imports = imports;
    this.identity = identity;
    this.writer = writer;
  }
  private Actor actor(HttpServletRequest req) {
    return identity.currentActor(BearerSessionToken.from(req.getHeader("Authorization")));
  }
  @PutMapping("/preview")
  public Report preview(HttpServletRequest req,@PathVariable String batchId,@RequestBody Input input) {
    return writer.call(() -> imports.preview(actor(req),batchId,input));
  }
  @PutMapping("/confirm")
  public Report confirm(HttpServletRequest req,@PathVariable String batchId) {
    return writer.call(() -> imports.confirm(actor(req),batchId));
  }
  @GetMapping
  public Report report(HttpServletRequest req,@PathVariable String batchId) { return imports.report(actor(req),batchId); }
}
