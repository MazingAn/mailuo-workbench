package mailuo.workbench.platform.directory.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 由能力所属模块发布真实可授予的动作，不代替用例内的资源授权。 */
@PermissionModule.Source
@Configuration(value = "directoryPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule directoryPermissionModule() {
    return new PermissionModule("directory", "组织与人员", List.of(
        new PermissionModule.Permission("directory.read", "查看组织和人员", "按归属部门和授权范围读取档案，不包含账号管理。"),
        new PermissionModule.Permission("directory.manage", "维护组织和人员", "包含组织、岗位、员工档案、任职与批量导入；账号权限另行授予。"),
        new PermissionModule.Permission("assessment.manage", "管理测评", "测评字段和结果的管理权限，仍检查对应人员范围。")));
  }
}
