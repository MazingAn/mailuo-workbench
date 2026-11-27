package mailuo.workbench.platform.identity.api;

import java.util.List;

/** 业务模块向权限目录声明可授予的动作。 */
public record PermissionModule(String id, String name, List<Permission> permissions) {
  /** 仅扫描模块明确发布的权限来源，不扩大整个应用的组件扫描范围。 */
  @java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE)
  @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
  public @interface Source {}
  public record Permission(String code, String name, String description) {
    public Permission(String code, String name) { this(code, name, null); }
    public Permission {
      if (code == null || !code.matches("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+") || name == null || name.isBlank())
        throw new IllegalArgumentException("权限需要稳定编码和中文名称");
      if (description != null && description.length() > 600) throw new IllegalArgumentException("权限说明过长");
    }
  }

  public PermissionModule {
    if (id == null || !id.matches("[a-z][a-z0-9-]*") || name == null || name.isBlank())
      throw new IllegalArgumentException("权限模块需要稳定标识和名称");
    permissions = List.copyOf(permissions);
  }
}
