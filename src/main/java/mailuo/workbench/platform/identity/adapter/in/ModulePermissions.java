package mailuo.workbench.platform.identity.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 由能力所属模块发布真实可授予的动作，不代替用例内的资源授权。 */
@PermissionModule.Source
@Configuration(value = "identityPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule identityPermissionModule() {
    return new PermissionModule("identity", "账号与授权", List.of(
        new PermissionModule.Permission("accounts.manage", "管理登录账号", "开户、停启用、重置密码等账号操作；不等于维护员工档案。"),
        new PermissionModule.Permission("permissions.manage", "配置角色与授权", "配置角色、员工授权及内容标签，属于全局管理权限。")));
  }
}
