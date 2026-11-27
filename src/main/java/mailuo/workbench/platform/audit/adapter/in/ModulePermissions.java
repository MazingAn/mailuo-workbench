package mailuo.workbench.platform.audit.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 由能力所属模块发布真实可授予的动作，不代替用例内的资源授权。 */
@PermissionModule.Source
@Configuration(value = "auditPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule auditPermissionModule() {
    return new PermissionModule("audit", "操作审计", List.of(
        new PermissionModule.Permission("audit.read", "查看操作审计", "读取操作记录的全局管理权限，不包含业务原件权限。")));
  }
}
