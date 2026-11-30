package mailuo.workbench.bootstrap.http;

import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.identity.api.AccessRole;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.*;
import mailuo.workbench.bootstrap.ops.DirectoryAdminOperations;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.PermissionModule;
import mailuo.workbench.platform.identity.application.*;
import mailuo.workbench.platform.identity.domain.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/access")
public final class AccessController {
  private final AccessControl access;
  private final SessionAuthenticator identity;
  private final DirectoryAdminOperations directory;
  private final PermissionCatalog catalog;

  public AccessController(AccessControl access, SessionAuthenticator identity, DirectoryAdminOperations directory,
      PermissionCatalog catalog) {
    this.access = access;
    this.identity = identity;
    this.directory = directory;
    this.catalog = catalog;
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @GetMapping("/roles")
  public List<AccessRole> roles(HttpServletRequest r) {
    return access.roles(actor(r));
  }

  @GetMapping("/actions")
  public List<String> actions(HttpServletRequest r) {
    access.require(actor(r), "permissions.manage", null, null);
    return catalog.actions();
  }

  @GetMapping("/modules")
  public List<PermissionModule> modules(HttpServletRequest r) {
    access.require(actor(r), "permissions.manage", null, null);
    return catalog.modules();
  }

  @PostMapping("/roles")
  public void save(HttpServletRequest r, @RequestBody AccessRole role) {
    access.saveRole(actor(r), role);
  }

  public record Person(String personId) {}

  @PostMapping("/grants/list")
  public List<AccessGrant> grants(HttpServletRequest r, @RequestBody Person body) {
    var actor = actor(r);
    directory.requireOrdinaryPerson(body.personId());
    return access.grants(actor, body.personId());
  }

  public record Grant(
      String personId,
      String roleId,
      AccessGrant.Scope scope,
      Set<String> organizationIds,
      Instant effectiveUntil,
      UUID requestId) {}

  @PostMapping("/grants")
  public GrantId grant(HttpServletRequest r, @RequestBody Grant body) {
    var actor = actor(r);
    directory.requireOrdinaryPerson(body.personId());
    return new GrantId(access.grant(
        actor,
        new AccessGrant(
            UUID.randomUUID(),
            body.personId(),
            body.roleId(),
            body.scope(),
            body.organizationIds(),
            actor.employeeId(),
            body.effectiveUntil()), body.requestId()));
  }

  public record GrantId(UUID id) {}

  @PostMapping("/grants/revoke")
  public void revoke(HttpServletRequest r, @RequestBody GrantId body) {
    access.revoke(actor(r), body.id());
  }
}
