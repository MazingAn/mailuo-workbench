package mailuo.workbench.platform.identity.api;

import java.util.List;

/** 经工作站员工会话核验的人员及当前请求的授权快照。 */
public record Actor(
    String employeeId,
    boolean superAdmin,
    java.util.Set<String> grantedPermissions,
    List<Authority> authorities) {
  /** 单次服务端请求的授权快照；下一次请求重新从权威存储解析。 */
  public record Authority(
      java.util.Set<String> permissions,
      mailuo.workbench.platform.identity.api.AccessGrant.Scope scope,
      java.util.Set<String> organizationIds) {
    public Authority {
      permissions = java.util.Set.copyOf(permissions);
      organizationIds = java.util.Set.copyOf(organizationIds);
    }
  }

  public static final String MANAGE_DIRECTORY = "directory.manage";
  public static final String ALL_TASKS = "task.all";

  public Actor {
    grantedPermissions = java.util.Set.copyOf(grantedPermissions);
    authorities = authorities == null ? null : List.copyOf(authorities);
  }

  public Actor(String employeeId, boolean superAdmin, java.util.Set<String> permissions) {
    this(employeeId, superAdmin, permissions, null);
  }

  public Actor(String employeeId, boolean superAdmin) {
    this(employeeId, superAdmin, java.util.Set.of());
  }

  public Actor(String employeeId) {
    this(employeeId, false);
  }

  public List<String> permissions() {
    if (superAdmin) {
      var all =
          new java.util.TreeSet<>(mailuo.workbench.platform.identity.api.AccessRole.LEGACY_ACTIONS);
      all.addAll(grantedPermissions);
      all.add(ALL_TASKS);
      return List.copyOf(all);
    }
    return grantedPermissions.stream().sorted().toList();
  }

  public boolean hasPermission(String permission) {
    return permissions().contains(permission);
  }

  public List<String> globalPermissions() {
    if (superAdmin) return permissions();
    if (authorities == null) return List.of();
    return authorities.stream()
        .filter(grant -> grant.scope() == mailuo.workbench.platform.identity.api.AccessGrant.Scope.ALL)
        .flatMap(grant -> grant.permissions().stream()).distinct().sorted().toList();
  }
}
