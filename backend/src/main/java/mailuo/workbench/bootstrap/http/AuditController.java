package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import mailuo.workbench.platform.audit.api.OperationEvent;
import mailuo.workbench.platform.audit.port.out.OperationAuditStore;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.application.*;
import org.springframework.web.bind.annotation.*;

@RestController
public final class AuditController {
  private final OperationAuditStore store;
  private final AccessControl access;
  private final SessionAuthenticator identity;

  public AuditController(
      OperationAuditStore store, AccessControl access, SessionAuthenticator identity) {
    this.store = store;
    this.access = access;
    this.identity = identity;
  }

  @GetMapping("/api/v1/admin/audit")
  public List<OperationEvent> search(
      HttpServletRequest request,
      @RequestParam(required = false) java.util.UUID requestId,
      @RequestParam(required = false) String actor,
      @RequestParam(required = false) String object,
      @RequestParam(required = false) String action,
      @RequestParam(required = false) Instant from,
      @RequestParam(required = false) Instant until,
      @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "50") int limit) {
    access.require(
        identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization"))),
        "audit.read",
        null,
        null);
    if (requestId != null) return store.byId(requestId).stream().toList();
    return store.search(actor, object, action, from, until, offset, limit);
  }
}
