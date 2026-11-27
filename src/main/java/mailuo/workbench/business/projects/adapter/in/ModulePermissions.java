package mailuo.workbench.business.projects.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import mailuo.workbench.platform.identity.api.PermissionModule.Permission;
import org.springframework.context.annotation.*;

@PermissionModule.Source
@Configuration(value = "projectsPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule projectPermissions() {
    return new PermissionModule("projects", "项目档案", List.of(
        new Permission("projects.read", "查看项目", "按项目归属部门和负责人读取项目档案，引用资料仍检查来源权限"),
        new Permission("projects.manage", "维护项目", "建档、编辑、归档项目及人工确认合同关联，操作同时需要项目读取范围")));
  }
}
