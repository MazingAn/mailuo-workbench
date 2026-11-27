package mailuo.workbench.platform.task.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 由能力所属模块发布真实可授予的动作，不代替用例内的资源授权。 */
@PermissionModule.Source
@Configuration(value = "tasksPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule tasksPermissionModule() {
    return new PermissionModule("tasks", "工作任务", List.of(
        new PermissionModule.Permission("tasks.read", "查看任务", "除该动作外仍核对任务负责人、参与关系及部门范围。"),
        new PermissionModule.Permission("tasks.manage", "维护任务", "维护任务及交接仍由任务用例核验资格和状态。")));
  }
}
