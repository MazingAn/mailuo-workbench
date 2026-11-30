package mailuo.workbench.platform.identity.application;

import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.identity.api.AccessRole;
import java.time.Clock;
import mailuo.workbench.platform.identity.api.AccessDenied;
import java.util.*;
import mailuo.workbench.platform.identity.port.out.IdentityDirectory;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.domain.*;
import mailuo.workbench.platform.identity.port.out.AccessStore;

/** 每次请求读取有效授权。岗位和任职不会产生全局权限。 */
public final class AccessControl implements ResourceAccess {
  private final AccessStore store;
  private final IdentityDirectory directory;
  private final Clock clock;
  private final PermissionCatalog catalog;

  public AccessControl(AccessStore store, IdentityDirectory directory, Clock clock) {
    this(store, directory, clock, new PermissionCatalog(List.of()));
  }

  public AccessControl(AccessStore store, IdentityDirectory directory, Clock clock, PermissionCatalog catalog) {
    this.store = store;
    this.directory = directory;
    this.clock = clock;
    this.catalog = catalog;
  }

  public Actor resolve(Actor actor) {
    if (actor.superAdmin()) return new Actor(actor.employeeId(), true, Set.copyOf(catalog.actions()));
    var actions = new HashSet<String>();
    var authorities = authorities(actor);
    for (var authority : authorities) actions.addAll(authority.permissions());
    return new Actor(actor.employeeId(), false, actions, authorities);
  }

  private List<Actor.Authority> authorities(Actor actor) {
    if (actor.authorities() != null) return actor.authorities();
    return effective(actor).stream()
        .map(
            e ->
                new Actor.Authority(
                    catalog.registered(e.role().permissions()), e.grant().scope(), e.grant().organizationIds()))
        .toList();
  }

  private AccessRole role(String id) {
    return store.roles().stream()
        .filter(r -> r.id().equals(id))
        .findFirst()
        .orElseThrow(AccessDenied::new);
  }

  private record Effective(AccessGrant grant, AccessRole role) {}

  private List<Effective> effective(Actor actor) {
    var roles = new HashMap<String, AccessRole>();
    for (var role : store.roles()) if (role.enabled()) roles.put(role.id(), role);
    return store.grants(actor.employeeId()).stream()
        .filter(g -> g.effectiveUntil() == null || g.effectiveUntil().isAfter(clock.instant()))
        .filter(g -> roles.containsKey(g.roleId()))
        .map(g -> new Effective(g, roles.get(g.roleId())))
        .toList();
  }

  @Override
  public boolean permits(Actor actor, String action, String organizationId, String personId) {
    if (!catalog.contains(action)) return false;
    if (actor.superAdmin()) return true;
    for (var grant : authorities(actor)) {
      if (!grant.permissions().contains(action)) continue;
      if (grant.scope() == AccessGrant.Scope.ALL) return true;
      if (grant.scope() == AccessGrant.Scope.SELF && actor.employeeId().equals(personId))
        return true;
      if (organizationId == null) continue;
      if (grant.scope() == AccessGrant.Scope.DEPARTMENT
          && grant.organizationIds().contains(organizationId)) return true;
      if (grant.scope() == AccessGrant.Scope.DESCENDANTS) {
        String current = organizationId;
        var visited = new HashSet<String>();
        while (current != null && visited.add(current)) {
          if (grant.organizationIds().contains(current)) return true;
          current =
              directory
                  .findOrganization(current)
                  .map(IdentityDirectory.Organization::parentOrganizationId)
                  .orElse(null);
        }
      }
    }
    return false;
  }

  @Override
  public void require(Actor actor, String action, String organizationId, String personId) {
    if (!permits(actor, action, organizationId, personId)) throw new AccessDenied();
  }

  public List<AccessRole> roles(Actor admin) {
    require(admin, "permissions.manage", null, null);
    return store.roles();
  }

  public List<AccessGrant> grants(Actor admin, String personId) {
    require(admin, "permissions.manage", null, null);
    return store.grants(personId);
  }

  public void saveRole(Actor admin, AccessRole role) {
    require(admin, "permissions.manage", null, null);
    catalog.requireKnown(role.permissions());
    store.saveRole(role);
  }

  public UUID grant(Actor admin, AccessGrant grant) {
    return grant(admin, grant, null);
  }

  public UUID grant(Actor admin, AccessGrant grant, UUID requestId) {
    require(admin, "permissions.manage", null, null);
    if (!admin.employeeId().equals(grant.createdBy())) throw new AccessDenied();
    if (directory.findPerson(grant.personId()).isEmpty())
      throw new IllegalArgumentException("员工不存在");
    if (!role(grant.roleId()).enabled()) throw new IllegalArgumentException("角色已停用");
    for (String org : grant.organizationIds())
      if (directory.findOrganization(org).isEmpty()) throw new IllegalArgumentException("授权部门不存在");
    if (grant.effectiveUntil() != null && !grant.effectiveUntil().isAfter(clock.instant()))
      throw new IllegalArgumentException("授权结束时间须在将来");
    return store.grant(grant, requestId);
  }

  public void revoke(Actor admin, UUID id) {
    require(admin, "permissions.manage", null, null);
    store.revoke(id);
  }
}
