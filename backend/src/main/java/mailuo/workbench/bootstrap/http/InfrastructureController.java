package mailuo.workbench.bootstrap.http;

import mailuo.workbench.platform.identity.api.AccessDenied;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import mailuo.workbench.bootstrap.ops.DirectoryAdminOperations;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.application.*;
import org.springframework.web.bind.annotation.*;

@RestController
public final class InfrastructureController {
  private final SessionAuthenticator identity;
  private final AccessControl access;
  private final DirectoryAdminOperations directory;

  public InfrastructureController(
      SessionAuthenticator identity, AccessControl access, DirectoryAdminOperations directory) {
    this.identity = identity;
    this.access = access;
    this.directory = directory;
  }

  @GetMapping("/api/v1/admin/settings/catalog")
  public Map<String, Object> catalog(HttpServletRequest request) {
    var actor = identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
    if (!access.permits(actor, "permissions.manage", null, null)
        && !access.permits(actor, "models.manage", null, null)
        && !access.permits(actor, "assessment.manage", null, null)
        && !access.permits(actor, "audit.read", null, null)) {
      if (actor.hasPermission("customers.read") || actor.hasPermission("customers.manage")) {
        var organizations = directory.snapshot().organizations().stream()
            .filter(org -> access.permits(actor, "customers.read", org.id(), null)
                || access.permits(actor, "customers.manage", org.id(), null))
            .map(org -> Map.of("id", org.id(), "displayName", org.displayName()))
            .toList();
        return Map.of("people", List.of(), "organizations", organizations);
      }
      throw new AccessDenied();
    }
    var snapshot = directory.snapshot();
    return Map.of(
        "people",
        snapshot.people().stream()
            .map(p -> Map.of("id", p.id(), "displayName", p.displayName()))
            .toList(),
        "organizations",
        snapshot.organizations());
  }
}
