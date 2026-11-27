package mailuo.workbench.platform.identity.application;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import mailuo.workbench.platform.identity.api.PermissionModule;
import mailuo.workbench.platform.identity.api.AccessRole;

public final class PermissionCatalog {
  private final List<PermissionModule> modules;
  private final List<String> actions;
  private final Set<String> codes;

  public PermissionCatalog(List<PermissionModule> modules) {
    this.modules = List.copyOf(modules);
    var moduleIds = new HashSet<String>();
    var registered = new LinkedHashSet<>(AccessRole.LEGACY_ACTIONS);
    var declared = new HashSet<String>();
    for (var module : modules) {
      if (!moduleIds.add(module.id())) throw new IllegalStateException("权限模块重复：" + module.id());
      for (var permission : module.permissions()) {
        if (!declared.add(permission.code())) throw new IllegalStateException("权限编码重复：" + permission.code());
        registered.add(permission.code());
      }
    }
    this.actions = List.copyOf(registered);
    this.codes = Set.copyOf(registered);
  }

  public List<PermissionModule> modules() { return modules; }
  public List<String> actions() { return actions; }
  public boolean contains(String action) { return action != null && codes.contains(action); }

  public Set<String> registered(Set<String> permissions) {
    return permissions.stream().filter(codes::contains).collect(Collectors.toUnmodifiableSet());
  }

  public void requireKnown(Set<String> permissions) {
    if (!codes.containsAll(permissions)) throw new IllegalArgumentException("角色包含未登记的权限");
  }
}
