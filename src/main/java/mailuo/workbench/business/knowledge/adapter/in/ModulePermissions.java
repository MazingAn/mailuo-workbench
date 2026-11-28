package mailuo.workbench.business.knowledge.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import mailuo.workbench.platform.identity.api.PermissionModule.Permission;
import org.springframework.context.annotation.*;

@PermissionModule.Source
@Configuration(value = "knowledgePermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule knowledgePermissions() {
    return new PermissionModule("knowledge", "项目知识库", List.of(
        new Permission("knowledge.read", "查看项目知识库", "在职员工默认可读可见项目内的共享资料。显式授权按项目归属限范围；财务资料另需财务标签授权"),
        new Permission("knowledge.manage", "维护项目知识库", "调整项目知识目录，需要项目与知识库读取权限")));
  }
}
