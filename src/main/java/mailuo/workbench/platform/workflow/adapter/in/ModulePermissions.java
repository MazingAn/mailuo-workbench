package mailuo.workbench.platform.workflow.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 由能力所属模块发布真实可授予的动作，不代替用例内的资源授权。 */
@PermissionModule.Source
@Configuration(value = "workflowPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule workflowPermissionModule() {
    return new PermissionModule("workflow", "组件与SOP", List.of(
        new PermissionModule.Permission("sops.manage", "发布和维护SOP", "管理编排定义与固定版本，不授予节点所操作资料的权限。"),
        new PermissionModule.Permission("components.manage", "发布和维护组件", "管理组件组合与版本，不绕过工作单元的领域校验。")));
  }
}
