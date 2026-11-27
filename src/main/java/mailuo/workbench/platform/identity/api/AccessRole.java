package mailuo.workbench.platform.identity.api;

import java.util.List;
import java.util.Set;

public record AccessRole(
    String id, String name, Set<String> permissions, boolean enabled, long version) {
  public static final List<String> LEGACY_ACTIONS =
      List.of(
          "directory.read",
          "directory.manage",
          "accounts.manage",
          "tasks.read",
          "tasks.manage",
          "customers.read",
          "customers.manage",
          "files.submit",
          "files.read",
          "sops.manage",
          "components.manage",
          "approvals.review",
          "reports.company.read",
          "permissions.manage",
          "audit.read",
          "models.manage",
          "assessment.manage");

  public AccessRole {
    if (id == null
        || !id.matches("[a-zA-Z0-9_-]{1,128}")
        || name == null
        || name.isBlank()
        || name.length() > 200
        || version < 0
        || permissions == null)
      throw new IllegalArgumentException("请检查角色编码、名称、权限和版本");
    name = name.strip();
    permissions = Set.copyOf(permissions);
  }
}
